package de.adis.ai;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Session-local, schema-bound MCP tools. Execution still goes through the client. */
final class DesktopMcpTools {
    record Binding(String server,String tool,Map<String,Object> schema){}
    private final Map<String,Binding> bindings=new LinkedHashMap<>();
    private final Map<String,List<Object>> studioIds=new HashMap<>();
    private String prerequisite="";
    String prerequisite(){return prerequisite;}
    Binding get(String name){return bindings.get(name);}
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
