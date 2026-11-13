"""Export only this Desktop integration as a reversible patch; never edits the backend."""
from pathlib import Path
import difflib
import re

desktop = Path(__file__).resolve().parent.parent
project = desktop.parent
source = project / 'backend/src/main/java/de/adis/ai'
if (source / 'ToolCallRecovery.java').exists():
    raise SystemExit('Historical 0.1 export only. Desktop 0.2 backend sources are in integrations/backend/upgrade-0.2/.')
server = (source / 'Server.java').read_text(encoding='utf-8')
chat = (source / 'ChatService.java').read_text(encoding='utf-8')
base_server = server.replace('    final DesktopBridge desktops=new DesktopBridge();\n', '')
base_server = re.sub(r'^        if\(path.equals\("/api/v1/desktop/capabilities".*?(?=^        if\(method.equals\("GET"\)&&path.equals\("/api/v1/voice"\))', '', base_server, flags=re.M|re.S)
base_server = re.sub(r'^        String desktopSession=.*\n', '', base_server, flags=re.M)
base_server = re.sub(r'^            var config=new LinkedHashMap<>\(settings\(\)\);.*?var imageNames=new ArrayList<Object>\(\);', '            var config=settings();var imageNames=new ArrayList<Object>();', base_server, flags=re.M)
base_server = re.sub(r'^            var messages=new ArrayList<Object>\(\);String system=.*\n', '            var messages=new ArrayList<Object>();String system=Json.str(config,"systemPrompt","Du bist ADIS KI. Antworte auf Deutsch.")+chatService.instructions()+memory.context(Json.bool(config,"memoryEnabled",true));\n', base_server, flags=re.M)
base_server = base_server.replace('deviceSession.isBlank()&&desktopSession.isBlank()?300:1200','deviceSession.isBlank()?300:1200').replace(',desktops,desktopSession);',');')
base_chat = re.sub(r'^        return reply\(model,messages,settings,events,cancelled,devices,session,owner,null,""\);\n    }\n    public Map<String,Object> reply[^\n]*DesktopBridge[^\n]*\n        boolean desktop=[^\n]*\n','',chat,flags=re.M)
base_chat = re.sub(r'^        if\(desktop\)\{definitions.removeIf.*\n','',base_chat,flags=re.M)
base_chat = re.sub(r'^                    if\(name.equals\("desktop_tool"\)&&desktop\)\{.*?                    }else if\(name.equals\("phone_action"\)', '                    if(name.equals("phone_action")',base_chat,flags=re.M|re.S)
base_chat = re.sub(r'^                        if\(desktop&&!Set.of.*\n','',base_chat,flags=re.M).replace('&&!desktop','')
assert 'DesktopBridge' not in base_server and 'desktopSession' not in base_server
assert 'DesktopBridge' not in base_chat and 'desktop)' not in base_chat
patch = ''
for name,before,after in [('Server.java',base_server,server),('ChatService.java',base_chat,chat)]:
    relative='backend/src/main/java/de/adis/ai/'+name
    patch += ''.join(difflib.unified_diff(before.splitlines(True),after.splitlines(True),fromfile='a/'+relative,tofile='b/'+relative))
for relative in ['backend/src/main/java/de/adis/ai/DesktopBridge.java','backend/src/test/java/de/adis/ai/DesktopBridgeTests.java']:
    text=(project/relative).read_text(encoding='utf-8')
    patch+=''.join(difflib.unified_diff([],text.splitlines(True),fromfile='/dev/null',tofile='b/'+relative))
target=desktop/'integrations/backend/desktop-protocol-1.patch'
target.parent.mkdir(parents=True,exist_ok=True)
target.write_text(patch,encoding='utf-8')
print('Desktop-only backend patch exported:',target.name)
