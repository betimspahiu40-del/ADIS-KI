package de.adis.ai;

import java.io.*;
import java.util.*;

/** Deterministic MCP protocol fixture, never included in the production JAR. */
public final class McpFixture {
    public static void main(String[] args)throws Exception {
        var in=new BufferedReader(new InputStreamReader(System.in));String line;
        while((line=in.readLine())!=null){var req=Json.map(Json.read(line));if(!req.containsKey("id"))continue;
            Object result=switch(Json.str(req,"method","")){
                case "initialize"->Json.obj("protocolVersion","2025-03-26","capabilities",Json.obj("tools",Json.obj()),"serverInfo",Json.obj("name","test-fixture","version","1"));
                case "tools/list"->Json.obj("tools",List.of(Json.obj("name","echo","description","Test echo","inputSchema",ToolRegistry.schema("text","string"))));
                case "tools/call"->Json.obj("content",List.of(Json.obj("type","text","text",Json.map(Json.map(req.get("params")).get("arguments")).get("text"))));
                case "resources/list"->Json.obj("resources",List.of());case "prompts/list"->Json.obj("prompts",List.of());
                default->Json.obj();
            };
            System.out.println(Json.write(Json.obj("jsonrpc","2.0","id",req.get("id"),"result",result)));System.out.flush();
        }
    }
}
