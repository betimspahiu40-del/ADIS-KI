package de.adis.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

data class Connection(val url: String = "", val token: String = "", val fingerprint: String = "", val urls:List<String> = emptyList())
class ApiFailure(val status:Int,message:String):IOException(message)

/** AES-GCM key is non-exportable in Android Keystore; backups are disabled in the manifest. */
class Vault(context: Context) {
    private val prefs = context.getSharedPreferences("secure_connection", Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("adis_connection_v1", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("adis_connection_v1", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun save(c: Connection) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val plain = JSONObject().put("url", c.url).put("token", c.token).put("fingerprint", c.fingerprint).put("urls",JSONArray(c.urls)).toString().toByteArray()
        val encrypted = cipher.doFinal(plain)
        check(prefs.edit().putString("value", Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)).commit()) { "Einstellungen konnten nicht gespeichert werden" }
    }
    fun load(): Connection { return try {
        val all = Base64.decode(prefs.getString("value", null) ?: return Connection(), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all.copyOfRange(0, 12))) }
        val j = JSONObject(String(cipher.doFinal(all.copyOfRange(12, all.size)), Charsets.UTF_8))
        Connection(j.optString("url"), j.optString("token"), j.optString("fingerprint"),j.optJSONArray("urls")?.let{a->(0 until a.length()).map{a.getString(it)}}?:emptyList())
    } catch (_: Exception) { Connection() } }
}

class Api(private val connection: Connection) {
    private val client: OkHttpClient
    init {
        val uri = URI(connection.url)
        require(uri.scheme in listOf("http", "https") && uri.host != null && uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null && (uri.path.isNullOrEmpty() || uri.path == "/")) { "Backend-Adresse muss http(s)://Host:Port sein" }
        require(uri.scheme == "https" || uri.host in listOf("localhost", "127.0.0.1", "10.0.2.2")) { "Im WLAN ist HTTPS erforderlich" }
        require(connection.token.length >= 32) { "Zugriffstoken fehlt oder ist zu kurz" }
        val builder = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(1250, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
        val pin = connection.fingerprint.replace(":", "").replace(" ", "").lowercase()
        if (pin.isNotBlank()) {
            require(pin.matches(Regex("[0-9a-f]{64}"))) { "SHA-256-Fingerabdruck muss 64 Hex-Zeichen haben" }
            val trust = object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) { throw java.security.cert.CertificateException("Kein Client-Zertifikat") }
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                    if (chain.isEmpty()) throw java.security.cert.CertificateException("Zertifikat fehlt")
                    chain[0].checkValidity()
                    if (fingerprint(chain[0]) != pin) throw java.security.cert.CertificateException("Backend-Zertifikat stimmt nicht überein")
                }
            }
            val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
            builder.sslSocketFactory(ssl.socketFactory, trust).hostnameVerifier { _, session ->
                // Exact out-of-band certificate pin authenticates this self-signed local server.
                try { fingerprint(session.peerCertificates[0] as X509Certificate) == pin } catch (_: Exception) { false }
            }
        }
        client = builder.build()
    }
    private fun fingerprint(cert: X509Certificate): String = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
    private fun request(path: String, method: String, body: JSONObject?): Request {
        require(path.startsWith("/") && !path.contains(".."))
        val payload = if (method in listOf("GET", "HEAD")) null else (body ?: JSONObject()).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        return Request.Builder().url(connection.url.trimEnd('/') + "/api/v1" + path).header("Authorization", "Bearer ${connection.token}").method(method, payload).build()
    }
    suspend fun bytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        client.newCall(request(path, "GET", null)).execute().use { r ->
            if (!r.isSuccessful) throw ApiFailure(r.code,error(r))
            val stream = r.body?.byteStream() ?: throw IOException("Leere Antwort")
            readLimited(stream, 6 * 1024 * 1024)
        }
    }
    suspend fun speech(text:String):ByteArray=withContext(Dispatchers.IO){
        client.newCall(request("/voice/synthesize","POST",JSONObject().put("text",text))).execute().use{r->
            if(!r.isSuccessful)throw ApiFailure(r.code,error(r))
            readLimited(r.body?.byteStream()?:throw IOException("Leere Sprachausgabe"),10*1024*1024)
        }
    }
    suspend fun json(path: String, method: String = "GET", body: JSONObject? = null): Any = withContext(Dispatchers.IO) {
        client.newCall(request(path, method, body)).execute().use { r ->
            if (!r.isSuccessful) throw ApiFailure(r.code,error(r))
            val text = r.body?.string() ?: throw IOException("Leere Antwort")
            if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text)
        }
    }
    suspend fun download(path:String,output:java.io.OutputStream)=withContext(Dispatchers.IO){
        client.newCall(request(path,"GET",null)).execute().use{r->
            if(!r.isSuccessful)throw ApiFailure(r.code,error(r))
            val stream=r.body?.byteStream()?:throw IOException("Leere Datei")
            val buffer=ByteArray(65536);var total=0L
            while(true){val n=stream.read(buffer);if(n<0)break;total+=n;if(total>TransferLimits.FILE_BYTES)throw IOException("Datei größer als 920 MiB");output.write(buffer,0,n)}
        }
    }
    suspend fun upload(name:String,context:Context,uri:android.net.Uri,length:Long):JSONObject=withContext(Dispatchers.IO){
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}"))&&!name.contains(".."))
        require(length<0||length<=TransferLimits.FILE_BYTES){"Maximal 920 MiB pro Datei"}
        val body=object:RequestBody(){
            override fun contentType()="application/octet-stream".toMediaType()
            override fun contentLength()=length
            override fun writeTo(sink:okio.BufferedSink){
                context.contentResolver.openInputStream(uri)?.use{input->val buffer=ByteArray(65536);var total=0L;while(true){val n=input.read(buffer);if(n<0)break;total+=n;if(total>TransferLimits.FILE_BYTES)throw IOException("Maximal 920 MiB pro Datei");sink.write(buffer,0,n)}}?:throw IOException("Datei nicht lesbar")
            }
        }
        val request=Request.Builder().url(connection.url.trimEnd('/')+"/api/v1/files/$name/content").header("Authorization","Bearer ${connection.token}").post(body).build()
        client.newCall(request).execute().use{response->if(!response.isSuccessful)throw ApiFailure(response.code,error(response));JSONObject(response.body?.string()?:throw IOException("Leere Upload-Antwort"))}
    }
    suspend fun stream(path: String, body: JSONObject, onEvent: suspend (JSONObject) -> Unit) = withContext(Dispatchers.IO) {
        client.newCall(request(path, "POST", body)).execute().use { r ->
            if (!r.isSuccessful) throw ApiFailure(r.code,error(r))
            val reader = r.body?.charStream()?.buffered() ?: throw IOException("Leere Antwort")
            while (true) { val line = reader.readLine() ?: break; if (line.isNotBlank()) onEvent(JSONObject(line)) }
        }
    }
    private fun error(r: Response): String = try { JSONObject(r.body?.string() ?: "{}").optString("error", "HTTP ${r.code}") } catch (_: Exception) { "HTTP ${r.code}" }
    fun close() { client.dispatcher.cancelAll(); client.connectionPool.evictAll() }
}

object TransferLimits{const val FILE_BYTES=920L*1024*1024}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

fun readLimited(stream: java.io.InputStream, limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) { val n = stream.read(buffer); if (n < 0) break
        if (output.size() + n > limit) throw IOException("Datei zu groß (maximal ${limit / 1024} KiB)")
        output.write(buffer, 0, n)
    }
    return output.toByteArray()
}
