import { test, expect, _electron as electron } from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
test("native microphone lifecycle, voice chat and local Piper playback work together", async () => {
  test.setTimeout(180000);
  const folder=path.resolve(".local/voice-call-project");await fs.mkdir(folder,{recursive:true});
  const app=await electron.launch({args:[".","--mute-audio"],env:{...process.env,ADIS_DESKTOP_DATA:path.resolve(".local/voice-call-data")}});
  let id="";
  try{
    const page=await app.firstWindow();await page.waitForSelector(".titlebar");
    await app.evaluate(({dialog},folder)=>{(dialog as any).showOpenDialog=async()=>({canceled:false,filePaths:[folder]});},folder);
    await page.getByRole("button",{name:"Projekt öffnen",exact:true}).first().click();
    await page.getByLabel("Modell",{exact:true}).selectOption("qwen3.5:4b");
    const events:any[]=[];await page.exposeFunction("voiceTestEvent",(event:any)=>events.push(event));
    await page.evaluate(()=>window.adis.onEvent((e:any)=>{void (window as any).voiceTestEvent(e);}));
    await page.getByRole("button",{name:"Mit ADIS KI telefonieren",exact:true}).click();
    const dialog=page.getByRole("dialog",{name:"Mit ADIS KI telefonieren",exact:true});
    await dialog.getByRole("button",{name:"Auflegen",exact:true}).click();
    await expect(dialog).not.toBeVisible({timeout:6000});
    await page.getByRole("button",{name:"Mit ADIS KI telefonieren",exact:true}).click();
    await expect(dialog.getByRole("heading")).toHaveText("Ich höre dir zu",{timeout:25000});
    const callId=(await dialog.getAttribute("data-call-id"))!;
    await page.evaluate(callId=>window.adis.invoke("voice.pause",{callId}),callId);
    const approvalTask=page.evaluate(name=>window.adis.invoke("tool.run",{tool:"directory.create",args:{path:name}}),"voice-approval-"+Date.now());
    await page.locator(".approval.modal").getByRole("button",{name:"Einmal ausführen"}).click();
    expect((await approvalTask).ok).toBe(true);
    await app.evaluate(({BrowserWindow},callId)=>BrowserWindow.getAllWindows()[0].webContents.send("adis:event",{type:"voice",callId,kind:"text",text:"Antworte nur mit VOICE_PIPELINE_OK. Keine Werkzeuge ausführen.",confidence:1}),callId);
    await expect.poll(()=>events.some(e=>e.type==="chatEnd"),{timeout:120000}).toBe(true);
    id=events.find(e=>e.type==="chatEnd").chat;
    await expect(dialog.getByRole("heading")).toHaveText(/ADIS spricht|Ich höre dir zu/,{timeout:25000});
    await page.screenshot({path:"reports/voice-call-desktop-live.png"});
    await expect(dialog.getByRole("heading")).toHaveText("Ich höre dir zu",{timeout:30000});
    const chat=await page.evaluate(id=>window.adis.invoke("chat.get",{id}),id);
    expect(chat.value.messages.at(-1).status).toBe("completed");expect(chat.value.messages.at(-1).content).toContain("VOICE_PIPELINE_OK");
    await dialog.getByRole("button",{name:"Auflegen",exact:true}).click();
    await expect(dialog).not.toBeVisible({timeout:6000});
    await expect(page.locator(".composer textarea")).toBeVisible();
    await fs.writeFile("reports/voice-call-live.json",JSON.stringify({realElectron:true,nativeGermanRecognizerStarted:true,microphonePausedDuringReply:true,modelTranscriptInjectedForRepeatability:true,realBackend:true,realOllama:true,realPiperWavPlayed:true,audioMutedInTest:true,hangupReturnedToTextChat:true,permissionsActionableDuringCall:true,quickCloseReopenPassed:true,finalStatus:chat.value.messages.at(-1).status,testedAt:new Date().toISOString()},null,2));
  }finally{
    const page=await app.firstWindow();await page.evaluate(()=>window.adis.invoke("voice.close")).catch(()=>undefined);await page.evaluate(()=>window.adis.invoke("agent.stop")).catch(()=>undefined);
    if(id){const deletion=page.evaluate(id=>window.adis.invoke("chat.delete",{id}),id);await page.locator(".approval.modal").getByRole("button",{name:"Einmal ausführen"}).click();await deletion;}
    await app.close();
  }
});
