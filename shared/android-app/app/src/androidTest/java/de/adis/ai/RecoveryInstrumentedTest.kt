package de.adis.ai
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Base64
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import okhttp3.mockwebserver.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class RecoveryInstrumentedTest {
    private val token="device-fixture-token-".repeat(3)
    private fun start(server:MockWebServer){server.start(InetAddress.getByName("127.0.0.1"),0)}
    @Test fun realAndroidSocketLossRecoversWithoutRepeatingPost()=runBlocking{
        val server=MockWebServer();val posts=AtomicInteger();val polls=AtomicInteger()
        server.dispatcher=object:Dispatcher(){override fun dispatch(r:RecordedRequest):MockResponse{
            if(r.method=="POST"){posts.incrementAndGet();return MockResponse().setBody("{\"delta\":\"partial\"}\n"+" ".repeat(50000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)}
            polls.incrementAndGet();return MockResponse().setBody("""{"state":"completed","message":{"status":"completed","content":"ANDROID_RECOVERED"}}""")
        }}
        start(server);val api=Api(Connection("http://127.0.0.1:"+server.port,token))
        try{
            val events=mutableListOf<JSONObject>()
            withTimeout(12000){api.stream("/chats/"+UUID.randomUUID()+"/message",JSONObject().put("requestId",UUID.randomUUID().toString())){events+=it}}
            assertEquals(1,posts.get());assertTrue(polls.get()>0);assertEquals("ANDROID_RECOVERED",events.last().getJSONObject("message").getString("content"))
        }finally{api.close(true);server.shutdown()}
    }
    @Test fun retiringOldAndroidClientDoesNotAbortItsResponse()=runBlocking{
        val server=MockWebServer();val first="{\"delta\":\"ready\"}\n"
        server.enqueue(MockResponse().setBody(first+"{\"done\":true}\n").throttleBody(first.length.toLong(),300,TimeUnit.MILLISECONDS))
        start(server);val api=Api(Connection("http://127.0.0.1:"+server.port,token))
        try{var done=false;withTimeout(7000){api.stream("/fixture",JSONObject()){if(it.has("delta"))api.retire();if(it.optBoolean("done"))done=true}};assertTrue(done);assertEquals(1,server.requestCount)}
        finally{api.close(true);server.shutdown()}
    }
    @Test fun actualPinnedLaptopBackendAndOllamaRoundTrip()=runBlocking{
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(app.packageName.endsWith(".debug.recoveryqa"))
        val setup=JSONObject(app.assets.open("connection.json").use{String(it.readBytes(),Charsets.UTF_8)})
        val url=setup.getJSONArray("urls").getString(0);val installation=setup.getString("installationId")
        val pairing=Api(Connection(url,setup.getString("code"),setup.getString("fingerprint")))
        val grant=try{pairing.json("/pair","POST",JSONObject().put("code",setup.getString("code")).put("installationId",installation).put("deviceName","ADIS recovery QA "+installation.take(8))) as JSONObject}finally{pairing.close()}
        val api=Api(Connection(url,grant.getString("token"),setup.getString("fingerprint")))
        var chat=""
        try{
            val health=api.json("/health") as JSONObject;assertEquals("0.1.14",health.getString("version"));assertTrue(health.getBoolean("responseRecovery"));assertTrue(health.getBoolean("ollama"))
            chat=(api.json("/chats","POST",JSONObject().put("title","Own Android recovery QA")) as JSONObject).getString("id")
            val request=UUID.randomUUID().toString();var finished=false
            withTimeout(120000){api.stream("/chats/"+chat+"/message",JSONObject().put("content","Antworte ausschließlich mit ANDROID_PINNED_OK. Keine Werkzeuge. /fastdai").put("model","qwen3.5:4b").put("requestId",request)){if(it.optBoolean("done"))finished=true}}
            assertTrue(finished)
            val saved=api.json("/chats/"+chat) as JSONObject;val reply=saved.getJSONArray("messages").getJSONObject(saved.getJSONArray("messages").length()-1)
            assertEquals(request,reply.getString("requestId"));assertEquals("completed",reply.getString("status"));assertTrue(reply.getString("content").contains("ANDROID_PINNED_OK"));assertEquals("fastdai",reply.getJSONObject("requestProfile").getString("speedMode"))
        }finally{if(chat.isNotBlank())api.json("/chats/"+chat,"DELETE");api.close()}
    }
    @Test fun viewModelRestoresPersistedRequestUsingOnlyReads(){
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val application=instrumentation.targetContext.applicationContext as Application
        assertTrue("Never touch the user's installed app",application.packageName.endsWith(".debug.recoveryqa"))
        val server=MockWebServer();val posts=AtomicInteger();val polls=AtomicInteger();val chat=UUID.randomUUID().toString();val request=UUID.randomUUID().toString()
        val message=JSONObject().put("id",UUID.randomUUID().toString()).put("role","assistant").put("status","completed").put("requestId",request).put("content","PERSISTED_REQUEST_RESTORED")
        val saved=JSONObject().put("id",chat).put("title","Own recovery fixture").put("messages",JSONArray().put(JSONObject().put("role","user").put("content","Own test")).put(message))
        server.dispatcher=object:Dispatcher(){override fun dispatch(r:RecordedRequest):MockResponse{
            if(r.method=="POST")posts.incrementAndGet()
            val body=when(r.path){
                "/api/v1/health"->"""{"version":"0.1.11","ollama":true}"""
                "/api/v1/settings"->"""{"model":"fixture","reasoningLevel":"medium"}"""
                "/api/v1/models"->"""{"models":[{"name":"fixture","size":1}]}"""
                "/api/v1/chats"->JSONArray().put(JSONObject().put("id",chat).put("title","Own recovery fixture")).toString()
                "/api/v1/storage"->"""{"items":[]}"""
                "/api/v1/chats/"+chat->saved.toString()
                "/api/v1/chats/"+chat+"/responses/"+request->if(polls.incrementAndGet()==1)"""{"state":"running"}""" else JSONObject().put("state","completed").put("message",message).toString()
                else->"{}"
            };return MockResponse().setBody(body)
        }}
        start(server);val store=ViewModelStore();val model=AtomicReference<AppModel>()
        try{
            application.getSharedPreferences("pending_response",Context.MODE_PRIVATE).edit().clear().commit()
            Vault(application).save(Connection("http://127.0.0.1:"+server.port,token))
            val pending=PendingResponse(chat,request,"/chats/"+chat+"/message","Own test")
            application.getSharedPreferences("pending_response",Context.MODE_PRIVATE).edit().putString("value",pending.json().toString()).commit()
            instrumentation.runOnMainSync{model.set(ViewModelProvider(store,ViewModelProvider.AndroidViewModelFactory.getInstance(application))[AppModel::class.java])}
            var restored=false;var connectedWorking=false;val deadline=SystemClock.elapsedRealtime()+15000
            while(SystemClock.elapsedRealtime()<deadline){instrumentation.runOnMainSync{val state=model.get().state;connectedWorking=connectedWorking||(state.streaming&&state.connected&&!state.responseRecovering&&state.activity.startsWith("Verbunden"));restored=state.messages.lastOrNull()?.content=="PERSISTED_REQUEST_RESTORED"&&!state.streaming};if(restored)break;SystemClock.sleep(80)}
            assertTrue("Persisted outcome must be loaded after a new ViewModel starts",restored)
            assertTrue("A running accepted job must stop displaying a false connection failure",connectedWorking)
            assertEquals("Restoring a request must never POST it again",0,posts.get())
            assertFalse(application.getSharedPreferences("pending_response",Context.MODE_PRIVATE).contains("value"))
        }finally{instrumentation.runOnMainSync{store.clear()};server.shutdown()}
    }

    @Test fun apkPreviewAppearsDuringTheOriginalBuildAndClearsAfterwards() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        assertTrue(app.packageName.endsWith(".debug.recoveryqa"))
        val chatId = UUID.randomUUID().toString()
        val approvalId = UUID.randomUUID().toString()
        val chat = JSONObject().put("id", chatId).put("title", "Testvorschau")
            .put("messages", JSONArray().put(JSONObject().put("role", "assistant").put("content", "APK bereit")
                .put("approvals", JSONArray().put(JSONObject().put("id", approvalId)))))
        val bytes = ByteArrayOutputStream()
        val bitmap = Bitmap.createBitmap(32, 64, Bitmap.Config.ARGB_8888)
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bytes)
        bitmap.recycle()
        val preview = JSONObject().put("androidQaPreview", JSONObject().put("step", 1).put("totalSteps", 2)
            .put("jpeg", Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP))).toString() + "\n"
        val posts = AtomicInteger()
        val requestedPreview = AtomicReference<JSONObject>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/health" -> MockResponse().setBody("""{"version":"0.1.17","ollama":true}""")
                "/api/v1/settings" -> MockResponse().setBody("""{"model":"fixture"}""")
                "/api/v1/models" -> MockResponse().setBody("""{"models":[{"name":"fixture"}]}""")
                "/api/v1/chats" -> MockResponse().setBody(JSONArray().put(chat).toString())
                "/api/v1/chats/$chatId" -> MockResponse().setBody(chat.toString())
                "/api/v1/chats/$chatId/sandbox/stream" -> {
                    posts.incrementAndGet()
                    requestedPreview.set(JSONObject(request.body.readUtf8()))
                    MockResponse().setBody(preview + "{\"done\":true}\n")
                        .throttleBody(preview.toByteArray().size.toLong(), 1, TimeUnit.SECONDS)
                }
                else -> MockResponse().setBody("{}")
            }
        }
        val store = ViewModelStore()
        lateinit var model: AppModel
        fun awaitState(condition: (AppState) -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 12000
            while (SystemClock.elapsedRealtime() < deadline) {
                var match = false
                instrumentation.runOnMainSync { match = condition(model.state) }
                if (match) return
                SystemClock.sleep(40)
            }
            fail("Expected chat state was not observed")
        }
        start(server)
        try {
            app.getSharedPreferences("pending_response", Context.MODE_PRIVATE).edit().clear().commit()
            Vault(app).save(Connection("http://127.0.0.1:${server.port}", token))
            instrumentation.runOnMainSync {
                model = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppModel::class.java]
            }
            awaitState { it.connected }
            instrumentation.runOnMainSync { model.openChat(chatId) }
            awaitState { it.chatId == chatId }
            instrumentation.runOnMainSync { model.executeSandbox(approvalId) }
            awaitState { state ->
                val frame = state.androidQaPreview
                state.streaming && frame?.step == 1 && frame.totalSteps == 2 && frame.image.width == 32
            }
            awaitState { !it.streaming && it.androidQaPreview == null }
            assertEquals(1, posts.get())
            assertTrue(requestedPreview.get().getBoolean("androidQaPreview"))
            assertEquals(approvalId, requestedPreview.get().getString("approvalId"))
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            server.shutdown()
        }
    }
}
