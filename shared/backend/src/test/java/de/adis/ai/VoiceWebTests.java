package de.adis.ai;
import java.nio.file.*;
public final class VoiceWebTests {
    static void run(Path root)throws Exception {
        CoreTests.check(PhoneIntent.parse("Öffne YouTube mit Shizuku").get("via").equals("shizuku")&&PhoneIntent.parse("Öffne YouTube mit Shizuku").get("target").equals("YouTube"),"single app-opening intent resolves the real requested route without echo scripts");
        CoreTests.check(PhoneIntent.parse("Öffne WhatsApp und sende eine Nachricht")==null&&PhoneIntent.parse("Erkläre: öffne YouTube")==null,"compound and quoted instructions cannot trigger direct app openings");
        CoreTests.rejects(()->WebService.publicUri("http://127.0.0.1/secret"),"web reader rejects localhost");
        CoreTests.rejects(()->WebService.publicUri("http://100.90.95.17/secret"),"web reader rejects tailnet addresses");
        CoreTests.rejects(()->WebService.publicUri("https://user:password@example.com/"),"web reader rejects URL credentials");
        CoreTests.rejects(()->WebService.publicUri("http://[fc00::1]/"),"web reader rejects IPv6 private networks");
        String[] page=WebService.text("<html><head><title>Actual source</title><script>steal secrets</script></head><body><h1>Hello &amp; welcome</h1><p>Real content.</p></body></html>");
        CoreTests.check(page[0].equals("Actual source")&&page[1].contains("Real content.")&&!page[1].contains("steal secrets"),"web reader extracts actual text and excludes scripts");
        CoreTests.rejects(()->ScriptPreflight.check(root,"modifier = Modifier.padding(32.dp)","python"),"Kotlin decimal error rejected before sandbox approval");
        ScriptPreflight.check(root,"from pathlib import Path\nPath('Main.kt').write_text('''package sample\n@Composable fun Screen() { Modifier.padding(32.dp) }''')","python");
        CoreTests.check(true,"valid Python with quoted Kotlin source remains allowed");
        DeviceBridge.validate(Json.obj("action","launch","target","YouTube","via","shizuku"));CoreTests.check(true,"phone launch accepts real app labels and typed Shizuku route");
        CoreTests.rejects(()->DeviceBridge.validate(Json.obj("action","launch","target","YouTube\nsecret")),"phone launch rejects control characters");
        CoreTests.rejects(()->DeviceBridge.validate(Json.obj("action","launch","target","YouTube","via","unbounded")),"phone launch route is validated");
        try(var voice=new VoiceService(root)){CoreTests.check(!voice.ready(),"voice setup has explicit readiness instead of a Google fallback");CoreTests.rejects(()->voice.synthesize("hello"),"missing neural voice reports an error");}
    }
}
