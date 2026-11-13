. (Join-Path $PSScriptRoot 'Tools.ps1')
& cargo.exe fmt --check --manifest-path crates/windows-tool-runner/Cargo.toml
if($LASTEXITCODE -ne 0){throw 'Rust-Format fehlgeschlagen'}
& cargo.exe clippy --locked --manifest-path crates/windows-tool-runner/Cargo.toml -- -D warnings
if($LASTEXITCODE -ne 0){throw 'Rust-Clippy fehlgeschlagen'}
& cargo.exe test --locked --manifest-path crates/windows-tool-runner/Cargo.toml
if($LASTEXITCODE -ne 0){throw 'Rust-Tests fehlgeschlagen'}
& node.exe scripts/runner-integration.mjs
if($LASTEXITCODE -ne 0){throw 'Windows-Runner-Integration fehlgeschlagen'}
& npm.cmd run typecheck
if($LASTEXITCODE -ne 0){throw 'Typecheck fehlgeschlagen'}
& npm.cmd run lint
if($LASTEXITCODE -ne 0){throw 'Lint fehlgeschlagen'}
& npm.cmd test
if($LASTEXITCODE -ne 0){throw 'Unit-Tests fehlgeschlagen'}
& npm.cmd run test:e2e
if($LASTEXITCODE -ne 0){throw 'Electron-E2E fehlgeschlagen'}
