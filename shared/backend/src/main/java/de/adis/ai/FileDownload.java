package de.adis.ai;

import com.sun.net.httpserver.HttpExchange;
import java.io.*;
import java.nio.file.*;
import java.util.Locale;

/** Authenticated callers provide a FileService-confined path. Supports one bounded byte range. */
final class FileDownload {
    record Range(long first,long last) {long length(){return last-first+1;}}
    static String mime(String name){return switch(name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT)){
        case "png"->"image/png";case "jpg","jpeg"->"image/jpeg";case "webp"->"image/webp";
        case "mp4"->"video/mp4";case "webm"->"video/webm";case "wav"->"audio/wav";
        case "mp3"->"audio/mpeg";default->"application/octet-stream";};}
    static Range range(String header,long size){
        if(header==null)return null;
        if(size<=0||header.length()>100||!header.matches("bytes=(?:[0-9]+-[0-9]*|-[0-9]+)"))throw new IllegalArgumentException("Ungültiger Byte-Bereich");
        String[] parts=header.substring(6).split("-",-1);
        try{
            long first,last;
            if(parts[0].isEmpty()){long tail=Long.parseLong(parts[1]);if(tail<=0)throw new IllegalArgumentException();first=Math.max(0,size-tail);last=size-1;}
            else{first=Long.parseLong(parts[0]);last=parts[1].isEmpty()?size-1:Math.min(size-1,Long.parseLong(parts[1]));}
            if(first>=size||last<first)throw new IllegalArgumentException();return new Range(first,last);
        }catch(NumberFormatException error){throw new IllegalArgumentException("Ungültiger Byte-Bereich");}
    }
    static void send(HttpExchange exchange,Path path,String name)throws IOException{
        long size=Files.size(path);if(size>FileService.LIMIT)throw new IllegalArgumentException("Datei größer als 920 MiB");
        var headers=exchange.getResponseHeaders();headers.set("Content-Type",mime(name));headers.set("Accept-Ranges","bytes");
        headers.set("Content-Disposition","attachment; filename=\""+name+"\"");
        Range range;
        try{range=range(exchange.getRequestHeaders().getFirst("Range"),size);}
        catch(IllegalArgumentException error){headers.set("Content-Range","bytes */"+size);exchange.sendResponseHeaders(416,-1);return;}
        long first=range==null?0:range.first(),length=range==null?size:range.length();
        if(range!=null)headers.set("Content-Range","bytes "+range.first()+"-"+range.last()+"/"+size);
        exchange.sendResponseHeaders(range==null?200:206,length==0?-1:length);
        if(length==0)return;
        try(var input=Files.newInputStream(path)){input.skipNBytes(first);byte[] buffer=new byte[64*1024];long remaining=length;
            while(remaining>0){int read=input.read(buffer,0,(int)Math.min(buffer.length,remaining));if(read<0)throw new EOFException("Datei wurde während des Downloads verändert");exchange.getResponseBody().write(buffer,0,read);remaining-=read;}}
    }
}
