"""Write machine-local paths only. Resolves Windows package filesystem redirection."""
import ctypes,json,msvcrt,pathlib,sys
def physical(path):
    path=pathlib.Path(path)
    with path.open('rb') as f:
        buffer=ctypes.create_unicode_buffer(32768)
        function=ctypes.windll.kernel32.GetFinalPathNameByHandleW
        function.argtypes=[ctypes.c_void_p,ctypes.c_wchar_p,ctypes.c_ulong,ctypes.c_ulong]
        result=function(msvcrt.get_osfhandle(f.fileno()),buffer,len(buffer),0)
        if not result:raise ctypes.WinError()
        return buffer.value.removeprefix('\\\\?\\')
project=pathlib.Path(sys.argv[1]).resolve();model=pathlib.Path(sys.argv[2])
config={'python':physical(sys.executable),'worker':str(project/'scripts/voice/worker.py'),'model':physical(model),'engine':'piper-tts==1.8.0','voice':'de_DE-thorsten-high'}
if len(sys.argv)>3:
    config['ffmpeg']=physical(sys.argv[3])
(project/'.data/voice-runtime.json').write_text(json.dumps(config,indent=2),encoding='utf-8')
print('Piper configured with physical executable/model paths. No external TTS service.')
