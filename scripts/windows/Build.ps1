. (Join-Path $PSScriptRoot 'Tools.ps1')
& npm.cmd ci --no-fund
if($LASTEXITCODE -ne 0){throw 'npm ci fehlgeschlagen'}
& node.exe node_modules/electron/install.js
if($LASTEXITCODE -ne 0){throw 'Electron-Runtime fehlt'}
& cargo.exe build --release --locked --manifest-path crates/windows-tool-runner/Cargo.toml
if($LASTEXITCODE -ne 0){throw 'Rust-Build fehlgeschlagen'}
& npm.cmd run typecheck
if($LASTEXITCODE -ne 0){throw 'TypeScript-Pruefung fehlgeschlagen'}
& npm.cmd run lint
if($LASTEXITCODE -ne 0){throw 'Lint fehlgeschlagen'}
& npm.cmd test
if($LASTEXITCODE -ne 0){throw 'Unit-Tests fehlgeschlagen'}
& npm.cmd run build
if($LASTEXITCODE -ne 0){throw 'Electron-Build fehlgeschlagen'}
$env:CSC_IDENTITY_AUTO_DISCOVERY='false'
& npm.cmd run package
if($LASTEXITCODE -ne 0){throw 'EXE-Paketierung fehlgeschlagen'}
