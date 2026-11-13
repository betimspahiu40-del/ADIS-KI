@echo off
cd /d "%~dp0"
node.exe "%~dp0scripts\start.mjs"
if errorlevel 1 pause
