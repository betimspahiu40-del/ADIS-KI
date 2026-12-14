# escape=`
FROM mcr.microsoft.com/dotnet/sdk@sha256:2b4600777bcef9209c18ae1c284bbdbf92edfbfba64728887ccf8eb61051bc25
SHELL ["powershell.exe", "-NoLogo", "-NoProfile", "-Command"]
COPY tools/ C:/tools/
COPY wheels/ C:/wheels/
RUN $ErrorActionPreference='Stop'; $p=Start-Process -FilePath C:\tools\python-installer.exe -ArgumentList '/quiet','InstallAllUsers=1','TargetDir=C:\tools\python','Include_test=0','Include_launcher=0','PrependPath=0' -Wait -PassThru -WindowStyle Hidden; if($p.ExitCode -ne 0){throw ('Python installer exit '+$p.ExitCode)}; C:\tools\python\python.exe -m pip install --no-cache-dir --no-index --find-links C:\wheels -r C:\tools\requirements.txt; if($LASTEXITCODE -ne 0){throw 'Python build tools failed'}; New-Item C:\job -ItemType Directory -Force | Out-Null; icacls C:\tools /grant '*S-1-5-93-2-2:(OI)(CI)M' /T /Q | Out-Null; if($LASTEXITCODE -ne 0){throw 'Builder ACL failed'}
ENV JAVA_HOME="C:\tools\jdk" GRADLE_HOME="C:\tools\gradle" ANDROID_HOME="C:\tools\android" ANDROID_SDK_ROOT="C:\tools\android" GRADLE_USER_HOME="C:\tools\gradle-home" DOTNET_CLI_TELEMETRY_OPTOUT="1" DOTNET_SKIP_FIRST_TIME_EXPERIENCE="1" PYTHONUTF8="1" JAVA_TOOL_OPTIONS="-Xmx1024m"
ENV PATH="C:\tools\node;C:\tools\python;C:\tools\python\Scripts;C:\tools\jdk\bin;C:\tools\android\build-tools\35.0.0;C:\tools\gradle\bin;C:\Program Files\dotnet;C:\Windows\system32;C:\Windows;C:\Windows\System32\WindowsPowerShell\v1.0"
USER ContainerUser
WORKDIR C:\job
CMD ["powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive", "-Command", "Get-Content C:\\tools\\BUILD-HELP.md"]
