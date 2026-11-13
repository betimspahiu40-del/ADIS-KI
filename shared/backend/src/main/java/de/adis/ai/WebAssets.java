package de.adis.ai;
import com.sun.net.httpserver.HttpExchange;
import java.io.*;
import java.nio.file.*;
import java.util.*;
/** Only the generated public client is exposed; API authentication is unchanged. */
final class WebAssets {
    private final Path root;
    WebAssets(Path root){this.root=root.toAbsolutePath().normalize();}
    boolean serve(HttpExchange x)throws IOException{
        String route=x.getRequestURI().getPath();if(route.startsWith("/api/"))return false;
        if(!Set.of("GET","HEAD").contains(x.getRequestMethod()))return false;
        String relative=route.equals("/")?"index.html":route.substring(1);
        Path file=root.resolve(relative).normalize();if(!file.startsWith(root))throw new SecurityException("Ungültiger Webpfad");
        for(Path current=file;current!=null&&current.startsWith(root);current=current.getParent())if(Files.isSymbolicLink(current))throw new SecurityException("Ungültiger Webpfad");
        if(!Files.isRegularFile(file))return false;
        String ext=relative.substring(relative.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        String type=switch(ext){case "html"->"text/html; charset=utf-8";case "js","mjs"->"text/javascript; charset=utf-8";case "css"->"text/css";case "json"->"application/json";case "wasm"->"application/wasm";case "png"->"image/png";case "ico"->"image/x-icon";case "svg"->"image/svg+xml";case "ttf"->"font/ttf";case "otf"->"font/otf";case "woff2"->"font/woff2";default->"application/octet-stream";};
        x.getResponseHeaders().set("Content-Type",type);x.getResponseHeaders().set("Referrer-Policy","no-referrer");
        x.getResponseHeaders().set("Content-Security-Policy","default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; connect-src 'self'; img-src 'self' data: blob:; font-src 'self' data:; worker-src 'self' blob:; frame-ancestors 'none'; base-uri 'self'");
        long size=Files.size(file);x.sendResponseHeaders(200,x.getRequestMethod().equals("HEAD")?-1:size);if(!x.getRequestMethod().equals("HEAD"))try(var input=Files.newInputStream(file)){input.transferTo(x.getResponseBody());}return true;
    }
}
