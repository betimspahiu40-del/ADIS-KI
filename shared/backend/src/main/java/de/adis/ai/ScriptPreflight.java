package de.adis.ai;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Parse only. User scripts are never executed on the host. */
final class ScriptPreflight {
    static void check(Path data,String script,String language){
        if(language.equals("powershell")){checkPowerShell(script);return;}
        if(language.equals("cmd")&&java.util.regex.Pattern.compile("(?im)^\\s*(?:call\\s+)?(?:\\.\\\\)?gradlew(?:\\.bat)?(?:\\s|$)").matcher(script).find())throw new IllegalArgumentException(wrapperHelp());
        if(!language.equals("python"))return;
        String visible=outsideStrings(script);
        if(java.util.regex.Pattern.compile("(?m)^\\s*(?:package\\s+[A-Za-z]|import\\s+androidx?\\.|@Composable|fun\\s+\\w+\\s*\\()|\\b[0-9]+\\.(?:dp|sp)\\b").matcher(visible).find())throw new IllegalArgumentException("Kotlin/Compose ist kein Python. Kotlin als korrekt zitierten Quelltext in eine .kt-Datei schreiben und mit dem Android-Buildwerkzeug bauen; nicht direkt als main.py ausführen.");
        Path config=data.resolve("voice-runtime.json");if(!Files.isRegularFile(config))return;
        Process process=null;
        try{
            var c=Json.map(Json.read(Files.readString(config)));String python=Json.str(c,"python","");if(!Files.isRegularFile(Path.of(python)))return;
            String check="import ast,sys\ntry: ast.parse(sys.stdin.read(),mode='exec')\nexcept SyntaxError as e: print(f'SyntaxError Zeile {e.lineno}: {e.msg}'); sys.exit(2)";
            process=new ProcessBuilder(python,"-I","-c",check).redirectErrorStream(true).start();
            try(var input=process.getOutputStream()){input.write(script.getBytes(StandardCharsets.UTF_8));}
            if(!process.waitFor(8,TimeUnit.SECONDS))throw new IllegalArgumentException("Python-Syntaxprüfung überschreitet das Zeitlimit");
            if(process.exitValue()!=0)throw new IllegalArgumentException("Python-Build-Skript vor Ausführung korrigieren: "+new String(process.getInputStream().readNBytes(4000),StandardCharsets.UTF_8));
        }catch(IllegalArgumentException e){throw e;}catch(Exception e){throw new IllegalArgumentException("Python-Syntaxprüfung nicht möglich: "+e.getMessage(),e);}finally{if(process!=null&&process.isAlive())process.destroyForcibly();}
    }
    private static String wrapperHelp(){return "Gradle-Wrapper-Aufruf vor Ausführung abgelehnt: Im isolierten Builder ist kein Projekt-Wrapper zugesichert. Nutze & 'C:\\tools\\Build-Apk.ps1' -Project 'C:\\job\\input' -Output 'C:\\job\\output\\app.apk'. Der Helfer verwendet installiertes Gradle offline und findet die echte Debug-APK. Erst vollständige Projektstruktur mit gültigen Ressourcen und allen Quelldateien anlegen. Keine leeren XML-Platzhalter oder erfundenen APK-Namen.";}
    private static void checkPowerShell(String script){
        if(!System.getProperty("os.name").startsWith("Windows")){
            if(java.util.regex.Pattern.compile("(?im)^\\s*(?:&\\s*)?(?:\\.\\\\)?gradlew(?:\\.bat)?(?:\\s|$)").matcher(script).find())throw new IllegalArgumentException(wrapperHelp());return;
        }
        String parser="""
            $ErrorActionPreference='Stop'
            [Console]::InputEncoding=New-Object Text.UTF8Encoding($false);[Console]::OutputEncoding=New-Object Text.UTF8Encoding($false)
            $source=[Console]::In.ReadToEnd();$tokens=$null;$errors=$null
            $ast=[Management.Automation.Language.Parser]::ParseInput($source,[ref]$tokens,[ref]$errors)
            if($errors.Count){Write-Output ('PowerShell-Syntax Zeile '+$errors[0].Extent.StartLineNumber+': '+$errors[0].Message);exit 2}
            $homes=@{'$env:gradle_home'='C:/tools/gradle';'$env:android_home'='C:/tools/android';'$env:android_sdk_root'='C:/tools/android';'$env:java_home'='C:/tools/jdk'}
            foreach($assignment in $ast.FindAll({param($item) $item -is [Management.Automation.Language.AssignmentStatementAst]},$true)){
                $variable=$assignment.Left.Extent.Text.ToLowerInvariant()
                if($homes.ContainsKey($variable)){
                    try{$value=[string]$assignment.Right.Expression.SafeGetValue();$value=$value.Replace([char]92,[char]47).TrimEnd('/')}catch{$value=''}
                    if($value -ine $homes[$variable] -and $value -notlike 'C:/job/*'){Write-Output ('ADIS_TOOLCHAIN_PATH '+$variable+' ist vorinstalliert unter '+$homes[$variable]+'. Keine geratenen Host-Pfade setzen. Gradle: C:/tools/gradle/bin/gradle.bat; APK: C:/tools/Build-Apk.ps1.');exit 4}
                }
            }
            $commands=$ast.FindAll({param($item) $item -is [Management.Automation.Language.CommandAst]},$true)
            foreach($command in $commands){$name=$command.GetCommandName();$first=$command.CommandElements[0].Extent.Text.Replace([char]92,[char]47);if(($name -and $name.Replace([char]92,[char]47) -match '(?i)(^|/)gradlew([.]bat)?$') -or $first -match '(?i)/gradlew([.]bat)?[^a-zA-Z0-9_]*$'){Write-Output 'ADIS_GRADLE_WRAPPER';exit 3}}
            """;
        Process process=null;
        try{
            process=new ProcessBuilder("powershell.exe","-NoLogo","-NoProfile","-NonInteractive","-Command",parser).redirectErrorStream(true).start();
            try(var input=process.getOutputStream()){input.write(script.getBytes(StandardCharsets.UTF_8));}
            if(!process.waitFor(8,TimeUnit.SECONDS))throw new IllegalArgumentException("PowerShell-Syntaxprüfung überschreitet das Zeitlimit");
            String output=new String(process.getInputStream().readNBytes(4000),StandardCharsets.UTF_8);
            if(process.exitValue()==3)throw new IllegalArgumentException(wrapperHelp());
            if(process.exitValue()!=0)throw new IllegalArgumentException("Build-Skript vor Ausführung korrigieren: "+output);
        }catch(IllegalArgumentException e){throw e;}catch(Exception e){throw new IllegalArgumentException("PowerShell-Syntaxprüfung nicht möglich: "+e.getMessage(),e);}finally{if(process!=null&&process.isAlive())process.destroyForcibly();}
    }
    static String outsideStrings(String source){
        var out=new StringBuilder();char quote=0;boolean triple=false,comment=false;
        for(int i=0;i<source.length();i++){char ch=source.charAt(i);
            if(comment){if(ch=='\n'){comment=false;out.append(ch);}else out.append(' ');continue;}
            if(quote!=0){if(ch=='\\'){out.append("  ");i++;continue;}if(ch==quote){if(!triple){quote=0;}else if(i+2<source.length()&&source.charAt(i+1)==quote&&source.charAt(i+2)==quote){quote=0;i+=2;out.append("  ");}}out.append(ch=='\n'?'\n':' ');continue;}
            if(ch=='#'){comment=true;out.append(' ');}else if(ch=='\''||ch=='"'){quote=ch;triple=i+2<source.length()&&source.charAt(i+1)==ch&&source.charAt(i+2)==ch;if(triple){i+=2;out.append("  ");}out.append(' ');}else out.append(ch);
        }
        return out.toString();
    }
}
