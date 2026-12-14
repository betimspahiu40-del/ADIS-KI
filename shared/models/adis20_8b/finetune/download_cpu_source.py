"""Resume pinned public source shards with standard, validated HTTP ranges.

Used only when the library's full-file transfer stalls. Every final shard must
match the official commit's LFS SHA-256 before it is eligible for merging.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import time


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--work',required=True)
    args=parser.parse_args()
    work=Path(args.work).resolve()
    os.environ.update(HF_HOME=str(work/'huggingface'),HF_HUB_DISABLE_IMPLICIT_TOKEN='1',HF_HUB_DISABLE_TELEMETRY='1')
    from huggingface_hub import HfApi
    import requests
    config=json.loads((Path(__file__).parent/'config.json').read_text(encoding='utf-8-sig'))
    revision=config['upstreamRevision']
    repo=config['upstreamModel']
    source=work/'huggingface/hub/models--Qwen--Qwen3-VL-8B-Instruct/snapshots'/revision
    index=json.loads((source/'model.safetensors.index.json').read_text())
    info=HfApi().model_info(repo,revision=revision,files_metadata=True,token=False)
    official={item.rfilename:item for item in info.siblings}
    shards=sorted(set(index['weight_map'].values()))
    if len(shards)!=4:
        raise ValueError('Unexpected pinned original shard set')
    (work/'range-download-process.json').write_text(json.dumps({'pid':os.getpid(),'revision':revision,'repo':repo}))

    def retrieve(name):
        if Path(name).name!=name:
            raise ValueError('Unsafe upstream shard path')
        item=official[name]
        expected=item.lfs.sha256
        target=source/name
        if target.is_file():
            if target.stat().st_size==item.size and sha(target)==expected:
                return {'name':name,'bytes':item.size,'sha256':expected}
            raise ValueError('Existing source shard differs; retained for inspection')
        temporary=target.with_name(name+'.range-download')
        if temporary.is_symlink() or temporary.exists() and not temporary.is_file():
            raise ValueError('Invalid partial source file')
        offset=temporary.stat().st_size if temporary.exists() else 0
        if offset>item.size:
            raise ValueError('Oversized partial source file')
        url='https://huggingface.co/'+repo+'/resolve/'+revision+'/'+name
        session=requests.Session()
        with temporary.open('ab') as output:
            while offset<item.size:
                end=min(offset+128*1024**2,item.size)-1
                for attempt in range(4):
                    try:
                        with session.get(url,headers={'Range':f'bytes={offset}-{end}'},stream=True,timeout=(15,60)) as response:
                            if response.status_code!=206 or response.headers.get('Content-Range')!=f'bytes {offset}-{end}/{item.size}':
                                raise ValueError('The source server returned an unexpected byte range')
                            block=response.content
                            if len(block)!=end-offset+1:
                                raise ValueError('Incomplete source range')
                        break
                    except (requests.RequestException,ValueError):
                        if attempt==3:
                            raise RuntimeError('Pinned shard transfer failed: '+name+' at '+str(offset)) from None
                        time.sleep(2)
                output.write(block)
                output.flush()
                offset+=len(block)
                print('ADIS_SOURCE_RANGE',name,offset,item.size,flush=True)
        if sha(temporary)!=expected:
            raise ValueError('Downloaded source differs from official pinned LFS SHA-256')
        if target.exists():
            raise ValueError('Source target appeared during download')
        temporary.rename(target)
        return {'name':name,'bytes':item.size,'sha256':expected}

    with ThreadPoolExecutor(max_workers=4) as pool:
        records=list(pool.map(retrieve,shards))
    (work/'original-shards-verification.json').write_text(json.dumps(records,indent=2))
    (work/'pinned-base-ready.json').write_text(json.dumps({'path':str(source),'revision':revision,'model':repo},indent=2))
    print('ADIS_LOCAL_PINNED_BASE_READY_ALL_LFS_SHA_VERIFIED',flush=True)


if __name__=='__main__':
    main()
