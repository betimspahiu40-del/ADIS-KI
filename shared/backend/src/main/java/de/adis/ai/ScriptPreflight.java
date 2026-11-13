package de.adis.ai;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Parse only. User scripts are never executed on the host. */
final class ScriptPreflight {
    static void check(Path data,String script,String language){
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
