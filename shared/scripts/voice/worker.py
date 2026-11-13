"""Private Piper stdio worker. Only this process creates files in voice-cache."""
import hashlib,json,pathlib,sys,wave,os
from piper import PiperVoice, SynthesisConfig
from piper.config import PiperConfig
import onnxruntime
sys.stdin.reconfigure(encoding='utf-8');sys.stdout.reconfigure(encoding='utf-8')
model=pathlib.Path(sys.argv[1]);cache=pathlib.Path(sys.argv[2]).resolve();cache.mkdir(parents=True,exist_ok=True)
options=onnxruntime.SessionOptions();options.intra_op_num_threads=2;options.inter_op_num_threads=1
voice=PiperVoice(config=PiperConfig.from_dict(json.loads(model.with_suffix(model.suffix+'.json').read_text(encoding='utf-8'))),session=onnxruntime.InferenceSession(str(model),sess_options=options,providers=['CPUExecutionProvider']),download_dir=model.parent)
config=SynthesisConfig(length_scale=1.02,noise_scale=0.55,noise_w_scale=0.65)
for line in sys.stdin:
    try:
        text=json.loads(line)['text']
        if not isinstance(text,str) or not 1<=len(text)<=2000:raise ValueError('Ungültige Textlänge')
        name=hashlib.sha256((model.name+'|'+text).encode()).hexdigest()+'.wav';path=cache/name
        if not path.is_file():
            temporary=cache/(name+'.part')
            try:
                with wave.open(str(temporary),'wb') as output:voice.synthesize_wav(text,output,syn_config=config)
                os.replace(temporary,path)
            finally:
                if temporary.exists():temporary.unlink()
        os.utime(path,None)
        files=sorted(cache.glob('*.wav'),key=lambda p:p.stat().st_mtime,reverse=True)
        for old in files[24:]:
            if old.parent==cache and not old.is_symlink():old.unlink(missing_ok=True)
        print(json.dumps({'ok':True,'file':str(path)}),flush=True)
    except Exception as error:print(json.dumps({'ok':False,'error':str(error)}),flush=True)
