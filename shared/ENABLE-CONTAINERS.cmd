@echo off
setlocal
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\windows\Enable-ContainerFeatures.ps1"
set "ADIS_EXIT=%ERRORLEVEL%"
if not "%ADIS_EXIT%"=="0" echo Fehler. Bitte die Meldung oben pruefen.
pause
exit /b %ADIS_EXIT%
