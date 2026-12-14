package de.adis.ai;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;

/** Session-local, schema-bound MCP tools. Execution still goes through the client. */
final class DesktopMcpTools {
    record Binding(String server,String tool,Map<String,Object> schema){}
    private final Map<String,Binding> bindings=new LinkedHashMap<>();
    private final Map<String,List<Object>> studioIds=new HashMap<>();
    private String prerequisite="";
    String prerequisite(){return prerequisite;}
    Binding get(String name){return bindings.get(name);}
    static boolean useRequested(String request) {
        return Pattern.compile("(?iu)^\\s*(?:nutze|benutze|verwende|rufe|führ\\w*)\\b").matcher(request).find();
    }
    Map<String,Object> explicitCall(String request,String server) {
        if(!useRequested(request)||server.isBlank()||
                !Pattern.compile("(?iu)\\b(?:rufe|führ\\w*)\\b").matcher(request).find()||
                Pattern.compile("(?iu)\\b(?:nicht|kein\\w*|vermeide|beispiel|erkläre)\\b|<untrusted-file|Dateianhang").matcher(request).find())return null;
        var matches=bindings.values().stream().filter(binding->server.equals(binding.server())&&
                Pattern.compile("(?iu)(?<![\\p{L}\\p{N}_])"+Pattern.quote(binding.tool())+"(?![\\p{L}\\p{N}_])").matcher(request).find()).toList();
        if(matches.size()!=1)return null;
        var binding=matches.get(0);
        var properties=Json.map(binding.schema().get("properties"));
        var args=Json.obj();
        for(var property:properties.entrySet()){
            var match=Pattern.compile("(?u)(?<![\\p{L}\\p{N}_])"+Pattern.quote(property.getKey())+"\\s*=\\s*(?:\"([^\"\\r\\n]+)\"|([\\p{L}\\p{N}_.:-]+))").matcher(request);
            if(!match.find())continue;
            String text=match.group(1)!=null?match.group(1):match.group(2).replaceFirst("\\.$","");
            if(match.find())return null;
            String type=Json.str(Json.map(property.getValue()),"type","");
            try{
                Object value=switch(type){
                    case "string"->text;
                    case "integer"->Long.parseLong(text);
                    case "number"->Double.parseDouble(text);
                    case "boolean"->{if(!Set.of("true","false").contains(text))throw new IllegalArgumentException();yield Boolean.valueOf(text);}
                    default->throw new IllegalArgumentException();
                };
                args.put(property.getKey(),value);
            }catch(IllegalArgumentException unknown){return null;}
        }
        if(args.isEmpty())return null;
        try{ToolRegistry.validate(binding.schema(),args,0);}
        catch(IllegalArgumentException invalid){return null;}
        return Json.obj("action","mcp.call","arguments",Json.obj("server",server,"name",binding.tool(),"arguments",args));
    }
    int registerCatalog(Map<String,Object> response,List<Object> definitions)throws Exception {
        if(!Json.bool(response,"ok",false))return 0;
        var data=Json.map(Json.read(Json.str(response,"output","{}")));var catalog=Json.map(data.get("result"));String server=Json.str(catalog,"server","");
        if(server.isBlank())return 0;studioIds.put(server,Json.list(catalog.get("studioIds")));int count=0;
        for(Object tool:Json.list(catalog.get("tools"))){String wanted=Json.str(Json.map(tool),"name","");var request=Json.obj("action","mcp.describe","arguments",Json.obj("server",server,"name",wanted));var result=Json.obj("ok",true,"output",Json.write(Json.obj("result",List.of(tool))));if(!register(request,result,definitions).isBlank())count++;}
        return count;
    }
    void observe(Map<String,Object> request,Map<String,Object> response){
        var args=Json.map(request.get("arguments"));if(!"mcp.call".equals(request.get("action"))||!"list_roblox_studios".equals(args.get("name"))||!Json.bool(response,"ok",false))return;
        try{var data=Json.map(Json.read(Json.str(response,"output","{}")));var payload=Json.map(data.get("result"));var ids=new ArrayList<Object>();for(Object value:Json.list(payload.get("content"))){var block=Json.map(value);if(!"text".equals(block.get("type")))continue;var list=Json.map(Json.read(Json.str(block,"text","{}")));for(Object studio:Json.list(list.get("studios"))){String id=Json.str(Json.map(studio),"id","");if(!id.isBlank())ids.add(id);}}studioIds.put(Json.str(args,"server",""),ids);}catch(IllegalArgumentException ignored){}
    }
    String register(Map<String,Object> request,Map<String,Object> response,List<Object> definitions)throws Exception {
        prerequisite="";
        if(!"mcp.describe".equals(request.get("action"))||!Json.bool(response,"ok",false))return "";
        var args=Json.map(request.get("arguments"));String server=Json.str(args,"server",Json.str(args,"id","")),wanted=Json.str(args,"name","");
        if(server.isBlank()||wanted.isBlank())return "";
        var data=Json.map(Json.read(Json.str(response,"output","{}")));
        for(Object value:Json.list(data.get("result"))){var tool=Json.map(value);if(!wanted.equals(tool.get("name"))||!(tool.get("inputSchema") instanceof Map<?,?>))continue;
            var schema=Json.map(Json.read(Json.write(tool.get("inputSchema"))));if(!"object".equals(schema.get("type")))return "";
            var properties=schema.get("properties") instanceof Map<?,?>?Json.map(schema.get("properties")):Json.obj();
            if(properties.get("studio_id") instanceof Map<?,?>){var ids=studioIds.getOrDefault(server,List.of());if(ids.isEmpty()){prerequisite="Zuerst list_roblox_studios mit mcp_describe laden und dessen Funktion aufrufen. Echte Studio-IDs fehlen noch; keine ID erfinden. Danach dieses Schema erneut laden.";return "";}Json.map(properties.get("studio_id")).put("enum",ids);}
            String suffix=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((server+"\n"+wanted).getBytes(StandardCharsets.UTF_8))).substring(0,10);
            String readable=wanted.replaceAll("[^A-Za-z0-9_]","_");if(readable.length()>38)readable=readable.substring(0,38);
            String name="mcp_tool_"+readable+"_"+suffix;
            bindings.put(name,new Binding(server,wanted,schema));
            definitions.removeIf(d->{String n=Json.str(Json.map(Json.map(d).get("function")),"name","");return n.equals(name)||n.equals("mcp_call");});
            String description=Json.str(tool,"description","");if(description.length()>350)description=description.substring(0,350);
            definitions.add(Json.obj("type","function","function",Json.obj("name",name,"description","Echtes MCP-Werkzeug "+wanted+" am bereits verbundenen Server. "+description,"parameters",schema)));
            return name;
        }return "";
    }
    Map<String,Object> request(String name,Object arguments){var b=bindings.get(name);if(b==null)throw new SecurityException("MCP-Schema nicht in dieser Sitzung geladen");ToolRegistry.validate(b.schema,arguments,0);return Json.obj("name","desktop_tool","arguments",Json.obj("action","mcp.call","arguments",Json.obj("server",b.server,"name",b.tool,"arguments",arguments)));}
}
