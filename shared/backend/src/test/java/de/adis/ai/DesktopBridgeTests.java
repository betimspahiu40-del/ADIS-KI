package de.adis.ai;
import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.AtomicBoolean;
public final class DesktopBridgeTests {
    static int checks;static void check(boolean value){if(!value)throw new AssertionError();checks++;}
    public static void main(String[] args)throws Exception {
        var b=new DesktopBridge();String id=UUID.randomUUID().toString();b.open(id,"owner");
        try{b.poll(id,"other");throw new AssertionError("foreign owner");}catch(SecurityException expected){checks++;}
        check(b.poll(id,"owner").get("command")==null);
        var pool=Executors.newSingleThreadExecutor();
        try{var future=pool.submit(()->b.execute(id,"owner",Json.obj("action","file.read","arguments",Json.obj("path","README.md")),new AtomicBoolean()));
            Map<String,Object> command=null;for(int i=0;i<50&&command==null;i++){Object value=b.poll(id,"owner").get("command");if(value instanceof Map<?,?>)command=Json.map(value);else Thread.sleep(10);}
            check(command!=null);b.complete(id,"owner",command.get("id").toString(),Json.obj("ok",true,"output","read verified"));check(Json.bool(future.get(2,TimeUnit.SECONDS),"ok",false));
            try{b.complete(id,"owner",command.get("id").toString(),Json.obj("ok",true));throw new AssertionError("replay");}catch(SecurityException expected){checks++;}
            try{b.execute(id,"owner",Json.obj("action","system.all","arguments",Json.obj()),new AtomicBoolean());throw new AssertionError("unknown tool");}catch(IllegalArgumentException expected){checks++;}
            b.close(id,"owner");try{b.poll(id,"owner");throw new AssertionError("closed");}catch(SecurityException expected){checks++;}
        }finally{pool.shutdownNow();}
        var quota=new DesktopBridge();for(int i=0;i<6;i++)quota.open(UUID.randomUUID().toString(),"owner");
        try{quota.open(UUID.randomUUID().toString(),"owner");throw new AssertionError("six live sessions cap");}catch(IllegalArgumentException expected){checks++;}
        // Advance only these local fixture timestamps; no thirty-second sleeps or
        // production clock bypass is required to reproduce crashed-client leaks.
        var field=DesktopBridge.class.getDeclaredField("sessions");field.setAccessible(true);var sessions=(Map<?,?>)field.get(quota);
        for(Object value:sessions.values()){var seen=value.getClass().getDeclaredField("seen");seen.setAccessible(true);seen.setLong(value,System.currentTimeMillis()-31_000);}
        String fresh=UUID.randomUUID().toString();check(fresh.equals(quota.open(fresh,"owner").get("sessionId")));
        check(sessions.size()==1);
        System.out.println("Desktop bridge checks: "+checks);
    }
}
