package de.adis.ai;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.*;

/** Persistent source trees. Generated code is only built in an approved isolated job. */
final class AndroidProjects {
    private static final Pattern CRASH_FRAME=Pattern.compile("^((?:[\\w$]+\\.)+[\\w$]+)\\.[\\w$<>-]+\\(([\\w$-]+\\.(?:java|kt)):([1-9]\\d{0,6})\\)$");
    private static final Pattern UI_RESOURCE=Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)*:id/[A-Za-z][A-Za-z0-9_]*");
    private static final Pattern UI_INPUT=Pattern.compile("[A-Za-z0-9._@-]+(?: [A-Za-z0-9._@-]+)*");
    private static final Pattern USER_UI_CHECK=Pattern.compile("(?ms)^```android-ui-check\\h*\\R(.*?)\\R```\\h*$");
    private static final Pattern GRADLE_SOURCE_PATH=Pattern.compile("^(?:app/)?src/main/(java/.+|res/.+|AndroidManifest\\.xml)$");
    private final Path root;private final FileService files;private final Sandbox sandbox;private Set<String> platformResources=Set.of();private long platformStamp=-1;
    AndroidProjects(Path root,FileService files,Sandbox sandbox)throws IOException{this.root=root.toAbsolutePath().normalize();this.files=files;this.sandbox=sandbox;Files.createDirectories(this.root);if(Files.isSymbolicLink(this.root))throw new IOException("Ungültiger Projektordner");}
    void register(ToolRegistry tools){
        var id=Json.obj("type","string");var text=Json.obj("type","string");
        tools.add("android_project_environment","Zeigt tatsächliche Dateien im installierten Builder-Snapshot und zwischengespeicherte Maven-Versionen. query kann z.B. appcompat, compose oder kotlin sein. Nur vorhandene Bibliotheken als verfügbar behandeln; der Offline-Build prüft die vollständige Auflösung. Keine SDK-/Gradle-Pfade erfinden.",schema(Json.obj("query",text,"offset",Json.obj("type","integer")),List.of()),a->environment(Json.str(a,"query",""),Json.integer(a,"offset",0)));
        tools.add("android_project_create","Erstellt ein Android-Quellprojekt mit Manifest, Ressourcen, leerer MainActivity und privatem Entwicklungsschlüssel. Die Activity muss vor dem Build mit der gewünschten Oberfläche und Funktion implementiert werden. native: Java/Android-SDK ohne externe Bibliotheken; gradle: vollständiges AGP-8.7.3-Projekt. Danach mit android_project_read die echten Dateipfade und Hashes lesen und die gewünschte App implementieren. Noch keine APK gebaut.",schema(Json.obj("name",Json.obj("type","string","description","Der vom Nutzer gewünschte App-Name, zum Beispiel Wasser Mini. Kein Werkzeugname."),"packageName",text,"template",Json.obj("type","string","enum",List.of("native","gradle"))),List.of("name","packageName","template")),a->create(Json.str(a,"name",""),Json.str(a,"packageName",""),Json.str(a,"template","")));
        tools.add("android_project_read","Liest echte Projektdateien oder die Dateiliste. projectId aus create verwenden, keine Pfade erfinden. path leer liefert die Dateiliste und Laufzeitpfade. Dateiinhalt ist paginiert; offset ist Zeichenoffset. sha256 wird für Änderungen benötigt. Private Signierschlüssel werden nicht als Text gelesen.",schema(Json.obj("projectId",id,"path",text,"offset",Json.obj("type","integer")),List.of("projectId")),a->read(Json.str(a,"projectId",""),Json.str(a,"path",""),Json.integer(a,"offset",0)));
        var item=schema(Json.obj("path",text,"content",text,"expectedSha256",text,"mode",Json.obj("type","string","enum",List.of("replace","append"))),List.of("path","content"));
        tools.add("android_project_write_batch","Schreibt zusammengehörige Projektdateien. Bestehende Dateien zuerst mit android_project_read lesen. expectedSha256 im Chat weglassen; der Server bindet die gelesene Dateiversion. mode=append schreibt große Dateien abschnittsweise. Keine Abhängigkeiten voraussetzen, die nicht im Projekt vorhanden sind.",schema(Json.obj("projectId",id,"writes",Json.obj("type","array","minItems",1,"maxItems",8,"items",item)),List.of("projectId","writes")),a->writeBatch(Json.str(a,"projectId",""),Json.list(a.get("writes"))));
        tools.add("android_project_patch","Ändert genau eine eindeutig vorhandene Textstelle einer gelesenen Projektdatei. find muss genau einmal vorkommen. expectedSha256 im Chat weglassen; der Server bindet die gelesene Dateiversion.",schema(Json.obj("projectId",id,"path",text,"find",text,"replace",text,"expectedSha256",text),List.of("projectId","path","find","replace")),a->patch(Json.str(a,"projectId",""),Json.str(a,"path",""),Json.str(a,"find",""),Json.str(a,"replace",""),Json.str(a,"expectedSha256","")));
        var uiText=Json.obj("type","string","minLength",1,"maxLength",180);
        var uiProperties=Json.obj("tapText",uiText,"resourceId",uiText,"expectedText",uiText,"relaunch",Json.obj("type","boolean"),
                "inputText",Json.obj("type","string","minLength",1,"maxLength",120));
        var uiStep=schema(uiProperties,List.of("expectedText"));
        var uiCheckProperties=new LinkedHashMap<>(uiProperties);
        uiCheckProperties.put("steps",Json.obj("type","array","minItems",1,"maxItems",8,"items",uiStep));
        var uiCheck=schema(uiCheckProperties,List.of());
        tools.add("android_project_prepare_build","Bereitet einen echten APK-Build vor und gibt eine Freigabe zurück. Gib uiCheck.steps für den Nutzerablauf an. Klick oder Eingabe: wähle genau ein Ziel (sichtbarer tapText oder vollständige resourceId). Optional tippt inputText in das fokussierte Eingabefeld. Eingabe akzeptiert ASCII-Buchstaben, Ziffern, Leerzeichen und ._@-. expectedText muss sich nach der Aktion zeigen. Für gespeicherte Daten am Ende {relaunch:true,expectedText:...} prüfen. Dieser Schritt startet nur die Test-App neu und braucht kein Klickziel.",
                schema(Json.obj("projectId",id,"runner",Json.obj("type","string","enum",List.of("container")),"uiCheck",uiCheck),List.of("projectId","runner")),
                a->prepareBuild(Json.str(a,"projectId",""),Json.str(a,"runner","container"),Json.map(a.getOrDefault("uiCheck",Map.of()))));
    }
    private static Map<String,Object> schema(Map<String,Object> properties,List<String> required){return Json.obj("type","object","properties",properties,"required",required,"additionalProperties",false);}
    static final class FrameworkResourceException extends IOException{
        final String reference;final List<String> alternatives;
        FrameworkResourceException(String reference,List<String> alternatives){this(reference,alternatives,"");}
        FrameworkResourceException(String reference,List<String> alternatives,String path){
            super((path.isBlank()?"":path+": ")+"Framework-Ressource "+reference+" ist im installierten Android-SDK nicht öffentlich verfügbar."
                    +(alternatives.isEmpty()?" Verwende eine eigene Ressource.":" Verfügbare Alternativen: "+String.join(", ",alternatives)));
            this.reference=reference;this.alternatives=alternatives;
        }
    }
    static final class NativeXmlClassException extends IOException{
        final String path;final List<String> alternatives;
        NativeXmlClassException(String path,String missing,List<String> alternatives){super("Native XML-Datei "+path+" verwendet die nicht installierte Bibliotheksklasse "+missing+". Tatsächlich vorhandene SDK-Layouts: "+String.join(", ",alternatives)+". Das vollständige Layout mit vorhandenen SDK-Views umsetzen, nicht bloß einzelne Constraint-Attribute entfernen. IDs und Klickfunktionen aus der echten Activity erhalten und verbinden.");this.path=path;this.alternatives=alternatives;}
    }
    static void checkNativeXmlClass(String path,String name,Set<String> sdk,Set<String> local)throws NativeXmlClassException{
        if(sdk.isEmpty()||!name.startsWith("androidx.")&&!name.startsWith("com.google.android.material.")||sdk.contains(name)||local.contains(name))return;
        var alternatives=List.of("android.widget.LinearLayout","android.widget.FrameLayout","android.widget.RelativeLayout","android.widget.ScrollView").stream().filter(sdk::contains).toList();throw new NativeXmlClassException(path,name,alternatives);
    }
    private Set<String> platformClasses()throws IOException{Path jar=root.getParent().resolve("windows-sandbox-image/tools/android/platforms/android-35/android.jar");if(!Files.isRegularFile(jar))return Set.of();var names=new HashSet<String>();try(var zip=new ZipFile(jar.toFile())){zip.stream().filter(e->e.getName().endsWith(".class")).forEach(e->names.add(e.getName().substring(0,e.getName().length()-6).replace('/','.')));}return names;}
    private Set<String> platformResources()throws IOException{
        Path tools=root.getParent().resolve("windows-sandbox-image/tools"),jar=tools.resolve("android/platforms/android-35/android.jar"),aapt=tools.resolve("android/build-tools/35.0.0/aapt2.exe");
        if(!Files.isRegularFile(jar)||!Files.isRegularFile(aapt))return Set.of();long stamp=Files.getLastModifiedTime(jar).toMillis();if(stamp==platformStamp)return platformResources;
        Path dump=Files.createTempFile(root,"sdk-resources-",".txt");Process process=null;
        try{
            process=new ProcessBuilder(aapt.toString(),"dump","resources",jar.toString()).redirectErrorStream(true).redirectOutput(dump.toFile()).start();
            if(!process.waitFor(15,TimeUnit.SECONDS))throw new IOException("Installierte SDK-Ressourcenprüfung hat nicht geantwortet");
            if(process.exitValue()!=0||Files.size(dump)>32L*1024*1024)throw new IOException("Installierte SDK-Ressourcen konnten nicht geprüft werden");
            var found=new TreeSet<String>();
            var pattern=java.util.regex.Pattern.compile("^\\s*resource\\s+0x[0-9a-fA-F]+\\s+([a-z_]+/[^ ]+)\\s+PUBLIC(?:\\s|$)");
            try(var lines=Files.lines(dump,StandardCharsets.UTF_8)){
                lines.forEach(line->{var match=pattern.matcher(line);if(match.find())found.add("@android:"+match.group(1));});
            }
            if(found.isEmpty())throw new IOException("SDK enthält keine bestätigten öffentlichen Framework-Ressourcen");
            platformResources=Set.copyOf(found);platformStamp=stamp;return platformResources;
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("SDK-Prüfung unterbrochen",e);}finally{if(process!=null&&process.isAlive())process.destroyForcibly();Files.deleteIfExists(dump);}
    }
    static void checkFrameworkResource(String value,Set<String> available)throws FrameworkResourceException{
        if(available.isEmpty()||!value.matches("@android:[a-z_]+/[A-Za-z0-9_.]+")||available.contains(value))return;
        String type=value.substring(0,value.indexOf('/')+1);
        var choices=available.stream().filter(s->s.startsWith(type))
                .sorted(Comparator.comparing((String x)->!x.equals("@android:style/Theme.Material.NoActionBar"))
                        .thenComparing(x->!x.contains("NoActionBar")).thenComparing(x->x)).limit(8).toList();
        throw new FrameworkResourceException(value,choices);
    }
    synchronized Map<String,Object> environment(String query,int offset)throws IOException{
        if(offset<0)throw new IllegalArgumentException("offset muss mindestens 0 sein");Path tools=root.getParent().resolve("windows-sandbox-image/tools"),cache=tools.resolve("gradle-home/caches/modules-2/files-2.1");var matches=new ArrayList<Object>();String find=query.toLowerCase(Locale.ROOT);
        if(Files.isDirectory(cache,LinkOption.NOFOLLOW_LINKS))try(var groups=Files.list(cache)){for(Path group:groups.filter(p->Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(p)).sorted().toList())try(var artifacts=Files.list(group)){for(Path artifact:artifacts.filter(p->Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(p)).sorted().toList()){String coordinate=group.getFileName()+":"+artifact.getFileName();if(!coordinate.toLowerCase(Locale.ROOT).contains(find))continue;try(var versions=Files.list(artifact)){for(Path version:versions.filter(p->Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(p)).sorted().toList())matches.add(coordinate+":"+version.getFileName());}}}}
        var resources=platformResources();
        var styles=resources.stream().filter(s->s.startsWith("@android:style/")&&s.toLowerCase(Locale.ROOT).contains(find)).sorted().toList();
        var matchingResources=find.isBlank()?List.of():resources.stream().filter(s->!s.startsWith("@android:style/")&&s.toLowerCase(Locale.ROOT).contains(find)).sorted().skip(offset).limit(50).toList();
        int first=Math.min(offset,matches.size()),end=Math.min(first+100,matches.size());
        return Json.obj("frameworkStyles",styles.stream().skip(offset).limit(100).toList(),"frameworkResources",matchingResources,"frameworkStylesVerified",!resources.isEmpty(),"source","installed Windows Sandbox tool snapshot","runtimePaths",SandboxRecovery.toolchain(),"cacheInventoryAvailable",Files.isDirectory(cache,LinkOption.NOFOLLOW_LINKS),"android35Present",Files.isRegularFile(tools.resolve("android/platforms/android-35/android.jar")),"gradlePresent",Files.isRegularFile(tools.resolve("gradle/bin/gradle.bat")),"cachedCoordinates",matches.subList(first,end),"nextOffset",end,"hasMore",end<matches.size(),"note","Vorhandene Cache-Koordinaten sind kein erfolgreicher Build. Nicht gelistete Abhängigkeiten nicht voraussetzen. Ein vollständiger Offline-Build und echte APK bleiben erforderlich.");
    }
    private Path directory(String id)throws IOException{try{if(!UUID.fromString(id).toString().equalsIgnoreCase(id))throw new IllegalArgumentException("Ungültige Projekt-ID");}catch(IllegalArgumentException error){throw new IllegalArgumentException("Ungültige Projekt-ID");}Path dir=root.resolve(id);if(!Files.isRegularFile(dir.resolve("project.json"),LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(dir)||!dir.toRealPath().getParent().equals(root.toRealPath()))throw new IOException("Projekt nicht vorhanden");return dir;}
    private Path source(String id)throws IOException{return directory(id).resolve("files");}
    private static Path safe(Path base,String relative,boolean parents)throws IOException{
        String name=relative.replace('\\','/');if(name.isBlank()||name.startsWith("/")||name.endsWith("/")||name.contains(":"))throw new IllegalArgumentException("Relativen Projektdateipfad verwenden");
        String[] parts=name.split("/",-1);for(String part:parts)if(part.isEmpty()||part.equals(".")||part.equals("..")||part.length()>240||part.matches(".*[\\x00-\\x1f<>\"|?*].*")||part.endsWith(".")||part.endsWith(" ")||part.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?"))throw new IllegalArgumentException("Ungültiger Projektdateipfad");
        Path path=base.resolve(String.join("/",parts)).normalize();if(!path.startsWith(base))throw new SecurityException("Projektpfad verlassen");
        Path current=base;for(int i=0;i<parts.length-1;i++){current=current.resolve(parts[i]);if(Files.exists(current,LinkOption.NOFOLLOW_LINKS)){if(!Files.isDirectory(current,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(current)||!current.toRealPath().startsWith(base.toRealPath()))throw new SecurityException("Verknüpfung im Projektpfad");}else if(parents)Files.createDirectory(current);}
        if(Files.exists(path,LinkOption.NOFOLLOW_LINKS)&&(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(path)||!path.toRealPath().startsWith(base.toRealPath())))throw new SecurityException("Keine reguläre Projektdatei");return path;
    }
    private static boolean signing(String path){return path.equalsIgnoreCase("sandbox-build-key.jks")||path.toLowerCase(Locale.ROOT).endsWith(".keystore")||path.toLowerCase(Locale.ROOT).endsWith(".jks");}
    private static String hash(Path file)throws IOException{try{var digest=MessageDigest.getInstance("SHA-256");try(var in=Files.newInputStream(file)){byte[] b=new byte[65536];int n;while((n=in.read(b))>=0)digest.update(b,0,n);}return HexFormat.of().formatHex(digest.digest());}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private void space(long extra)throws IOException{long used;try(var walk=Files.walk(root)){used=walk.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).mapToLong(p->{try{return Files.size(p);}catch(IOException e){throw new UncheckedIOException(e);}}).sum();}used+=((Number)files.storage().get("usedBytes")).longValue();if(used+extra>FileService.WORKSPACE_LIMIT)throw new IOException("Projekt und Workspace überschreiten zusammen 4 GiB");if(Files.getFileStore(root).getUsableSpace()<extra+64L*1024*1024)throw new IOException("Zu wenig freier Speicher für die Projektänderung");}
    private static void put(Path path,String text)throws IOException{Files.createDirectories(path.getParent());Files.writeString(path,text,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}
    private static String xml(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
    private static String activityPath(String packageName, String template) {
        String root = "gradle".equals(template) ? "app/src/main/java/" : "src/";
        return root + packageName.replace('.', '/') + "/MainActivity.java";
    }
    private static String starterActivity(String packageName) {
        return "package " + packageName + ";\n\nimport android.app.Activity;\n\npublic class MainActivity extends Activity {\n}\n";
    }
    private void requireImplementedActivity(Path base, Map<String,Object> project) throws IOException {
        String packageName = Json.str(project, "packageName", "");
        Path activity = safe(base, activityPath(packageName, Json.str(project, "template", "")), true);
        if (!Files.isRegularFile(activity, LinkOption.NOFOLLOW_LINKS)) return;
        String source = Files.readString(activity);
        String compact = source.replaceAll("\\s+", "");
        boolean oldCounter = compact.contains("state.getInt(\"count\",0)") &&
                compact.contains("counter.setText(String.valueOf(count))") &&
                source.contains("Schritt hinzufügen");
        if (oldCounter || compact.equals(starterActivity(packageName).replaceAll("\\s+", ""))) {
            throw new IllegalArgumentException("MainActivity enthält noch die unveränderte Vorlage. Baue zuerst die vom Nutzer gewünschte Oberfläche und Funktion mit android_project_read und android_project_write_batch.");
        }
    }
    private static String artifactStem(String name) {
        String stem = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "").replaceAll("[^A-Za-z0-9_-]+", "-")
                .replaceAll("^[^A-Za-z0-9]+|[-_]+$", "");
        if (stem.isEmpty()) return "App";
        if (stem.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])")) return "App-" + stem;
        return stem;
    }
    synchronized Map<String,Object> create(String name,String packageName,String template)throws Exception{
        if(name.isBlank()||name.length()>80||name.chars().anyMatch(c->c<32))throw new IllegalArgumentException("App-Name: 1 bis 80 sichtbare Zeichen");
        if(name.strip().matches("(?i)android_project_(create|read|environment|write_batch|patch|prepare_build)"))
            throw new IllegalArgumentException("Beim App-Namen steht ein Werkzeugname. Verwende den ausdrücklich gewünschten Namen oder wähle einen passenden App-Namen.");
        if(!packageName.matches("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+")||packageName.length()>160||!javax.lang.model.SourceVersion.isName(packageName,javax.lang.model.SourceVersion.RELEASE_8))throw new IllegalArgumentException("Gültigen Android-Paketnamen wie de.adis.meineapp verwenden");
        if(!Set.of("native","gradle").contains(template))throw new IllegalArgumentException("Vorhandene Vorlage native oder gradle wählen");space(65536);
        String id=Store.id();Path dir=root.resolve(id),base=dir.resolve("files");Files.createDirectories(base);
        String prefix=template.equals("gradle")?"app/src/main/":"";String javaPath=activityPath(packageName,template);
        put(base.resolve(prefix+"AndroidManifest.xml"),"<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\""+(template.equals("native")?" package=\""+packageName+"\"":"")+"><uses-sdk android:minSdkVersion=\"26\" android:targetSdkVersion=\"35\"/><application android:label=\"@string/app_name\" android:theme=\"@android:style/Theme.Material.NoActionBar\" android:allowBackup=\"false\"><activity android:name=\""+packageName+".MainActivity\" android:exported=\"true\"><intent-filter><action android:name=\"android.intent.action.MAIN\"/><category android:name=\"android.intent.category.LAUNCHER\"/></intent-filter></activity></application></manifest>\n");
        put(base.resolve(prefix+"res/values/strings.xml"),"<resources><string name=\"app_name\">"+xml(name).replace("'","\\'")+"</string></resources>\n");
        put(base.resolve(javaPath), starterActivity(packageName));
        if(template.equals("gradle")){
            put(base.resolve("settings.gradle.kts"),"pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }\ndependencyResolutionManagement { repositories { google(); mavenCentral() } }\nrootProject.name=\"AdisAndroidProject\"\ninclude(\":app\")\n");
            put(base.resolve("build.gradle.kts"),"plugins { id(\"com.android.application\") version \"8.7.3\" apply false }\n");
            put(base.resolve("gradle.properties"),"org.gradle.jvmargs=-Xmx1536m -Dfile.encoding=UTF-8\norg.gradle.workers.max=1\n");
            put(base.resolve("app/build.gradle.kts"),"plugins { id(\"com.android.application\") }\nandroid { namespace=\""+packageName+"\"; compileSdk=35\n defaultConfig { applicationId=\""+packageName+"\"; minSdk=26; targetSdk=35; versionCode=1; versionName=\"1.0\" }\n signingConfigs { create(\"projectLocal\") { storeFile=rootProject.file(\"sandbox-build-key.jks\"); storePassword=\"android\"; keyAlias=\"androiddebugkey\"; keyPassword=\"android\" } }\n buildTypes { getByName(\"debug\") { signingConfig=signingConfigs.getByName(\"projectLocal\") } }\n compileOptions { sourceCompatibility=JavaVersion.VERSION_1_8; targetCompatibility=JavaVersion.VERSION_1_8 }\n}\n");
        }
        String executable=System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool";Path keytool=Path.of(System.getProperty("java.home"),"bin",executable);
        var process=new ProcessBuilder(keytool.toString(),"-genkeypair","-storetype","PKCS12","-keystore",base.resolve("sandbox-build-key.jks").toString(),"-storepass","android","-keypass","android","-alias","androiddebugkey","-dname","CN=ADIS Local Project","-keyalg","RSA","-keysize","2048","-validity","3650","-noprompt").redirectErrorStream(true).redirectOutput(dir.resolve("keytool.log").toFile()).start();
        if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();throw new IOException("Projekt-Signierschlüssel konnte nicht rechtzeitig erstellt werden");}if(process.exitValue()!=0)throw new IOException("Projekt-Signierschlüssel konnte nicht erstellt werden");
        Files.writeString(dir.resolve("project.json"),Json.write(Json.obj("id",id,"name",name,"packageName",packageName,"template",template,"created",Store.now())),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);return read(id,"",0);
    }
    synchronized Map<String,Object> read(String id,String relative,int offset)throws IOException{
        if(offset<0)throw new IllegalArgumentException("offset muss mindestens 0 sein");Path base=source(id);var info=Json.map(Json.read(Files.readString(directory(id).resolve("project.json"))));
        if(relative.isBlank()){var paths=new ArrayList<Path>();try(var walk=Files.walk(base)){for(Path p:walk.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).sorted().toList()){String name=base.relativize(p).toString().replace('\\','/');if(!signing(name))paths.add(p);}}
            var items=new ArrayList<Object>();for(int i=offset;i<Math.min(paths.size(),offset+100);i++){Path p=paths.get(i);items.add(Json.obj("path",base.relativize(p).toString().replace('\\','/'),"bytes",Files.size(p),"sha256",hash(p)));}
            return Json.obj("project",info,"files",items,"nextOffset",offset+items.size(),"hasMore",offset+items.size()<paths.size(),"signingKeyPresent",Files.isRegularFile(base.resolve("sandbox-build-key.jks")),"runtime",Json.obj("inputs","C:\\job\\input","project","C:\\job\\project","outputs","C:\\job\\output","tools",SandboxRecovery.toolchain()),"next","Lies die echte Activity und Ressourcen. Implementiere die Nutzeraufgabe mit write_batch oder patch; danach prepare_build. Noch keine APK gebaut.");}
        if(signing(relative))throw new SecurityException("Private Signierschlüssel sind keine Modelldaten");
        String requested=relative.replace('\\','/');
        Path file=safe(base,requested,false);
        if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS)&&"native".equals(info.get("template"))){
            var gradle=GRADLE_SOURCE_PATH.matcher(requested);
            if(gradle.matches()){
                String suffix=gradle.group(1);
                String nativePath=suffix.startsWith("java/")?"src/"+suffix.substring(5):suffix;
                Path candidate=safe(base,nativePath,false);
                if(Files.isRegularFile(candidate,LinkOption.NOFOLLOW_LINKS))file=candidate;
            }
        }
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))throw new FileNotFoundException(
                "Projektdatei "+requested+" fehlt. android_project_read ohne path zeigt den vorhandenen Projektbaum.");
        String actual=base.relativize(file).toString().replace('\\','/');
        StringBuilder chunk=new StringBuilder();boolean more;
        try(var reader=Files.newBufferedReader(file,StandardCharsets.UTF_8)){long remaining=offset;while(remaining>0){long skipped=reader.skip(remaining);if(skipped==0){if(reader.read()<0)break;skipped=1;}remaining-=skipped;}char[] b=new char[20000];int n=reader.read(b);if(n>0)chunk.append(b,0,n);more=reader.read()>=0;}
        String next=more?"Rest mit nextOffset lesen.":"Datei ist vollständig gelesen. Jetzt die geforderte Funktion oder den echten Compilerfehler mit patch/write_batch bearbeiten. Diesen unveränderten Inhalt nicht erneut lesen. Danach prepare_build zur Prüfung verwenden.";
        if(!actual.equals(requested))next="Im nativen Projekt ist der tatsächliche Pfad "+actual+". Folgeaufrufe müssen diesen Pfad verwenden. "+next;
        return Json.obj("projectId",id,"path",actual,"sha256",hash(file),"content",chunk.toString(),
                "nextOffset",offset+chunk.length(),"hasMore",more,"next",next);
    }
    synchronized Map<String,Object> readEmulatorSource(String id,Map<String,Object> approval,Map<String,Object> report)throws IOException{
        var frames=SandboxRecovery.androidCrashFrames(report);
        boolean uiFailure="user-interface".equals(report.get("stage"))&&SandboxRecovery.androidRuntimeRepairAllowed(report,approval);
        if(frames.isEmpty()&&!uiFailure)return Map.of();
        Path project=directory(id),base=project.resolve("files");
        var metadata=Json.map(Json.read(Files.readString(project.resolve("project.json"))));
        String packageName=Json.str(metadata,"packageName","");
        if(!packageName.equals(Json.str(report,"package","")))return Map.of();
        String archiveName=Json.str(approval,"sourceArchive","");
        String revision=Json.str(approval,"sourceRevision","");
        if(archiveName.isBlank()||!revision.matches("[a-f0-9]{64}"))return Map.of();
        Path archive=files.path(archiveName);
        if(!Files.isRegularFile(archive,LinkOption.NOFOLLOW_LINKS)||!hash(archive).equals(revision))return Map.of();

        try(var frozen=new ZipFile(archive.toFile())){
            for(String frame:frames){
                var match=CRASH_FRAME.matcher(frame);
                if(!match.matches())continue;
                int line=Integer.parseInt(match.group(3));
                var source=readFrozenClass(id,base,frozen,match.group(1),match.group(2),line);
                if(!source.isEmpty()){
                    source.put("crashLine",line);
                    return source;
                }
            }
            String activity=Json.str(report,"activity","");
            if(uiFailure&&activity.startsWith(packageName+".")&&javax.lang.model.SourceVersion.isName(activity)){
                String className=activity.substring(activity.lastIndexOf('.')+1);
                for(String extension:List.of(".java",".kt")){
                    var source=readFrozenClass(id,base,frozen,activity,className+extension,0);
                    if(!source.isEmpty())return source;
                }
            }
        }
        return Map.of();
    }

    private Map<String,Object> readFrozenClass(String id,Path base,ZipFile frozen,String className,String file,int line)throws IOException{
        String packagePath=className.substring(0,className.lastIndexOf('.')).replace('.','/');
        String languageDirectory=file.endsWith(".kt")?"kotlin":"java";
        for(String root:List.of("src/","app/src/main/"+languageDirectory+"/")){
            String relative=root+packagePath+"/"+file;
            var entry=frozen.getEntry(relative);
            if(entry==null||entry.getSize()<0||entry.getSize()>64*1024)continue;
            Path candidate=safe(base,relative,false);
            if(!Files.isRegularFile(candidate,LinkOption.NOFOLLOW_LINKS)||Files.size(candidate)!=entry.getSize())continue;
            try(var input=frozen.getInputStream(entry)){
                if(!Arrays.equals(Files.readAllBytes(candidate),input.readNBytes(64*1024+1)))continue;
            }
            var source=read(id,relative,0);
            if(!Json.bool(source,"hasMore",false)&&Json.str(source,"content","").lines().count()>=line)return source;
        }
        return Map.of();
    }

    synchronized Map<String,Object> writeBatch(String id,List<Object> entries)throws IOException{
        return applyBatch(id,entries,false);
    }
    private Map<String,Object> applyBatch(String id,List<Object> entries,boolean assembled)throws IOException{
        if(entries.isEmpty()||entries.size()>8)throw new IllegalArgumentException("Ein bis acht zusammengehörige Projektdateien pro Aufruf");Path base=source(id),dir=directory(id);var seen=new HashSet<String>();var plans=new ArrayList<Map<String,Object>>();
        for(Object value:entries){var e=Json.map(value);String relative=Json.str(e,"path","").replace('\\','/');if(signing(relative)||!seen.add(relative.toLowerCase(Locale.ROOT)))throw new SecurityException("Signierschlüssel und doppelte Dateipfade sind geschützt");Path target=safe(base,relative,true);boolean exists=Files.exists(target,LinkOption.NOFOLLOW_LINKS);String expected=Json.str(e,"expectedSha256","");if(!exists&&!expected.isBlank())throw new IllegalArgumentException("Neue Projektdatei "+relative+" existiert noch nicht. expectedSha256 muss dafür leer sein oder entfallen; keine fremde Datei-Prüfsumme verwenden.");if(exists&&!hash(target).equals(expected))throw new IllegalArgumentException("Vorhandene Datei zuerst lesen; expectedSha256 muss exakt zu "+relative+" gehören und dem zuletzt gelesenen SHA-256 entsprechen.");String mode=Json.str(e,"mode","replace");if(!Set.of("replace","append").contains(mode))throw new IllegalArgumentException("Ungültiger Schreibmodus");String content=Json.str(e,"content","");if(content.length()>100000&&!assembled)throw new IllegalArgumentException("Große Dateien in Abschnitten mit mode=append schreiben");plans.add(Json.obj("path",relative,"content",content,"mode",mode,"exists",exists));}
        long extra=0;for(var p:plans){Path target=base.resolve(p.get("path").toString());extra+=p.get("content").toString().getBytes(StandardCharsets.UTF_8).length;if(Boolean.TRUE.equals(p.get("exists")))extra+=Files.size(target)*("append".equals(p.get("mode"))?2:1);}space(extra);
        var results=new ArrayList<Object>();Path backup=dir.resolve("backups").resolve(Store.id());
        var committed=new ArrayList<Map<String,Object>>();try{
            for(var p:plans){Path target=safe(base,p.get("path").toString(),true);boolean exists=Boolean.TRUE.equals(p.get("exists"));if(exists){Path old=backup.resolve(p.get("path").toString());Files.createDirectories(old.getParent());Files.copy(target,old);}
                Path temp=Files.createTempFile(target.getParent(),".adis-write-",".tmp");p.put("temp",temp);try(var out=Files.newOutputStream(temp)){if(exists&&"append".equals(p.get("mode")))Files.copy(target,out);out.write(p.get("content").toString().getBytes(StandardCharsets.UTF_8));}}
            for(var p:plans){Path target=safe(base,p.get("path").toString(),true),temp=(Path)p.get("temp");try{Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException e){Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING);}committed.add(p);results.add(Json.obj("path",p.get("path"),"bytes",Files.size(target),"sha256",hash(target)));}
        }catch(IOException|RuntimeException error){Collections.reverse(committed);for(var p:committed)try{Path target=safe(base,p.get("path").toString(),true);if(Boolean.TRUE.equals(p.get("exists")))Files.copy(backup.resolve(p.get("path").toString()),target,StandardCopyOption.REPLACE_EXISTING);else Files.deleteIfExists(target);}catch(Exception rollback){error.addSuppressed(rollback);}throw error;
        }finally{for(var p:plans)if(p.get("temp") instanceof Path temp)Files.deleteIfExists(temp);}
        return Json.obj("projectId",id,"written",results,"backupsPreserved",true,"next","Dateien wurden wirklich gespeichert. Noch kein Build. android_project_prepare_build verwenden.");
    }
    synchronized Map<String,Object> patch(String id,String relative,String find,String replace,String expected)throws IOException{if(find.isEmpty())throw new IllegalArgumentException("find darf nicht leer sein");Path path=safe(source(id),relative,false);if(signing(relative)||Files.size(path)>1024*1024)throw new IllegalArgumentException("Für große Dateien abschnittsweise lesen und schreiben");String old=Files.readString(path);int index=old.indexOf(find);if(index<0)throw new IllegalArgumentException("Textstelle fehlt in "+relative+". Die Datei erneut lesen und nur den tatsächlichen Text ersetzen.");
        if(old.indexOf(find,index+find.length())>=0)throw new IllegalArgumentException("Die Textstelle in "+relative+" kommt mehrfach vor. Mit android_project_write_batch die vollständige Datei mit allen nötigen Änderungen schreiben oder find um eindeutigen Nachbartext erweitern.");
        String edited=old.substring(0,index)+replace+old.substring(index+find.length());if(relative.endsWith(".java")&&javaPatchErrors(path,old).isEmpty()){var errors=javaPatchErrors(path,edited);if(!errors.isEmpty())throw new IOException("Java-Patch wurde nicht gespeichert; der vorhandene gültige Quelltext bleibt erhalten. Tatsächliche Syntaxfehler des vorgeschlagenen Patches: "+String.join("; ",errors));}return applyBatch(id,List.of(Json.obj("path",relative,"content",edited,"expectedSha256",expected)),true);}
    private static List<String> javaPatchErrors(Path path,String text)throws IOException{
        var compiler=javax.tools.ToolProvider.getSystemJavaCompiler();if(compiler==null)throw new IOException("JDK-Prüfung nicht verfügbar");var diagnostics=new javax.tools.DiagnosticCollector<javax.tools.JavaFileObject>();
        var source=new javax.tools.SimpleJavaFileObject(path.toUri(),javax.tools.JavaFileObject.Kind.SOURCE){public CharSequence getCharContent(boolean ignored){return text;}};
        try(var manager=compiler.getStandardFileManager(diagnostics,Locale.ROOT,StandardCharsets.UTF_8)){var task=(com.sun.source.util.JavacTask)compiler.getTask(null,manager,diagnostics,List.of("-proc:none","-Xlint:none"),null,List.of(source));task.parse();return diagnostics.getDiagnostics().stream().filter(d->d.getKind()==javax.tools.Diagnostic.Kind.ERROR).limit(8).map(d->path.getFileName()+":"+d.getLineNumber()+":"+d.getColumnNumber()+": "+d.getMessage(Locale.ROOT)).toList();}
    }
    synchronized Map<String,Object> repairFacts(String id,String error)throws IOException{
        Path base=source(id);var info=Json.map(Json.read(Files.readString(directory(id).resolve("project.json"))));var candidates=new ArrayList<Object>();var layouts=new LinkedHashSet<String>();var ids=new LinkedHashSet<String>();var callbacks=new LinkedHashSet<String>();
        boolean nativeProject="native".equals(info.get("template")),activity=false;Path android=root.getParent().resolve("windows-sandbox-image/tools/android/platforms/android-35/android.jar");if(Files.isRegularFile(android))try(var sdk=new ZipFile(android.toFile())){activity=sdk.getEntry("android/app/Activity.class")!=null;}
        if(nativeProject)try(var walk=Files.walk(base)){for(Path file:walk.filter(p->p.toString().endsWith(".java")&&Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).toList()){String path=base.relativize(file).toString().replace('\\','/');safe(base,path,false);if(Files.size(file)>1024*1024)continue;String text=Files.readString(file);
            if(activity&&error.contains("AppCompatActivity")){for(String imported:List.of("import androidx.appcompat.app.AppCompatActivity;"))if(text.contains(imported))candidates.add(Json.obj("path",path,"find",imported,"replace",""));if(text.contains("extends AppCompatActivity"))candidates.add(Json.obj("path",path,"find","extends AppCompatActivity","replace","extends android.app.Activity"));}
            var layout=java.util.regex.Pattern.compile("R\\.layout\\.([a-z][a-z0-9_]*)").matcher(text);while(layout.find()){String target="res/layout/"+layout.group(1)+".xml";if(!Files.exists(base.resolve(target)))layouts.add(target);}
            var referenced=java.util.regex.Pattern.compile("R\\.id\\.([A-Za-z][A-Za-z0-9_]*)").matcher(text);while(referenced.find())ids.add(referenced.group(1));var callback=java.util.regex.Pattern.compile("public\\s+void\\s+(\\w+)\\s*\\(View\\s").matcher(text);while(callback.find())callbacks.add(callback.group(1));
        }}
        return Json.obj("sdkActivityConfirmed",activity,"patchCandidates",candidates,"missingLayouts",new ArrayList<>(layouts),"referencedViewIds",new ArrayList<>(ids),"publicViewCallbacks",new ArrayList<>(callbacks),"note","Diese Fakten stammen aus dem bestehenden Projekt und installierten SDK. Fehlende Layouts vollständig mit den tatsächlich referenzierten IDs und passenden Klickfunktionen implementieren. Keine leeren Platzhalter. Die vorgeschlagenen SDK-Basisklassenänderungen sind ein Korrekturversuch; der echte Compiler prüft danach weitere Abhängigkeiten.");
    }
    synchronized Map<String,Object> prepareBuild(String id,String runner)throws Exception{
        return prepareBuild(id,runner,Map.of());
    }

    synchronized Map<String,Object> prepareBuild(String id,String runner,Map<String,Object> uiCheck)throws Exception{
        uiCheck=freezeUiCheck(uiCheck);
        Path base=source(id);
        var project=Json.map(Json.read(Files.readString(directory(id).resolve("project.json"))));
        requireImplementedActivity(base,project);
        boolean nativeProject="native".equals(project.get("template"));
        var layouts=validateXml(base,nativeProject);
        validateJavaSyntax(base,nativeProject?Json.str(project,"packageName",""):"",layouts);
        space(65536);
        String stem=artifactStem(Json.str(project,"name","App"));
        String apk="C:\\job\\output\\"+stem+".apk";
        Path archive=Files.createTempFile(root,"project-source-",".zip");String revision,name;
        try{
            try(var zip=new ZipOutputStream(Files.newOutputStream(archive));var walk=Files.walk(base)){
                for(Path path:walk.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).sorted().toList()){
                    String relative=base.relativize(path).toString().replace('\\','/');safe(base,relative,false);
                    var entry=new ZipEntry(relative);entry.setTimeLocal(java.time.LocalDateTime.of(2000,1,1,0,0));
                    zip.putNextEntry(entry);Files.copy(path,zip);zip.closeEntry();
                }
            }
            revision=hash(archive);name="android-project-"+id.substring(0,8)+"-"+revision.substring(0,24)+".zip";
            Path saved=files.path(name);
            if(!Files.exists(saved,LinkOption.NOFOLLOW_LINKS)){space(Files.size(archive));try(var input=Files.newInputStream(archive)){files.writeStream(name,input);}}
            else if(!revision.equals(hash(saved)))throw new IOException("Gespeicherter Projektstand stimmt nicht mit seinem Inhalt überein");
        }finally{Files.deleteIfExists(archive);}
        String script="$ErrorActionPreference='Stop'\r\n$project='C:\\job\\project'\r\nAdd-Type -AssemblyName System.IO.Compression.FileSystem\r\n[IO.Directory]::CreateDirectory($project)|Out-Null\r\n$zip=[IO.Compression.ZipFile]::OpenRead('C:\\job\\input\\"+name+"')\r\ntry{foreach($entry in $zip.Entries){$target=[IO.Path]::GetFullPath([IO.Path]::Combine($project,$entry.FullName));if(-not $target.StartsWith($project+'\\',[StringComparison]::OrdinalIgnoreCase)){throw 'Ungültiger ZIP-Projektpfad'};if($entry.FullName.EndsWith('/')){[IO.Directory]::CreateDirectory($target)|Out-Null}else{[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target))|Out-Null;[IO.Compression.ZipFileExtensions]::ExtractToFile($entry,$target,$true)}}}finally{$zip.Dispose()}\r\n& 'C:\\tools\\Build-Apk.ps1' -Project $project -Output '"+apk+"' -SourceName '"+stem+"'\r\nif(-not(Test-Path -LiteralPath '"+apk+"')){throw 'Keine APK erzeugt'}\r\n& 'C:\\tools\\android\\build-tools\\35.0.0\\apksigner.bat' verify --verbose '"+apk+"'\r\nif($LASTEXITCODE){throw 'APK-Signaturprüfung fehlgeschlagen'}\r\nWrite-Output 'ADIS_PROJECT_APK_VERIFIED'\r\n";
        var approval=sandbox.prepareAndroid(script,name,runner);approval.put("projectId",id);approval.put("project",project);approval.put("sourceArchive",name);approval.put("sourceRevision",revision);
        if(!uiCheck.isEmpty())approval.put("uiCheck",uiCheck);
        return approval;
    }
    static Map<String,Object> userUiCheck(String content){
        var matches=USER_UI_CHECK.matcher(content);
        if(!matches.find())return Map.of();
        String text=matches.group(1).strip();
        if(text.length()>16384||matches.find())throw new IllegalArgumentException("Genau einen Android-Testablauf mit bis zu 16.384 Zeichen angeben.");
        var check=Json.map(Json.read(text));
        if(check.isEmpty())throw new IllegalArgumentException("Android-Testablauf benötigt Schritte und erwartete Ergebnisse.");
        return freezeUiCheck(check);
    }

    static boolean emptyModelCheck(Object value){
        if(!(value instanceof Map<?,?> check))return false;
        if(check.isEmpty())return true;
        return check.keySet().equals(Set.of("steps"))&&check.get("steps") instanceof List<?> steps&&steps.isEmpty();
    }

    private static Map<String,Object> freezeUiCheck(Map<String,Object> check){
        if(check.isEmpty())return Map.of();
        if(!check.containsKey("steps"))return freezeUiStep(check);
        if(!check.keySet().equals(Set.of("steps"))||!(check.get("steps") instanceof List<?> steps)||steps.isEmpty()||steps.size()>8)
            throw new IllegalArgumentException("Ein Testablauf braucht zwischen einem und acht Bedienschritten.");
        return Map.of("steps",steps.stream().map(Json::map).map(AndroidProjects::freezeUiStep).toList());
    }
    private static Map<String,Object> freezeUiStep(Map<String,Object> step){
        if(step.containsKey("relaunch")){
            if(!step.keySet().equals(Set.of("relaunch","expectedText"))||!Boolean.TRUE.equals(step.get("relaunch"))||
                    !(step.get("expectedText") instanceof String expected)||expected.isBlank()||expected.length()>180)
                throw new IllegalArgumentException("Ein Neustart-Schritt braucht relaunch=true und den erwarteten Text.");
            return Map.copyOf(step);
        }
        if(!Set.of("tapText","resourceId","expectedText","inputText").containsAll(step.keySet())||
                !step.containsKey("expectedText")||step.containsKey("tapText")==step.containsKey("resourceId")||
                step.values().stream().anyMatch(value->!(value instanceof String text)||text.isBlank()||text.length()>180))
            throw new IllegalArgumentException("Jeder Bedienschritt braucht ein eindeutiges Ziel und einen erwarteten sichtbaren Text.");
        if(step.get("resourceId") instanceof String id&&!UI_RESOURCE.matcher(id).matches())
            throw new IllegalArgumentException("Ungültige Ressourcen-ID für den Android-Test.");
        if(step.get("inputText") instanceof String input&&(input.length()>120||!UI_INPUT.matcher(input).matches()))
            throw new IllegalArgumentException("Ungültige Testeingabe. Verwende ASCII-Buchstaben, Ziffern, Leerzeichen oder ._@-.");
        return Map.copyOf(step);
    }
    private Set<String> validateXml(Path base,boolean nativeProject)throws IOException{
        var availableResources=platformResources();var sdkClasses=nativeProject?platformClasses():Set.<String>of();var localClasses=new HashSet<String>();if(nativeProject)try(var walk=Files.walk(base)){for(Path f:walk.filter(p->p.toString().endsWith(".java")&&Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).toList()){String relative=base.relativize(f).toString().replace('\\','/');safe(base,relative,false);if(Files.size(f)>1024*1024)continue;var pkg=java.util.regex.Pattern.compile("(?m)^\\s*package\\s+([A-Za-z0-9_.]+)\\s*;").matcher(Files.readString(f));if(pkg.find())localClasses.add(pkg.group(1)+"."+f.getFileName().toString().replaceFirst("\\.java$",""));}}
        var layouts=new HashSet<String>();
        var resources=new AndroidNativeResources();
        if(nativeProject&&Files.isDirectory(base.resolve("res"),LinkOption.NOFOLLOW_LINKS))try(var entries=Files.walk(base.resolve("res"))){
            entries.filter(file->Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))
                .forEach(file->resources.file(base.relativize(file).toString().replace('\\','/')));
        }

        try{var factory=javax.xml.parsers.SAXParserFactory.newInstance();factory.setNamespaceAware(true);factory.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING,true);factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);factory.setFeature("http://xml.org/sax/features/external-general-entities",false);factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);factory.setXIncludeAware(false);var parser=factory.newSAXParser().getXMLReader();parser.setProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD,"");parser.setProperty(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");parser.setContentHandler(new org.xml.sax.helpers.DefaultHandler());parser.setErrorHandler(new org.xml.sax.helpers.DefaultHandler(){public void error(org.xml.sax.SAXParseException e)throws org.xml.sax.SAXException{throw e;}public void fatalError(org.xml.sax.SAXParseException e)throws org.xml.sax.SAXException{throw e;}});
            try(var walk=Files.walk(base)){
                for(Path file:walk.filter(p->p.toString().toLowerCase(Locale.ROOT).endsWith(".xml")&&Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).toList()){
                    String relative=base.relativize(file).toString().replace('\\','/');safe(base,relative,false);
                    if(nativeProject&&relative.matches("res/layout(?:-[^/]+)?/[a-z][a-z0-9_]*\\.xml")){
                        String name=file.getFileName().toString();layouts.add(name.substring(0,name.length()-4));
                    }
                    boolean valuesXml=nativeProject&&relative.matches("res/values(?:-[^/]+)?/[^/]+\\.xml");
                    parser.setContentHandler(new org.xml.sax.helpers.DefaultHandler(){
                        private final Deque<StringBuilder> text=new ArrayDeque<>();
                        private void check(String value)throws org.xml.sax.SAXException{
                            try{checkFrameworkResource(value.strip(),availableResources);}
                            catch(FrameworkResourceException e){throw new org.xml.sax.SAXException(e);}
                        }
                        public void startElement(String uri,String local,String qName,org.xml.sax.Attributes attributes)throws org.xml.sax.SAXException{
                            try{if(nativeProject)checkNativeXmlClass(relative,qName,sdkClasses,localClasses);}
                            catch(NativeXmlClassException e){throw new org.xml.sax.SAXException(e);}
                            if(nativeProject)resources.element(relative,local,attributes,text.size(),valuesXml);
                            if(valuesXml&&text.size()==1&&"item".equals(local)&&"layout".equals(attributes.getValue("type"))){
                                String name=attributes.getValue("name");
                                if(name!=null&&!name.isBlank())layouts.add(name);
                            }
                            for(int i=0;i<attributes.getLength();i++){
                                String value=attributes.getValue(i);
                                check(value);
                                if(nativeProject&&!"http://schemas.android.com/tools".equals(attributes.getURI(i)))resources.reference(relative,value.strip());
                            }
                            text.push(new StringBuilder());
                        }
                        public void characters(char[] chars,int from,int length){if(!text.isEmpty())text.peek().append(chars,from,length);}
                        public void endElement(String uri,String local,String qName)throws org.xml.sax.SAXException{
                            String value=text.pop().toString().strip();
                            check(value);
                            if(valuesXml)resources.reference(relative,value);
                        }
                    });
                    try(var input=Files.newInputStream(file)){parser.parse(new org.xml.sax.InputSource(input));}
                    catch(org.xml.sax.SAXException e){
                        if(e.getCause() instanceof FrameworkResourceException resource)throw new FrameworkResourceException(resource.reference,resource.alternatives,relative);
                        if(e.getCause() instanceof NativeXmlClassException missing)throw missing;
                        throw new IOException("XML-Fehler in Projektdatei "+relative+": "+e.getMessage());
                    }
                }
            }
        }catch(javax.xml.parsers.ParserConfigurationException|org.xml.sax.SAXException e){throw new IOException("Sichere XML-Prüfung nicht verfügbar",e);}
        if(nativeProject)resources.check();
        return layouts;
    }
    private static void validateJavaSyntax(Path base,String nativePackage,Set<String> layouts)throws IOException{
        var compiler=javax.tools.ToolProvider.getSystemJavaCompiler();if(compiler==null)throw new IOException("JDK-Syntaxprüfung nicht verfügbar; Backend mit dem eingerichteten JDK starten");
        var sources=new ArrayList<com.sun.source.tree.CompilationUnitTree>();
        try(var manager=compiler.getStandardFileManager(null,Locale.ROOT,StandardCharsets.UTF_8);var walk=Files.walk(base)){
            for(Path file:walk.filter(p->p.toString().endsWith(".java")&&Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).toList()){
                String relative=base.relativize(file).toString().replace('\\','/');safe(base,relative,false);var diagnostics=new javax.tools.DiagnosticCollector<javax.tools.JavaFileObject>();
                var task=(com.sun.source.util.JavacTask)compiler.getTask(null,manager,diagnostics,List.of("-proc:none","-Xlint:none"),null,manager.getJavaFileObjects(file));
                // Parse only. Never call annotation processing, compilation, plugins or generated code on the host.
                task.parse().forEach(sources::add);var errors=diagnostics.getDiagnostics().stream().filter(d->d.getKind()==javax.tools.Diagnostic.Kind.ERROR).limit(8).map(d->relative+":"+d.getLineNumber()+":"+d.getColumnNumber()+": "+d.getMessage(Locale.ROOT)).toList();
                if(!errors.isEmpty())throw new IOException("Java-Syntaxfehler vor Build-Freigabe:\n"+String.join("\n",errors)+"\nBetroffene Datei lesen und gezielt korrigieren. Noch keine APK gebaut.");
            }
        }
        AndroidUiChecks.rejectBlockingCallbacks(sources);
        if(!nativePackage.isBlank()){
            for(var unit:sources)AndroidUiChecks.checkViewHierarchy(unit);
            AndroidUiChecks.requireLayouts(sources,nativePackage,layouts);
            AndroidNativeResources.checkImports(sources);
        }
    }
}
