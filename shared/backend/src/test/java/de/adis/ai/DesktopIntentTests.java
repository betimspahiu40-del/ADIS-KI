package de.adis.ai;

import java.util.List;

final class DesktopIntentTests {
    static void run() {
        String pointer = "bewege mal mein maus zeiger mal nach ganz nach unten";
        check(DesktopIntent.parse(pointer,List.of()).arguments().get("direction").equals("unten"));
        var follow = List.<Object>of(Json.obj("role","user","content",pointer),
                Json.obj("role","assistant","content","test"),Json.obj("role","user","content","versuche mal nochmal"));
        check(DesktopIntent.parse("versuche mal nochmal",follow).action().equals("computer.movePointer"));
        check(DesktopIntent.parse("starte die Bildschirmfreigabe",List.of()).action().equals("computer.share"));
        check(DesktopIntent.parse("öffne den Projektordner",List.of()).action().equals("workspace.open"));
        String script="Führe das Skript aus:\n```powershell\nWrite-Output 'ADIS-OK'\n```";
        check(DesktopIntent.parse(script,List.of()).arguments().get("script").equals("Write-Output 'ADIS-OK'"));
        check(DesktopIntent.parse("versuche mal nochmal",List.of(Json.obj("role","user","content",script),
                Json.obj("role","user","content","versuche mal nochmal")))==null);
        check(DesktopIntent.parse("Erkläre mir: "+script,List.of())==null);
        check(DesktopIntent.requiresShell("Führe das PowerShell-Skript aus."));
        String start = "dann bewege mal mein maus zeiger mal bei den windows icon wo bei der taskleiste ist dann mach dann links klick";
        check(DesktopIntent.parse(start,List.of()).action().equals("computer.clickStart"));
        check(DesktopIntent.parse("Erkläre: " +start,List.of())==null);
        var verification=DesktopUiVerification.forRequest(start);
        check(verification!=null&&!verification.verified());
        var yes=Json.obj("goalReached",true,"finding","Startmenü sichtbar");
        check(!Json.bool(verification.confirm(yes),"ok",false));
        check(!verification.maySend("mouse.click",Json.obj("x",10,"y",10)));
        verification.observe("screenshot.capture",Json.obj("ok",true),true);
        check(verification.maySend("mouse.click",Json.obj("x",10,"y",10)));
        verification.observe("mouse.click",Json.obj("ok",true),true);
        check(!Json.bool(verification.confirm(yes),"ok",false)); // Same batch has not seen the frame.
        verification.presentFrame();
        check(!Json.bool(verification.confirm(Json.obj("goalReached",false,"finding","Startmenü fehlt")),"verified",false));
        check(!verification.maySend("mouse.click",Json.obj("x",10,"y",10)));
        check(verification.maySend("mouse.click",Json.obj("x",14,"y",10)));
        verification.observe("mouse.click",Json.obj("ok",true),true);
        verification.presentFrame();
        check(Json.bool(verification.confirm(yes),"verified",false));
        var paint=DesktopUiVerification.forRequest("so jetz ein auftrag für dich öffne mal paint und zeichne da mal etwas cooles benutze computer use plugin");
        CoreTests.check(paint!=null&&paint.paint()&&!paint.maySend("computer.clickStart",Json.obj()),"Paint drawing uses the Paint window and rejects the Start button");
        paint.observe("screenshot.capture",Json.obj("ok",true),true);
        CoreTests.check(paint.maySend("mouse.drag",Json.obj("x",120,"y",200,"x2",180,"y2",215)),"Paint drawing accepts a stroke after a real frame");
        paint.observe("mouse.drag",Json.obj("ok",true),true);
        paint.presentFrame();
        CoreTests.check(!Json.bool(paint.confirm(yes),"verified",false),"A single line cannot satisfy a drawing request for a motif");
        CoreTests.check(!paint.maySend("mouse.click",Json.obj("x",14,"y",10)),"A drawing cannot invoke a generic mouse click");
        var a=Json.obj("x",120,"y",200);
        var b=Json.obj("x",190,"y",300);
        var c=Json.obj("x",250,"y",200);
        var path=Json.obj("points",List.of(a,b,c,a));
        paint.canvas(Json.obj("x",100,"y",180,"width",200,"height",200));
        for(var invalid:List.of(Json.obj("points",List.of(a,b,Json.obj("x",300,"y",300))),
                Json.obj("points",List.of(a,b,a)),Json.obj("points",List.of(a)),Json.obj("points",List.of(a,a)),
                Json.obj("points",List.of(a,Json.obj("x",4294967440L,"y",200))),Json.obj("points",List.of(a,b),"windowApp","Other"))){
            boolean rejected=false;
            try{paint.plan(invalid);}catch(IllegalArgumentException ex){rejected=true;}
            CoreTests.check(rejected,"Invalid Paint path rejected before desktop input");
        }
        var plan=paint.plan(path);
        CoreTests.check(plan.size()==3&&plan.stream().allMatch(s->"Paint".equals(s.get("windowApp"))),"A closed contour stays scoped to Paint");
        for(var segment:plan){
            check(paint.maySend("mouse.drag",segment));
            paint.observe("mouse.drag",Json.obj("ok",true),true);
        }
        CoreTests.check(!Json.bool(paint.confirm(yes),"verified",false),"No confirmation before the post-stroke screenshot is presented");
        paint.presentFrame();
        CoreTests.check(Json.bool(paint.confirm(yes),"verified",false),"Paint completion requires verified drawing input");
        CoreTests.check(!paint.maySend("mouse.drag",Json.obj("x",190,"y",300,"x2",120,"y2",200)),"Reverse replay of the same line is blocked");
        var single=DesktopUiVerification.forRequest("Öffne Paint und zeichne einen einzelnen Strich.");
        single.observe("screenshot.capture",Json.obj("ok",true),true);
        check(single.maySend("mouse.drag",plan.get(0)));
        single.observe("mouse.drag",Json.obj("ok",true),true);
        single.presentFrame();
        CoreTests.check(Json.bool(single.confirm(yes),"verified",false),"One verified drag suffices for one requested line");
        CoreTests.check(DesktopUiVerification.forRequest("Merke dir: Wenn ich sage öffne Paint und zeichne, verwende das sichtbare Fenster.")==null,"a saved preference cannot trigger a drawing action");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Desktop intent regression");
    }
}
