import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
test("one-shot speed command and four-level effort picker work in real client", async () => {
  test.setTimeout(180000);
  const folder=path.resolve(".local/speed-controls-project");await fs.mkdir(folder,{recursive:true});
  const app=await electron.launch({args:["."],env:{...process.env,ADIS_DESKTOP_DATA:path.resolve(".local/speed-controls-data")}});
  let id="";
  try{
    const page=await app.firstWindow();await page.waitForSelector(".titlebar");
    await app.evaluate(({dialog},folder)=>{(dialog as any).showOpenDialog=async()=>({canceled:false,filePaths:[folder]});},folder);
    await page.getByRole("button",{name:"Projekt öffnen",exact:true}).first().click();
    await page.getByRole("button",{name:"Neue Aufgabe",exact:false}).first().click();
    await page.locator(".composer textarea").fill("/fast");await page.getByTitle("Aufgabe senden",{exact:true}).click();
    await expect(page.getByRole("button",{name:"Schnellmodus",exact:true})).toHaveAttribute("aria-pressed","true");
    await expect(page.locator(".toast")).toContainText("angewendet");
    await page.getByLabel("Modell",{exact:true}).selectOption("qwen3.5:4b");
    await page.getByRole("button",{name:"Reasoning-Stufe auswählen",exact:true}).click();
    const slider=page.getByRole("slider",{name:"Reasoning-Stufe",exact:true});await slider.focus();await slider.press("Home");
    await expect(page.getByRole("dialog",{name:"Denkaufwand",exact:true}).locator("strong")).toHaveText("Leicht");
    await page.screenshot({path:"reports/speed-effort-desktop.png"});await page.keyboard.press("Escape");
    const events:any[]=[];await page.exposeFunction("speedEvent",(e:any)=>events.push(e));await page.evaluate(()=>window.adis.onEvent((e:any)=>{void (window as any).speedEvent(e);}));
    await page.getByLabel("Modell",{exact:true}).selectOption("qwen3.5:4b");
    await page.locator(".composer textarea").fill("Antworte nur FAST_OK. Keine Werkzeuge ausführen.");await page.getByTitle("Aufgabe senden",{exact:true}).click();
    await expect.poll(()=>events.some(e=>e.type==="chatEnd"),{timeout:120000}).toBe(true);id=events.find(e=>e.type==="chatEnd").chat;
    await expect(page.getByRole("button",{name:"Schnellmodus",exact:true})).toHaveAttribute("aria-pressed","false");
    const chat=await page.evaluate(id=>window.adis.invoke("chat.get",{id}),id);expect(chat.value.messages.at(-1).status).toBe("completed");
    await fs.writeFile("reports/speed-controls-live.json",JSON.stringify({realElectron:true,realBackend:true,realOllama:true,oneShotReset:true,lightSelectable:true,status:chat.value.messages.at(-1).status,testedAt:new Date().toISOString()},null,2));
  }finally{
    const page=await app.firstWindow();await page.evaluate(()=>window.adis.invoke("agent.stop")).catch(()=>undefined);
    if(id){const deletion=page.evaluate(id=>window.adis.invoke("chat.delete",{id}),id);const modal=page.locator(".approval.modal");await modal.getByRole("button",{name:"Einmal ausführen"}).click();await deletion;}
    await app.close();
  }
});
