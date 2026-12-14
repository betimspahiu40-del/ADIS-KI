"""Restartable Windows CPU export of the already trained ADIS adaptation.

Uses public PEFT merge_and_unload(safe_merge=True) for each adapted Linear.
All 720 saved tensors, including vision adapters, must be applied exactly once.
The original pinned source and the trained adaptation are never modified.
"""
import argparse
from collections import OrderedDict
import gc
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys

HERE = Path(__file__).resolve().parent
LLAMA_COMMIT = '8bf88ba9368e70fe3ba1b0001b34e70ffc713716'


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def write(path, value):
    temporary = path.with_name(path.name+'.tmp')
    temporary.write_text(json.dumps(value, indent=2), encoding='utf-8')
    temporary.replace(path)


def merge_linear(base, a, b, config):
    import torch
    from peft import LoraConfig, get_peft_model
    if base.ndim != 2 or a.shape != (config['r'], base.shape[1]) or b.shape != (base.shape[0], config['r']):
        raise ValueError('Adaptation and original Linear dimensions differ')
    layer = torch.nn.Linear(base.shape[1], base.shape[0], bias=False, device='meta', dtype=base.dtype)
    layer.weight = torch.nn.Parameter(base.clone(), requires_grad=False)
    wrapper = torch.nn.Sequential(OrderedDict(target=layer))
    adapted = get_peft_model(wrapper, LoraConfig(r=config['r'], lora_alpha=config['lora_alpha'],
                            target_modules=['target'], bias='none', lora_dropout=0))
    supplied = {'base_model.model.target.lora_A.default.weight': a,
                'base_model.model.target.lora_B.default.weight': b}
    loaded = adapted.load_state_dict(supplied, strict=False)
    if loaded.unexpected_keys or set(loaded.missing_keys) != {'base_model.model.target.base_layer.weight'}:
        raise ValueError('PEFT did not load precisely the two saved tensors')
    restored = dict(adapted.named_parameters())
    if any(not torch.equal(restored[name].detach().cpu(), value) for name, value in supplied.items()):
        raise ValueError('PEFT changed a saved adaptation tensor')
    return adapted.merge_and_unload(safe_merge=True).target.weight.detach()


