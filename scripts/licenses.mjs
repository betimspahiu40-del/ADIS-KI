import fs from 'node:fs/promises';
const lock=JSON.parse(await fs.readFile('package-lock.json','utf8'));
let output='ADIS KI Desktop — third-party notices\n\nApplication source: private ADIS project; no redistribution license selected.\nElectron and Chromium notices are included with the Electron runtime.\nRust crates: Cargo.lock; Rust and windows-rs are MIT/Apache-2.0. GCC runtime is covered by GCC Runtime Library Exception.\n\n';
for(const [folder,meta] of Object.entries(lock.packages)){if(!folder||meta.dev)continue;try{const manifest=JSON.parse(await fs.readFile(folder+'/package.json','utf8'));output+=`\n${manifest.name} ${manifest.version} — ${manifest.license||meta.license||'see package'}\n`;for(const filename of ['LICENSE','LICENSE.md','LICENSE.txt','license','license.md','LICENCE']){try{output+=await fs.readFile(folder+'/'+filename,'utf8');output+='\n';break;}catch{}}}catch{}}
await fs.writeFile('resources/THIRD-PARTY-NOTICES.txt',output);
