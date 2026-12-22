package de.adis.ai;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.*;

public final class Main {
    static final String VERSION="0.1.25";
    public static void main(String[] args)throws Exception {
        Path data=Path.of(System.getenv().getOrDefault("ADIS_DATA",".data")).toAbsolutePath();Files.createDirectories(data);
        Path configFile=Path.of(System.getenv().getOrDefault("ADIS_CONFIG","config/server.json"));
        Map<String,Object> config=Files.exists(configFile)?Json.map(Json.read(Files.readString(configFile).replaceFirst("^\\uFEFF",""))):Json.obj();
        Path tokenFile=data.resolve("access.token");String token;
        if(Files.exists(tokenFile))token=Files.readString(tokenFile).strip();else{
            byte[] random=new byte[32];new SecureRandom().nextBytes(random);token=Base64.getUrlEncoder().withoutPadding().encodeToString(random);Files.writeString(tokenFile,token,StandardOpenOption.CREATE_NEW);
            try{Files.setPosixFilePermissions(tokenFile,PosixFilePermissions.fromString("rw-------"));}catch(UnsupportedOperationException ignored){}
        }
        Server server=new Server(config,data,token);Runtime.getRuntime().addShutdownHook(new Thread(server::close));server.start();
        System.out.println("ADIS KI "+VERSION+" bereit auf "+Json.str(config,"bind","127.0.0.1")+":"+server.port());
        System.out.println("Token-Datei: "+tokenFile+" (nicht öffentlich teilen)");
    }
}
