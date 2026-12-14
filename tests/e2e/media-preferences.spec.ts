import {test,expect,_electron as electron} from "@playwright/test";
import fs from "node:fs/promises";
import path from "node:path";
import {randomUUID} from "node:crypto";

test("packaged media settings persist without changing other preferences",async()=>{
  test.setTimeout(120000);
  const data=path.resolve(".local/media-preferences-qa",randomUUID());await fs.mkdir(data,{recursive:true});
  const app=await electron.launch({executablePath:path.resolve("releases/win-unpacked/ADIS KI Desktop.exe"),args:["--disable-gpu"],env:{...process.env,ADIS_DESKTOP_DATA:data},timeout:60000});
  let original:any;
  try{
    const page=await app.firstWindow();await page.waitForSelector(".titlebar");
    const version=await page.evaluate(()=>window.adis.invoke("bootstrap"));expect(version.value.version).toBe("0.6.1");
    original=(await page.evaluate(()=>window.adis.invoke("generation.preferences.get"))).value;
    await page.getByRole("button",{name:"Einstellungen",exact:true}).click();
    await expect(page.getByRole("heading",{name:"Bilder & Videos",exact:true})).toBeVisible();
    await expect(page.getByLabel("Bildauflösung",{exact:true})).toHaveValue(original.imageResolution);
    await expect(page.getByLabel("Cliplänge",{exact:true})).toHaveValue(String(original.videoSeconds));
    await page.getByLabel("Bildauflösung",{exact:true}).selectOption(original.imageResolution==="2048"?"4k":"2048");
    await expect(page.getByRole("status").filter({hasText:"Gespeichert"})).toBeVisible();
    const next=(await page.evaluate(()=>window.adis.invoke("generation.preferences.get"))).value;
    expect(next.videoSeconds).toBe(original.videoSeconds);expect(next.videoFps).toBe(original.videoFps);
    await page.getByLabel("Bildauflösung",{exact:true}).selectOption(original.imageResolution);
    await expect.poll(async()=>(await page.evaluate(()=>window.adis.invoke("generation.preferences.get"))).value.imageResolution).toBe(original.imageResolution);
    await page.screenshot({path:path.join(data,"settings.png")});
    await fs.writeFile(path.join(data,"result.json"),JSON.stringify({version:"0.6.1",actualPackagedUi:true,controlsRendered:true,persisted:true,otherMediaPreferencesPreserved:true,restored:true,original,testedAt:new Date().toISOString()},null,2));
  }finally{
    if(original)await (await app.firstWindow()).evaluate(p=>window.adis.invoke("generation.preferences.save",p),original).catch(()=>{});
    await app.close();
  }
});