def merge(source, adapter, output, manifest):
    import torch
    from safetensors.torch import load_file, save_file
    from huggingface_hub import HfApi
    config = json.loads((adapter/'adapter_config.json').read_text())
    if config['peft_type'] != 'LORA' or config['r'] != 16 or config['lora_alpha'] != 16 or config['bias'] != 'none':
        raise ValueError('Unexpected trained adaptation recipe')
    for flag in ('fan_in_fan_out', 'use_dora', 'use_rslora', 'use_qalora', 'lora_bias', 'rank_pattern', 'alpha_pattern', 'modules_to_save', 'layer_replication'):
        if config.get(flag):
            raise ValueError('Unsupported adaptation variant: '+flag)
    weights = adapter/'adapter_model.safetensors'
    if sha(weights) != manifest['adapterSha256']:
        raise ValueError('Saved trained adapter SHA differs')
    state = load_file(str(weights), device='cpu')
    if len(state) != 720 or sum(t.numel() for t in state.values()) != manifest['trainableParameters']:
        raise ValueError('The actual trained tensor set is incomplete')
    pairs = {}
    for name in state:
        if not name.startswith('base_model.model.') or not name.endswith(('.lora_A.weight', '.lora_B.weight')):
            raise ValueError('Unexpected trained tensor: '+name)
        module, suffix = name[len('base_model.model.'):].rsplit('.lora_', 1)
        pairs.setdefault(module+'.weight', {})[suffix[0]] = name
    if len(pairs) != 360 or any(set(pair) != {'A', 'B'} for pair in pairs.values()):
        raise ValueError('Trained A/B pairs are incomplete')
    index = json.loads((source/'model.safetensors.index.json').read_text())
    if not set(pairs).issubset(index['weight_map']):
        raise ValueError('Pinned original source does not contain every trained module')
    info = HfApi().model_info(manifest['upstreamModel'], revision=manifest['upstreamRevision'], files_metadata=True, token=False)
    official = {entry.rfilename:entry for entry in info.siblings}
    output.mkdir(exist_ok=True)
    for path in source.iterdir():
        if path.is_file() and (path.suffix in ('.json', '.jinja', '.txt', '.model') or path.name == 'LICENSE') and not path.name.endswith('.index.json'):
            shutil.copyfile(path, output/path.name)
    for path in adapter.iterdir():
        if path.name not in ('adapter_config.json', 'adapter_model.safetensors', 'README.md'):
            shutil.copyfile(path, output/path.name)
    shutil.copyfile(source/'model.safetensors.index.json', output/'model.safetensors.index.json')
    report_path = output/'adis-merge-verification.json'
    report = json.loads(report_path.read_text()) if report_path.exists() else {
        'adapterSha256':manifest['adapterSha256'], 'upstreamRevision':manifest['upstreamRevision'],
        'method':'public PEFT per-Linear safe merge', 'shards':{}}
    if report['adapterSha256'] != manifest['adapterSha256'] or report['upstreamRevision'] != manifest['upstreamRevision']:
        raise ValueError('Existing merge belongs to different training')
    applied = set()
    for filename in sorted(set(index['weight_map'].values())):
        original = source/filename
        upstream = official[filename]
        expected = upstream.lfs.sha256 if upstream.lfs else None
        if not expected or original.stat().st_size != upstream.size or sha(original) != expected:
            raise ValueError('Original shard differs from pinned official LFS SHA: '+filename)
        selected = {key:pair for key,pair in pairs.items() if index['weight_map'][key] == filename}
        target = output/filename
        old = report['shards'].get(filename)
        if old and target.is_file() and sha(target) == old['mergedSha256'] and old['originalSha256'] == expected:
            applied.update(selected)
            print('ADIS_CPU_SHARD_REUSED', filename, flush=True)
            continue
        if target.exists():
            raise ValueError('An unverified existing merged shard will not be overwritten')
        tensors = load_file(str(original), device='cpu')
        changed = 0
        for number,(name,pair) in enumerate(sorted(selected.items()),1):
            base = tensors[name]
            merged = merge_linear(base, state[pair['A']], state[pair['B']], config)
            changed += not torch.equal(base, merged)
            tensors[name] = merged
            applied.add(name)
            if number%16 == 0:
                print('ADIS_CPU_MERGE_PROGRESS', filename, number, len(selected), flush=True)
        temporary = target.with_name(target.name+'.tmp')
        save_file(tensors, str(temporary), metadata={'format':'pt'})
        temporary.replace(target)
        report['shards'][filename] = {'originalSha256':expected,'mergedSha256':sha(target),
                                      'adaptedMatrices':len(selected),'changedMatrices':changed}
        write(report_path, report)
        del tensors
        gc.collect()
        print('ADIS_CPU_SHARD_COMPLETE', filename, flush=True)
    if applied != set(pairs) or not sum(row['changedMatrices'] for row in report['shards'].values()):
        raise ValueError('Not all trained modules were merged')
    report.update(all720SavedTensorsApplied=True, adaptedMatrices=len(applied),
                  visionMatrices=sum('.visual.' in name for name in applied),
                  languageMatrices=sum('.language_model.' in name for name in applied),
                  baseFilesVerifiedAgainstPinnedOfficialLfs=True, fromScratch=False)
    write(report_path, report)
    return report


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--work', required=True)
    parser.add_argument('--artifacts', required=True)
    args=parser.parse_args()
    work=Path(args.work).resolve()
    artifacts=Path(args.artifacts).resolve()
    os.environ.update(HF_HOME=str(work/'huggingface'), HF_HUB_DISABLE_IMPLICIT_TOKEN='1', HF_HUB_DISABLE_TELEMETRY='1')
    import torch
    torch.set_num_threads(6)
    from import_artifacts import checked_training
    manifest=json.loads((artifacts/'training_manifest.json').read_text())
    checked_training(manifest)
    ready=json.loads((work/'pinned-base-ready.json').read_text())
    source=Path(ready['path'])
    if source.name != manifest['upstreamRevision'] or ready['revision'] != manifest['upstreamRevision']:
        raise ValueError('Local source is not the pinned original')
    converter=work/'llama.cpp'
    commit=subprocess.check_output(['git','-C',str(converter),'rev-parse','HEAD'],text=True).strip()
    if commit != LLAMA_COMMIT:
        raise ValueError('Converter is not the verified native runtime commit')
    report=merge(source, artifacts/'adapter', work/'merged', manifest)
    write(work/'merge-complete.json', report)
    gguf=work/'gguf'
    gguf.mkdir(exist_ok=True)
    executable=Path(os.environ['LOCALAPPDATA'])/'AdisKiModels/llama-b12558-cuda12/llama-quantize.exe'
    commands=[([sys.executable,str(converter/'convert_hf_to_gguf.py'),str(work/'merged'),
                '--outfile',str(gguf/'ADIS-8B.F16.gguf'),'--outtype','f16','--model-name','Adis20-8B OSS','--use-temp-file'],gguf/'ADIS-8B.F16.gguf'),
              ([sys.executable,str(converter/'convert_hf_to_gguf.py'),str(work/'merged'),
                '--outfile',str(gguf/'mmproj-ADIS-8B.F16.gguf'),'--outtype','f16','--model-name','Adis20-8B OSS','--mmproj','--use-temp-file'],gguf/'mmproj-ADIS-8B.F16.gguf'),
              ([str(executable),str(gguf/'ADIS-8B.F16.gguf'),str(gguf/'ADIS-8B.Q4_K_M.gguf'),'Q4_K_M','6'],gguf/'ADIS-8B.Q4_K_M.gguf')]
    for command,target in commands:
        marker=target.with_name(target.name+'.verified.json')
        if marker.exists() and target.exists() and sha(target)==json.loads(marker.read_text())['sha256']:
            continue
        if target.exists():
            raise ValueError('Unverified converter output exists; inspect before resuming')
        print('ADIS_CPU_CONVERT_START', target.name, flush=True)
        subprocess.run(command,check=True,cwd=str(converter))
        if not target.exists() or target.open('rb').read(4) != b'GGUF':
            raise ValueError('Converter produced no expected GGUF: '+target.name)
        write(marker,{'sha256':sha(target),'bytes':target.stat().st_size})
    paths=[gguf/'ADIS-8B.Q4_K_M.gguf',gguf/'mmproj-ADIS-8B.F16.gguf']
    manifest['ggufFiles']=[{'name':path.name,'relativePath':'gguf/'+path.name,'bytes':path.stat().st_size,'sha256':sha(path)} for path in paths]
    write(work/'export_manifest.json',manifest)
    print('ADIS_CPU_EXPORT_COMPLETE',json.dumps(manifest['ggufFiles']),flush=True)


if __name__=='__main__':
    main()
