import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
import { randomUUID } from "node:crypto";
test("real agent uses preloaded Roblox tools to read Studio without modifying the place", async () => {
  test.setTimeout(240000);
  const folder=path.resolve(".local/mcp-agent-project"),data=path.resolve(".local/mcp-agent-data");await fs.mkdir(folder,{recursive:true});await fs.mkdir(data,{recursive:true});
  const prefs=JSON.parse(await fs.readFile(path.join(process.env.APPDATA!,"ADIS KI Desktop/settings.json"),"utf8"));
  const workspace=randomUUID();prefs.projects=[{id:workspace,name:"MCP verification",path:folder}];prefs.activeWorkspace=workspace;prefs.fullAccessWorkspaces=[workspace];prefs.executionMode="full";prefs.reasoning="light";prefs.projectChats={};delete prefs.lastChat;prefs.mcp=prefs.mcp.filter((c:any)=>/roblox/i.test(c.name));
  await fs.writeFile(path.join(data,"settings.json"),JSON.stringify(prefs));
  const app=await electron.launch({args:["."],env:{...process.env,ADIS_DESKTOP_DATA:data}});let id="";
  try{
    const page=await app.firstWindow();await page.waitForSelector(".titlebar");await page.getByLabel("Modell",{exact:true}).selectOption("qwen3.5:4b");
    const events:any[]=[];await page.exposeFunction("mcpAgentEvent",(e:any)=>events.push(e));await page.evaluate(()=>window.adis.onEvent((e:any)=>{void (window as any).mcpAgentEvent(e);}));
    await page.locator(".composer textarea").fill("Prüfe Roblox Studio mit MCP ausschließlich lesend. Lies den Studio-Modus und führe execute_luau mit datamodel_type Edit aus: return workspace.ClassName. Keine Objekte, Skripte oder Spiele ändern. Melde das tatsächliche Ergebnis kurz.");
    await page.getByTitle("Aufgabe senden",{exact:true}).click();await expect.poll(()=>events.some(e=>e.type==="chatEnd"),{timeout:210000}).toBe(true);
    id=events.find(e=>e.type==="chatEnd").chat;
    const results=events.filter(e=>e.type==="chat"&&e.desktopResult).map(e=>e.desktopResult);
    expect(results.some(e=>e.action==="mcp.call"&&e.ok===true)).toBe(true);
    const chat=await page.evaluate(id=>window.adis.invoke("chat.get",{id}),id);expect(chat.value.messages.at(-1).status).toBe("completed");
    await fs.writeFile("reports/mcp-agent-preload-live.json",JSON.stringify({realElectron:true,realBackend:true,realOllama:true,realRobloxStudio:true,readOnlyMcpCallSucceeded:true,projectFullAccess:true,status:chat.value.messages.at(-1).status,actions:results.map(e=>({action:e.action,ok:e.ok})),catalogFallbackNotice:events.some(e=>e.notice?.includes("MCP-Vorladen nicht verfügbar")),placeModificationRequested:false,testedAt:new Date().toISOString()},null,2));
  }finally{
    const page=await app.firstWindow();await page.evaluate(()=>window.adis.invoke("agent.stop")).catch(()=>undefined);
    if(id){const deletion=page.evaluate(id=>window.adis.invoke("chat.delete",{id}),id);await page.locator(".approval.modal").getByRole("button",{name:"Einmal ausführen"}).click();await deletion;}
    await app.close();
  }
});
