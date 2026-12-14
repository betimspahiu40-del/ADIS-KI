package de.adis.ai
import kotlinx.coroutines.*
import okhttp3.mockwebserver.*
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ApiRecoveryTest {
    private val token="fixture-only-token-".repeat(3)
    @Test fun runningResponseReportsReconnectedBeforeCompletion()=runBlocking {
        val server=MockWebServer();server.enqueue(MockResponse().setBody("""{"state":"running"}"""));server.enqueue(MockResponse().setBody("""{"state":"completed","message":{"status":"failed","content":"saved provider error"}}"""));server.start(java.net.InetAddress.getByName("127.0.0.1"),0)
        val api=Api(Connection("http://127.0.0.1:"+server.port,token));val events=mutableListOf<JSONObject>()
        try{
            withTimeout(5000){api.resumeResponse(PendingResponse(UUID.randomUUID().toString(),UUID.randomUUID().toString(),"/unused")){events+=it}}
            val connected=events.first{it.optBoolean("reconnected")};assertTrue(connected.getString("activity").startsWith("Verbunden"))
            assertTrue(events.last().optBoolean("done"));assertEquals("saved provider error",events.last().getString("error"))
            assertEquals(2,server.requestCount);repeat(2){assertEquals("GET",server.takeRequest().method)}
        }finally{api.close(true);server.shutdown()}
    }
    @Test fun retiredClientDoesNotCancelItsRunningResponse()=runBlocking {
        val server=MockWebServer()
        val first="{\"delta\":\"first\"}\n"
        server.enqueue(MockResponse().setBody(first+"{\"done\":true}\n").throttleBody(first.length.toLong(),200,TimeUnit.MILLISECONDS))
        server.start(java.net.InetAddress.getByName("127.0.0.1"),0);val api=Api(Connection("http://127.0.0.1:"+server.port,token))
        try{
            var done=false
            withTimeout(5000){api.stream("/fixture",JSONObject()){if(it.has("delta"))api.retire();if(it.optBoolean("done"))done=true}}
            assertTrue(done);assertEquals(1,server.requestCount)
        }finally{api.close(true);server.shutdown()}
    }
    @Test fun socketLossRecoversByGetWithoutRepeatingPost()=runBlocking {
        val server=MockWebServer();val posts=AtomicInteger();val gets=AtomicInteger()
        server.dispatcher=object:Dispatcher(){override fun dispatch(request:RecordedRequest):MockResponse{
            if(request.method=="POST"){posts.incrementAndGet();return MockResponse().setBody("{\"delta\":\"partial\"}\n"+" ".repeat(50000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)}
            gets.incrementAndGet();return MockResponse().setBody("""{"state":"completed","message":{"role":"assistant","status":"completed","content":"confirmed"}}""")
        }}
        server.start(java.net.InetAddress.getByName("127.0.0.1"),0);val api=Api(Connection("http://127.0.0.1:"+server.port,token))
        try{
            val events=mutableListOf<JSONObject>()
            withTimeout(8000){api.stream("/chats/"+UUID.randomUUID()+"/message",JSONObject().put("requestId",UUID.randomUUID().toString())){events+=it}}
            assertEquals(1,posts.get());assertTrue(gets.get()>=1);assertTrue(events.any{it.optBoolean("reconnecting")})
            assertEquals("confirmed",events.last().getJSONObject("message").getString("content"))
            assertEquals("Bearer $token",server.takeRequest().getHeader("Authorization"))
        }finally{api.close(true);server.shutdown()}
    }
    @Test fun coroutineCancellationStopsBlockedSocketPromptly()=runBlocking {
        val server=MockWebServer();server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));server.start(java.net.InetAddress.getByName("127.0.0.1"),0)
        val api=Api(Connection("http://127.0.0.1:"+server.port,token));val started=System.nanoTime()
        try{
            try{withTimeout(350){api.stream("/fixture",JSONObject()){}};fail("expected cancellation")}catch(_:TimeoutCancellationException){}
            assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-started)<3)
        }finally{api.close(true);server.shutdown()}
    }
    @Test fun resumeNeverPostsAnUnconfirmedRequest()=runBlocking {
        val server=MockWebServer();server.enqueue(MockResponse().setBody("""{"state":"completed","message":{"status":"completed","content":"persisted"}}"""));server.start(java.net.InetAddress.getByName("127.0.0.1"),0)
        val api=Api(Connection("http://127.0.0.1:"+server.port,token))
        try{
            val operation=PendingResponse(UUID.randomUUID().toString(),UUID.randomUUID().toString(),"/unused")
            var done=false;api.resumeResponse(operation){if(it.optBoolean("done"))done=true}
            assertTrue(done);assertEquals("GET",server.takeRequest().method);assertEquals(1,server.requestCount)
        }finally{api.close(true);server.shutdown()}
    }
    @Test fun httpAuthorizationFailureIsNotRetriedOrConvertedToSuccess()=runBlocking {
        val server=MockWebServer();server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"token revoked"}"""));server.start(java.net.InetAddress.getByName("127.0.0.1"),0)
        val api=Api(Connection("http://127.0.0.1:"+server.port,token))
        try{
            try{api.stream("/chats/"+UUID.randomUUID()+"/message",JSONObject().put("requestId",UUID.randomUUID().toString())){};fail("expected failure")}catch(e:ApiFailure){assertEquals(401,e.status)}
            assertEquals(1,server.requestCount)
        }finally{api.close(true);server.shutdown()}
    }
    @Test fun certificateMismatchNeverFallsBackOrReplaysTheRequest()=runBlocking {
        val server=MockWebServer();val certificate=HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls=HandshakeCertificates.Builder().heldCertificate(certificate).build();server.useHttps(tls.sslSocketFactory(),false);server.start(java.net.InetAddress.getByName("127.0.0.1"),0)
        val api=Api(Connection(server.url("/").toString(),token,"0".repeat(64)))
        try{
            try{withTimeout(5000){api.stream("/chats/"+UUID.randomUUID()+"/message",JSONObject().put("requestId",UUID.randomUUID().toString())){}};fail("expected TLS rejection")}catch(_:javax.net.ssl.SSLException){}
            assertEquals(0,server.requestCount)
        }finally{api.close(true);server.shutdown()}
    }
    @Test fun pendingRequestRoundTripKeepsIdentityAndRejectsOtherChat(){
        val chat=UUID.randomUUID().toString();val operation=PendingResponse(chat,UUID.randomUUID().toString(),"/chats/"+chat+"/message","original task")
        assertEquals(operation,PendingResponse.parse(operation.json().toString()))
        assertNull(PendingResponse.parse(operation.json().put("chat",UUID.randomUUID().toString()).toString()))
        assertNull(PendingResponse.from("/jobs",operation.requestId))
    }
}
