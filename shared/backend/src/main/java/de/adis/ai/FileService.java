package de.adis.ai;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Files are accessible only by one-segment safe names, never by arbitrary paths. */
public final class FileService {
    public static final int LIMIT=920*1024*1024;
    public static final long WORKSPACE_LIMIT=4L*1024*1024*1024;
    private static final Set<String> TEXT_FORMATS=Set.of("txt","md","markdown","csv","tsv","xml","html","htm","kt","kts","java","c","h","cpp","hpp","cs","py","js","mjs","cjs","jsx","ts","tsx","css","scss","sass","ps1","psm1","psd1","bat","cmd","sh","bash","xmlx","properties","gradle","toml","yaml","yml","ini","cfg","conf","config","rs","go","swift","dart","lua","luau","sql","svg","vue","svelte","proto","cmake","csproj","fsproj","vbproj","sln","props","targets","resx","axaml","xaml","rc","lock","log");
    private static final Set<String> TEXT_NAMES=Set.of("dockerfile","makefile","gnumakefile","gradlew","readme","license","licence","notice");
    private final Path root;
    public FileService(Path root)throws IOException{this.root=root.toAbsolutePath().normalize();Files.createDirectories(this.root);}
    public Path path(String name) {
        if(name==null || !name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,119}") || name.contains(".."))throw new IllegalArgumentException("Dateiname: nur Buchstaben, Zahlen, Punkt, _ und -");
        if(name.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?")||name.endsWith("."))throw new IllegalArgumentException("Reservierter Windows-Dateiname");
        Path p=root.resolve(name).normalize();if(!p.getParent().equals(root)||Files.isSymbolicLink(p))throw new IllegalArgumentException("Ungültiger Dateipfad");return p;
    }
    public synchronized Map<String,Object> write(String name,byte[] bytes)throws IOException {
        return writeStream(name,new ByteArrayInputStream(bytes));
    }
    public synchronized Map<String,Object> writeStream(String name,InputStream input)throws IOException {
        Path p=path(name);if(Files.exists(p,LinkOption.NOFOLLOW_LINKS))throw new IllegalArgumentException("Datei existiert bereits. Einen neuen Namen verwenden.");
        long existing=0;try(var paths=Files.list(root)){for(Path f:paths.toList())if(Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS))existing+=Files.size(f);}
        Path staging=root.resolveSibling("uploads");Files.createDirectories(staging);if(Files.isSymbolicLink(staging))throw new IOException("Ungültiger Upload-Ordner");
        Path temporary=Files.createTempFile(staging,"transfer-",".part");long total=0,available=Files.getFileStore(staging).getUsableSpace()-64L*1024*1024;
        try{
            try(var out=Files.newOutputStream(temporary)){byte[] buffer=new byte[65536];int n;while((n=input.read(buffer))!=-1){
                total+=n;if(total>LIMIT)throw new IllegalArgumentException("Maximal 920 MiB je Datei");if(existing+total>WORKSPACE_LIMIT)throw new IllegalArgumentException("Workspace-Limit 4 GiB erreicht");if(total>available)throw new IOException("Zu wenig freier Laptop-Speicher");out.write(buffer,0,n);
            }}
            Files.move(temporary,p);return metadata(p);
        }finally{Files.deleteIfExists(temporary);}
    }
    private Map<String,Object> metadata(Path p)throws IOException{String name=p.getFileName().toString();return Json.obj("name",name,"size",Files.size(p),"modified",Files.getLastModifiedTime(p).toInstant().toString(),"category",isImage(name)?"images":"files");}
    public static boolean isImage(String name){return name.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|webp|gif|bmp|heic|heif|avif)$");}
    public Map<String,Object> storage()throws IOException{
        var items=list();long documents=0,images=0;int documentCount=0,imageCount=0;
        for(Object item:items){var meta=Json.map(item);long size=((Number)meta.get("size")).longValue();if("images".equals(meta.get("category"))){images+=size;imageCount++;}else{documents+=size;documentCount++;}}
        return Json.obj("usedBytes",documents+images,"limitBytes",WORKSPACE_LIMIT,"fileLimitBytes",LIMIT,"categories",List.of(Json.obj("id","files","title","Dateien","bytes",documents,"count",documentCount),Json.obj("id","images","title","Bilder","bytes",images,"count",imageCount)),"items",items,"location","Privater Workspace auf deinem Laptop");
    }
    public Map<String,Object> metadata(String name)throws IOException{return metadata(path(name));}
    public synchronized Map<String,Object> edit(String name,String content)throws IOException {
        if(!Files.isRegularFile(path(name),LinkOption.NOFOLLOW_LINKS))throw new NoSuchFileException(name);
        int dot=name.lastIndexOf('.');String extension=dot<0?"":name.substring(dot),stem=dot<0?name:name.substring(0,dot);
        stem=stem.replaceFirst("_v[0-9]+$","");
        for(int version=2;version<10000;version++){
            String suffix="_v"+version+extension;
            if(suffix.length()>=120)throw new IllegalArgumentException("Dateiendung zu lang für eine neue Version");
            String next=stem.substring(0,Math.min(stem.length(),120-suffix.length()))+suffix;
            if(!Files.exists(path(next),LinkOption.NOFOLLOW_LINKS)){var result=create(next,content);result.put("source",name);return result;}
        }
        throw new IOException("Zu viele Dateiversionen");
    }
    public List<Object> list()throws IOException{var out=new ArrayList<Object>();try(var all=Files.list(root)){for(Path p:all.sorted().toList())if(Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(p))out.add(metadata(p));}return out;}
    /** Build inputs remain available for diagnostics and storage management. The normal
     * file picker only hides archives associated with a recorded Android build. */
    public List<Object> workspaceFiles(Store store)throws IOException {
        var items=list();
        if(store==null||items.stream().noneMatch(f->Json.str(Json.map(f),"name","").startsWith("android-project-")))return items;
        var inputs=new HashSet<String>(store.read(db->{
            var names=new ArrayList<String>();
            for(Object chat:Json.list(db.get("chats")))for(Object item:Json.list(Json.map(chat).get("messages"))){
                var message=Json.map(item);
                if(!"assistant".equals(message.get("role")))continue;
                for(Object value:Json.list(message.get("approvals"))){
                    var approval=Json.map(value);
                    String project=Json.str(approval,"projectId","");
                    if(!project.matches("[a-f0-9]{8}-[a-f0-9-]{27}"))continue;
                    String prefix="android-project-"+project.substring(0,8)+"-";
                    String source=Json.str(approval,"sourceArchive","");
                    for(Object input:Json.list(approval.get("inputFiles"))){
                        if(input instanceof String name&&(source.isEmpty()||source.equals(name))
                                && name.matches(prefix+"(?:[a-f0-9]{8}|[a-f0-9]{24})\\.zip"))names.add(name);
                    }
                }
            }
            return names;
        }));
        items.removeIf(f->inputs.contains(Json.str(Json.map(f),"name","")));
        return items;
    }
    public byte[] read(String name)throws IOException{Path p=path(name);if(Files.size(p)>16*1024*1024)throw new IOException("Große Dateien über den Streaming-Download lesen");return Files.readAllBytes(p);}
    public void delete(String name)throws IOException{Files.delete(path(name));}
    public Map<String,Object> create(String name,String content)throws IOException {
        return write(name,encode(name,content));
    }
    public synchronized Map<String,Object> createBatch(List<Object> entries)throws IOException {
        if(entries.isEmpty()||entries.size()>8)throw new IllegalArgumentException("Dateigruppe: 1 bis 8 Dateien");
        var payloads=new LinkedHashMap<String,byte[]>();long total=0;
        for(Object value:entries){var item=Json.map(value);String name=Json.str(item,"name","");if(payloads.containsKey(name)||Files.exists(path(name),LinkOption.NOFOLLOW_LINKS))throw new IllegalArgumentException("Dateigruppe enthält vorhandenen oder doppelten Namen: "+name);byte[] bytes=encode(name,Json.str(item,"content",""));payloads.put(name,bytes);total+=bytes.length;}
        long used=0;for(Object item:list())used+=((Number)Json.map(item).get("size")).longValue();if(used+total>WORKSPACE_LIMIT)throw new IOException("Workspace-Limit 4 GiB erreicht");
        var created=new ArrayList<Object>();try{for(var entry:payloads.entrySet())created.add(write(entry.getKey(),entry.getValue()));return Json.obj("files",created,"count",created.size());}catch(IOException|RuntimeException e){for(Object value:created)try{Files.delete(path(Json.str(Json.map(value),"name","")));}catch(IOException cleanup){e.addSuppressed(cleanup);}throw e;}
    }
    private byte[] encode(String name,String content)throws IOException {
        path(name);
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        byte[] bytes=switch(ext){
            case "json" -> Json.write(Json.read(content)).getBytes(StandardCharsets.UTF_8);
            case "docx" -> office("word",content);case "xlsx" -> office("sheet",content);case "pptx" -> office("slides",content);
            case "pdf" -> pdf(content);
            default -> {
                if(TEXT_FORMATS.contains(ext)||TEXT_NAMES.contains(name.toLowerCase(Locale.ROOT)))yield content.getBytes(StandardCharsets.UTF_8);
                throw new IllegalArgumentException("files_create unterstützt dieses Dateiformat nicht: "+name+". Build-Textdateien wie gradle.properties, build.gradle.kts, TOML und YAML sind erlaubt. Binäre APK/EXE/JAR/Bilder müssen mit passenden Build-Werkzeugen erzeugt und danach angehängt werden. Projektordner über sandbox_prepare anlegen, nicht als Workspace-Dateiname übergeben.");
            }
        };return bytes;
    }
    public Map<String,Object> zip(String name,List<Object> names)throws IOException {
        if(!name.endsWith(".zip")||names.isEmpty()||names.size()>100)throw new IllegalArgumentException("ZIP benötigt 1 bis 100 Dateien");
        Path staging=root.resolveSibling("uploads");Files.createDirectories(staging);Path archive=Files.createTempFile(staging,"zip-",".part");long total=0;
        try{
            try(var z=new ZipOutputStream(Files.newOutputStream(archive))){for(Object n:names){Path source=path(n.toString());total+=Files.size(source);if(total>LIMIT)throw new IOException("ZIP-Inhalt maximal 920 MiB");
                z.putNextEntry(new ZipEntry(source.getFileName().toString()));try(var input=Files.newInputStream(source)){input.transferTo(z);}z.closeEntry();}}
            try(var input=Files.newInputStream(archive)){return writeStream(name,input);}
        }finally{Files.deleteIfExists(archive);}
    }
    private static String xml(String text){return text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
    private static byte[] office(String type,String text)throws IOException {
        if(text.length()>100000)throw new IllegalArgumentException("Dokument maximal 100.000 Zeichen");
        var entries=new LinkedHashMap<String,String>();String ns="http://schemas.openxmlformats.org/";
        String main=type.equals("word")?"word/document.xml":type.equals("sheet")?"xl/workbook.xml":"ppt/presentation.xml";
        String mime=type.equals("word")?"wordprocessingml.document":type.equals("sheet")?"spreadsheetml.sheet":"presentationml.presentation";
        entries.put("_rels/.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\""+ns+"officeDocument/2006/relationships/officeDocument\" Target=\""+main+"\"/></Relationships>");
        String extra="";
        if(type.equals("word")) {
            var paras=new StringBuilder();for(String line:text.split("\\R",-1))paras.append("<w:p><w:r><w:t xml:space=\"preserve\">").append(xml(line)).append("</w:t></w:r></w:p>");
            entries.put(main,"<w:document xmlns:w=\""+ns+"wordprocessingml/2006/main\"><w:body>"+paras+"<w:sectPr/></w:body></w:document>");
        } else if(type.equals("sheet")) {
            entries.put(main,"<workbook xmlns=\""+ns+"spreadsheetml/2006/main\" xmlns:r=\""+ns+"officeDocument/2006/relationships\"><sheets><sheet name=\"Daten\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            entries.put("xl/_rels/workbook.xml.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\""+ns+"officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
            var rows=new StringBuilder();int row=0;for(String line:text.split("\\R",-1)){row++;rows.append("<row r=\"").append(row).append("\"><c r=\"A").append(row).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(line)).append("</t></is></c></row>");}
            entries.put("xl/worksheets/sheet1.xml","<worksheet xmlns=\""+ns+"spreadsheetml/2006/main\"><sheetData>"+rows+"</sheetData></worksheet>");
            extra="<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>";
        } else {
            // A standards-based single-slide presentation; intentionally no claimed theme/layout editor.
            entries.put(main,"<p:presentation xmlns:p=\""+ns+"presentationml/2006/main\" xmlns:r=\""+ns+"officeDocument/2006/relationships\"><p:sldIdLst><p:sldId id=\"256\" r:id=\"rId1\"/></p:sldIdLst><p:sldSz cx=\"9144000\" cy=\"6858000\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>");
            entries.put("ppt/_rels/presentation.xml.rels","<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\""+ns+"officeDocument/2006/relationships/slide\" Target=\"slides/slide1.xml\"/></Relationships>");
            entries.put("ppt/slides/slide1.xml","<p:sld xmlns:p=\""+ns+"presentationml/2006/main\" xmlns:a=\""+ns+"drawingml/2006/main\"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/><p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Text\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"457200\" y=\"457200\"/><a:ext cx=\"8229600\" cy=\"5943600\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr><p:txBody><a:bodyPr wrap=\"square\"/><a:lstStyle/><a:p><a:r><a:t>"+xml(text)+"</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>");
            extra="<Override PartName=\"/ppt/slides/slide1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>";
        }
        entries.put("[Content_Types].xml","<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/"+main+"\" ContentType=\"application/vnd.openxmlformats-officedocument."+mime+".main+xml\"/>"+extra+"</Types>");
        var out=new ByteArrayOutputStream();try(var z=new ZipOutputStream(out)){for(var e:entries.entrySet()){z.putNextEntry(new ZipEntry(e.getKey()));z.write(("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"+e.getValue()).getBytes(StandardCharsets.UTF_8));z.closeEntry();}}return out.toByteArray();
    }
    private static byte[] pdf(String text)throws IOException {
        // Deliberately limited to a one-page Latin-1 text export, 48 lines. UTF-8 text export is lossless.
        if(text.lines().count()>48 || text.chars().anyMatch(c->c>255))throw new IllegalArgumentException("PDF: maximal 48 Zeilen und Latin-1. Für längere/Unicode-Texte DOCX verwenden.");
        var commands=new StringBuilder("BT /F1 11 Tf 40 800 Td 15 TL ");for(String line:text.split("\\R",-1))commands.append('(').append(line.replace("\\","\\\\").replace("(","\\(").replace(")","\\)")).append(") Tj T* ");commands.append("ET");
        var objects=List.of("<< /Type /Catalog /Pages 2 0 R >>","<< /Type /Pages /Kids [3 0 R] /Count 1 >>","<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>","<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>","<< /Length "+commands.toString().getBytes(StandardCharsets.ISO_8859_1).length+" >>\nstream\n"+commands+"\nendstream");
        var out=new ByteArrayOutputStream();out.write("%PDF-1.4\n".getBytes(StandardCharsets.US_ASCII));var offsets=new ArrayList<Integer>();
        for(int i=0;i<objects.size();i++){offsets.add(out.size());out.write(((i+1)+" 0 obj\n"+objects.get(i)+"\nendobj\n").getBytes(StandardCharsets.ISO_8859_1));}
        int xref=out.size();StringBuilder tail=new StringBuilder("xref\n0 6\n0000000000 65535 f \n");for(int n:offsets)tail.append(String.format(Locale.ROOT,"%010d 00000 n \n",n));
        tail.append("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");out.write(tail.toString().getBytes(StandardCharsets.US_ASCII));return out.toByteArray();
    }
}
