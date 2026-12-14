"""Tiled learned super-resolution, then documented resampling/interpolation. No invented native 4K claim."""
from __future__ import annotations
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import subprocess
import urllib.request

MODEL_NAME = 'realesr-general-x4v3.pth'
MODEL_URL = 'https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/' + MODEL_NAME
MODEL_SHA256 = '8dc7edb9ac80ccdc30c3a5dca6616509367f05fbc184ad95b731f05bece96292'
MODEL_SIZE = 4885111

def ensure_weights(cache: Path, download=False):
    path = cache / 'upscaler' / MODEL_NAME
    if not path.is_file() and download:
        path.parent.mkdir(parents=True, exist_ok=True)
        temporary = path.with_suffix('.download')
        try:
            urllib.request.urlretrieve(MODEL_URL, temporary)
            if temporary.stat().st_size != MODEL_SIZE or hashlib.sha256(temporary.read_bytes()).hexdigest() != MODEL_SHA256:
                raise ValueError('Upscaler-Prüfsumme stimmt nicht')
            os.replace(temporary, path)
        finally:
            temporary.unlink(missing_ok=True)
    if not path.is_file() or path.stat().st_size != MODEL_SIZE or hashlib.sha256(path.read_bytes()).hexdigest() != MODEL_SHA256:
        raise ValueError('Geprüfter Real-ESRGAN-Upscaler fehlt. Medien-Setup ausführen.')
    return path

def create_upscaler(cache, device):
    import torch
    from vendor.srvgg import SRVGGNetCompact
    model = SRVGGNetCompact(num_in_ch=3,num_out_ch=3,num_feat=64,num_conv=32,upscale=4,act_type='prelu')
    weights = torch.load(ensure_weights(Path(cache)), map_location='cpu', weights_only=True)
    model.load_state_dict(weights.get('params_ema',weights.get('params',weights)),strict=True)
    model.eval().to(device)
    if device == 'cuda': model.half()
    return model

def upscale(image, model, device, width, height):
    import torch
    import numpy as np
    from PIL import Image,ImageOps
    source=np.asarray(image.convert('RGB'),dtype=np.float32)/255
    h,w=source.shape[:2]
    # Output stays on CPU. Only one padded source tile occupies VRAM at once.
    result=np.empty((h*4,w*4,3),dtype=np.uint8)
    tile,pad=128,40  # Covers the 34-convolution receptive field; avoids visible tile seams.
    for top in range(0,h,tile):
        for left in range(0,w,tile):
            bottom,right=min(top+tile,h),min(left+tile,w)
            y0,y1=max(0,top-pad),min(h,bottom+pad)
            x0,x1=max(0,left-pad),min(w,right+pad)
            tensor=torch.from_numpy(source[y0:y1,x0:x1].copy()).permute(2,0,1).unsqueeze(0).to(device)
            if device=='cuda': tensor=tensor.half()
            with torch.inference_mode(): output=model(tensor).squeeze(0).float().clamp_(0,1).cpu().permute(1,2,0).numpy()
            result[top*4:bottom*4,left*4:right*4]=np.round(output[(top-y0)*4:(bottom-y0)*4,(left-x0)*4:(right-x0)*4]*255).astype(np.uint8)
    return ImageOps.fit(Image.fromarray(result),(width,height),method=Image.Resampling.LANCZOS)

def image(source, destination, cache, device, width, height, event):
    from PIL import Image
    event({'type':'progress','stage':'super-resolution','device':device,'message':f'KI-Superauflösung auf {width} × {height} · keine native 4K-Generierung'})
    model=create_upscaler(cache,device)
    with Image.open(source) as original: enhanced=upscale(original,model,device,width,height)
    enhanced.save(destination,format='PNG')
    return provenance()

def provenance():
    return {'model':'Real-ESRGAN general-x4v3','source':MODEL_URL,'sha256':MODEL_SHA256,
            'license':'BSD-3-Clause','ownWeights':False,'nativeGeneration':False,'resampling':'Lanczos'}

def video(frames,destination,cache,device,width,height,source_fps,output_fps,event):
    """AI-enhance original generated frames; optical-flow in-between frames do not add native detail."""
    from PIL import Image
    import numpy as np
    ffmpeg=shutil.which('ffmpeg.exe') or shutil.which('ffmpeg')
    if not ffmpeg: raise ValueError('FFmpeg fehlt')
    model=create_upscaler(cache,device) if (width,height)!=frames[0].size else None
    # Interpolation at at most 720p keeps motion estimation bounded on 16GB RAM.
    ratio=min(1,1280/width,720/height)
    intermediate=(max(2,int(width*ratio)//2*2),max(2,int(height*ratio)//2*2))
    vf=[]
    if output_fps!=source_fps:
        vf.append(f'minterpolate=fps={output_fps}:mi_mode=mci:mc_mode=aobmc:me_mode=bidir:vsbmc=1')
    vf += [f'scale={width}:{height}:flags=lanczos','setsar=1']
    args=[ffmpeg,'-hide_banner','-loglevel','error','-nostdin','-y','-f','rawvideo','-pix_fmt','rgb24','-s:v',f'{intermediate[0]}x{intermediate[1]}','-r',str(source_fps),'-i','pipe:0','-an','-vf',','.join(vf),'-frames:v',str(round(len(frames)/source_fps*output_fps)),'-c:v','libx264','-preset','fast','-crf','17','-pix_fmt','yuv420p','-movflags','+faststart',str(destination)]
    # Feed two real boundary duplicates only as filter look-ahead. -frames:v keeps
    # the exact requested duration; this never stretches/repeats a short clip.
    process=subprocess.Popen(args,stdin=subprocess.PIPE,stdout=subprocess.DEVNULL,stderr=subprocess.PIPE,creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0))
    try:
        for index,frame in enumerate([*frames,frames[-1],frames[-1]]):
            actual=upscale(frame,model,device,*intermediate) if model else frame.resize(intermediate,Image.Resampling.LANCZOS)
            process.stdin.write(np.asarray(actual,dtype=np.uint8).tobytes())
            event({'type':'progress','stage':'enhancing-video','device':device,'completed':min(index+1,len(frames)),'total':len(frames),'message':'KI-Details und Bewegungsinterpolation werden berechnet'})
        process.stdin.close();process.stdin=None
        _,error=process.communicate()
        if process.returncode: raise ValueError('Videoverbesserung fehlgeschlagen: '+error.decode(errors='replace')[:600])
    finally:
        if process.poll() is None: process.kill();process.wait()
    return {**provenance(),'interpolation':'FFmpeg motion-compensated optical flow' if source_fps!=output_fps else 'none','sourceFps':source_fps,'outputFps':output_fps}
