package de.adis.ai;

import java.nio.file.Path;
import java.util.*;

final class PhoneConnectTests {
    static void run(Path root)throws Exception{
        try(var store=new Store(root.resolve("phone-connect"))){
            var connect=new PhoneConnect(store);
            var invitation=connect.issue("desktop-owner");
            String shortCode=Json.str(invitation,"code",""),qr=Json.str(invitation,"qr","");
            CoreTests.check(shortCode.matches("[0-9]{3}")&&qr.matches("adis-phone:[A-Za-z0-9_-]{32}"),"Phone Connect creates distinct short and high-entropy credentials");
            String id=Json.str(connect.claim("phone-owner",shortCode),"id","");
            CoreTests.rejects(()->connect.claim("other-owner",qr),"pairing invitation is consumed exactly once");
            store.change(data->{Json.list(data.get("chats")).add(Json.obj("id","desktop-chat","title","Desktop","project","Project",
                    "desktopOwner","desktop-owner","messages",List.of(Json.obj("role","user","content","Current task"))));
                Json.list(data.get("chats")).add(Json.obj("id","private-chat","title","Private","messages",List.of()));return null;});
            CoreTests.rejects(()->connect.chats("other-owner",id),"Phone Connect binds the viewer to its authenticated device");
            boolean excluded=false;
            try{connect.chat("phone-owner",id,"private-chat");}catch(NoSuchElementException expected){excluded=true;}
            CoreTests.check(excluded,"Phone Connect cannot read unrelated chats");
            connect.begin("desktop-chat");
            connect.event("desktop-chat",Json.obj("delta","Working", "screenshot","private",
                    "workStep",Json.obj("id","step","label","Script","phase","finished","script","Write-Output 'OK'")));
            String live=Json.write(connect.chat("phone-owner",id,"desktop-chat"));
            CoreTests.check(live.contains("Working")&&live.contains("Write-Output")&&!live.contains("screenshot"),"viewer mirrors text and verified steps with no screen frames");
            connect.end("desktop-chat");
            CoreTests.check(connect.chat("phone-owner",id,"desktop-chat").get("live")==null,"ending a Desktop run clears its live projection");
            connect.unlink("desktop-owner",id);
            CoreTests.rejects(()->connect.chats("phone-owner",id),"desktop revocation immediately disables the viewer link");
            var next=connect.issue("desktop-owner");
            String correct=Json.str(next,"code","");
            String wrong=correct.equals("000")?"001":"000";
            for(int attempt=0;attempt<5;attempt++)CoreTests.rejects(()->connect.claim("phone-owner",wrong),"wrong short code rejected");
            CoreTests.rejects(()->connect.claim("phone-owner",correct),"attempt limit disables the short code");
            CoreTests.check(connect.claim("phone-owner",Json.str(next,"qr","")).containsKey("id"),"QR retains its independent high-entropy entry point");
        }
    }
}
