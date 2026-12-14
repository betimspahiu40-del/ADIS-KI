package de.adis.ai

import android.content.ContentUris
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

/**
 * Real MediaStore tests, using finished generated artifacts staged in the DEBUG
 * app's private cache/media-qa directory. No gallery-read permission is granted.
 * Every published/pending row has a fresh UUID and is removed after the test.
 * The user's release app and existing media are never modified.
 */
@RunWith(AndroidJUnit4::class)
class GeneratedMediaDeviceTest {
    private data class Fixture(val file: File, val sha256: String, val size: Long, val mime: String)
    private data class Qa(val context: Context, val root: File, val manifest: JSONObject)
    private data class Stored(
        val uri: Uri, val name: String, val mime: String, val size: Long,
        val pending: Int, val width: Int, val height: Int, val duration: Long,
        val relativePath: String
    )
    private data class Video(val width: Int, val height: Int, val duration: Long, val mime: String, val audio: Boolean)

    private fun qa(): Qa {
        assumeTrue("MediaStore ownership tests require Android 10+", Build.VERSION.SDK_INT >= 29)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("Use the isolated debug app, never the user's release install",
            context.packageName.startsWith("de.adis.ai.debug."))
        assertTrue(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        for (permission in listOf(
            "android.permission.READ_EXTERNAL_STORAGE", "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
        )) {
            assertEquals("Test must not rely on $permission", PackageManager.PERMISSION_DENIED,
                context.checkSelfPermission(permission))
        }
        val root = File(context.cacheDir, "media-qa").canonicalFile
        assertTrue(root.toPath().startsWith(context.cacheDir.canonicalFile.toPath()))
        val manifest = File(root, "fixtures.json")
        assertTrue("Stage actual generated artifacts and fixtures.json via run-as first", manifest.isFile)
        return Qa(context, root, JSONObject(manifest.readText())).also {
            assertEquals(1, it.manifest.getInt("schemaVersion"))
            assertTrue(it.manifest.getString("qaRunId").isNotBlank())
        }
    }

    private fun fixture(qa: Qa, kind: String, mime: String): Fixture {
        assertTrue("Missing actual $kind fixture; select only ready test methods until it is staged",
            qa.manifest.has(kind))
        val spec = qa.manifest.getJSONObject(kind)
        val name = spec.getString("file")
        assertTrue(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}")) && !name.contains(".."))
        val file = File(qa.root, name).canonicalFile
        assertTrue("Fixture must stay inside the debug app's private QA cache", file.parentFile == qa.root)
        assertTrue("Actual generated fixture was not copied", file.isFile)
        assertEquals(mime, spec.getString("mimeType"))
        assertEquals(spec.getLong("sizeBytes"), file.length())
        assertTrue(file.length() > 0)
        val hash = spec.getString("sha256")
        assertTrue(hash.matches(Regex("[a-f0-9]{64}")))
        assertEquals("ADB transfer must preserve the actual generated artifact", hash,
            file.inputStream().use(::digest))
        return Fixture(file, hash, file.length(), mime)
    }

    private fun digest(input: InputStream): String {
        val hash = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(bytes)
            if (count < 0) break
            hash.update(bytes, 0, count)
        }
        return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun collection(image: Boolean): Uri = if (image)
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    @Suppress("DEPRECATION") // Public Android29 API; includes only pending rows visible to this app.
    private fun rows(context: Context, image: Boolean, name: String): List<Stored> {
        val base = collection(image)
        val projection = mutableListOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.RELATIVE_PATH
        )
        if (!image) projection += MediaStore.Video.VideoColumns.DURATION
        val result = mutableListOf<Stored>()
        context.contentResolver.query(MediaStore.setIncludePending(base), projection.toTypedArray(),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), null)?.use { cursor ->
            while (cursor.moveToNext()) {
                fun string(column: String) = cursor.getString(cursor.getColumnIndexOrThrow(column)) ?: ""
                fun number(column: String) = cursor.getLong(cursor.getColumnIndexOrThrow(column))
                result += Stored(ContentUris.withAppendedId(base, number(MediaStore.MediaColumns._ID)),
                    string(MediaStore.MediaColumns.DISPLAY_NAME), string(MediaStore.MediaColumns.MIME_TYPE),
                    number(MediaStore.MediaColumns.SIZE), number(MediaStore.MediaColumns.IS_PENDING).toInt(),
                    number(MediaStore.MediaColumns.WIDTH).toInt(), number(MediaStore.MediaColumns.HEIGHT).toInt(),
                    if (image) 0 else number(MediaStore.Video.VideoColumns.DURATION),
                    string(MediaStore.MediaColumns.RELATIVE_PATH))
            }
        }
        return result
    }

    private fun published(qa: Qa, image: Boolean, name: String, source: Fixture): Stored {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        var last = emptyList<Stored>()
        while (SystemClock.elapsedRealtime() < deadline) {
            last = rows(qa.context, image, name)
            val row = last.singleOrNull()
            if (row != null && row.pending == 0 && row.size == source.size && row.width > 0 && row.height > 0 &&
                (image || row.duration > 0)) return row
            SystemClock.sleep(100)
        }
        throw AssertionError("Published MediaStore metadata did not become complete: $last")
    }

    private fun cleanOwnRows(qa: Qa, image: Boolean, name: String) {
        // Exact UUID names queried without any READ permission; never a broad delete.
        for (row in rows(qa.context, image, name)) qa.context.contentResolver.delete(row.uri, null, null)
        assertTrue("Test-owned MediaStore rows must be removed", rows(qa.context, image, name).isEmpty())
    }

    private fun imageBounds(input: InputStream): BitmapFactory.Options {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(input, null, bounds)
        assertTrue("Actual PNG must decode", bounds.outWidth > 0 && bounds.outHeight > 0)
        assertEquals("image/png", bounds.outMimeType)
        return bounds
    }

    private fun videoMetadata(setSource: (MediaMetadataRetriever) -> Unit): Video {
        val retriever = MediaMetadataRetriever()
        try {
            setSource(retriever)
            val value = Video(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 0,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 0,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) ?: "",
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            )
            assertTrue("Actual MP4 must have video dimensions and duration", value.width > 0 && value.height > 0 && value.duration > 0)
            assertEquals("video/mp4", value.mime)
            return value
        } finally { retriever.release() }
    }

    private fun record(qa: Qa, method: String, details: JSONObject) {
        val file = File(qa.root, "results.json")
        val old = if (file.isFile) JSONObject(file.readText()) else JSONObject()
        val result = if (old.optString("qaRunId") == qa.manifest.getString("qaRunId")) old else JSONObject()
        result.put("qaRunId", qa.manifest.getString("qaRunId")).put("package", qa.context.packageName)
            .put("sdk", Build.VERSION.SDK_INT).put("noGalleryReadPermission", true)
            .put(method, details.put("passed", true).put("timestampMs", System.currentTimeMillis()))
        file.writeText(result.toString(2))
    }

    @Test fun actualGeneratedPngSavedWithoutReadPermission() = runBlocking {
        val qa = qa(); val source = fixture(qa, "image", "image/png")
        val expected = source.file.inputStream().use(::imageBounds)
        val name = "adis-gallery-qa-${UUID.randomUUID()}.png"
        val result = JSONObject()
        try {
            withTimeout(30_000) { GeneratedMediaGallery.save(qa.context, name) { output ->
                source.file.inputStream().use { it.copyTo(output) }
            } }
            val saved = published(qa, true, name, source)
            assertEquals("image/png", saved.mime); assertEquals(0, saved.pending)
            assertEquals("Pictures/ADIS KI/", saved.relativePath)
            assertEquals(source.sha256, qa.context.contentResolver.openInputStream(saved.uri)!!.use(::digest))
            val actual = qa.context.contentResolver.openInputStream(saved.uri)!!.use(::imageBounds)
            assertEquals(expected.outWidth, actual.outWidth); assertEquals(expected.outHeight, actual.outHeight)
            assertEquals(actual.outWidth, saved.width); assertEquals(actual.outHeight, saved.height)
            result.put("sha256", source.sha256).put("mimeType", saved.mime).put("sizeBytes", saved.size)
                .put("width", actual.outWidth).put("height", actual.outHeight).put("pending", saved.pending)
        } finally { cleanOwnRows(qa, true, name) }
        record(qa, "pngSaved", result.put("testRowRemoved", true))
    }

    @Test fun actualGeneratedMp4SavedWithoutReadPermission() = runBlocking {
        val qa = qa(); val source = fixture(qa, "video", "video/mp4")
        val expected = videoMetadata { it.setDataSource(source.file.absolutePath) }
        val name = "adis-gallery-qa-${UUID.randomUUID()}.mp4"
        val result = JSONObject()
        try {
            withTimeout(30_000) { GeneratedMediaGallery.save(qa.context, name) { output ->
                source.file.inputStream().use { it.copyTo(output) }
            } }
            val saved = published(qa, false, name, source)
            assertEquals("video/mp4", saved.mime); assertEquals(0, saved.pending)
            assertEquals("Movies/ADIS KI/", saved.relativePath)
            assertEquals(source.sha256, qa.context.contentResolver.openInputStream(saved.uri)!!.use(::digest))
            val actual = videoMetadata { it.setDataSource(qa.context, saved.uri) }
            assertEquals(expected.width, actual.width); assertEquals(expected.height, actual.height)
            assertEquals(actual.width, saved.width); assertEquals(actual.height, saved.height)
            assertEquals(expected.duration, actual.duration)
            assertTrue("Indexed duration must match the real MP4", abs(saved.duration - expected.duration) <= max(250L, expected.duration / 20))
            assertEquals("Saving must preserve the audio track", expected.audio, actual.audio)
            result.put("sha256", source.sha256).put("mimeType", saved.mime).put("sizeBytes", saved.size)
                .put("width", actual.width).put("height", actual.height).put("durationMs", actual.duration)
                .put("indexedDurationMs", saved.duration).put("hasAudio", actual.audio).put("pending", saved.pending)
        } finally { cleanOwnRows(qa, false, name) }
        record(qa, "mp4Saved", result.put("testRowRemoved", true))
    }

    @Test fun failedDownloadRemovesItsPendingRow() = runBlocking {
        val qa = qa(); val source = fixture(qa, "image", "image/png")
        val name = "adis-gallery-qa-${UUID.randomUUID()}.png"
        var pendingSeen = false; var expectedFailure = false
        try {
            try {
                withTimeout(30_000) { GeneratedMediaGallery.save(qa.context, name) { output ->
                    source.file.inputStream().use { input ->
                        val bytes = ByteArray(256); val count = input.read(bytes)
                        if (count > 0) output.write(bytes, 0, count)
                    }
                    val pending = rows(qa.context, true, name)
                    assertEquals("The real pending row must exist before the simulated network loss", 1, pending.size)
                    assertEquals(1, pending.single().pending); pendingSeen = true
                    throw IOException("Intentional QA stream loss after partial real PNG bytes")
                } }
            } catch (e: IOException) { expectedFailure = e.message?.startsWith("Intentional QA") == true }
            assertTrue("Original download error must propagate", expectedFailure)
            assertTrue(pendingSeen)
            assertTrue("Failed save must roll back pending row, not publish partial media", rows(qa.context, true, name).isEmpty())
        } finally { cleanOwnRows(qa, true, name) }
        record(qa, "failedStreamRollback", JSONObject().put("pendingRowObserved", pendingSeen).put("pendingRowsRemaining", 0))
    }

    @Test fun cancelledDownloadRemovesItsPendingRow() = runBlocking {
        val qa = qa(); fixture(qa, "image", "image/png")
        val name = "adis-gallery-qa-${UUID.randomUUID()}.png"
        var cancelled = false; var pendingSeen = false
        try {
            try {
                withTimeout(30_000) { GeneratedMediaGallery.save(qa.context, name) { output ->
                    output.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47))
                    val pending = rows(qa.context, true, name)
                    assertEquals(1, pending.size); assertEquals(1, pending.single().pending); pendingSeen = true
                    throw CancellationException("Intentional QA download cancellation")
                } }
            } catch (e: CancellationException) { cancelled = e.message?.startsWith("Intentional QA") == true }
            assertTrue("Cancellation must propagate", cancelled); assertTrue(pendingSeen)
            assertTrue("NonCancellable cleanup must remove the pending row", rows(qa.context, true, name).isEmpty())
        } finally { cleanOwnRows(qa, true, name) }
        record(qa, "cancelledStreamRollback", JSONObject().put("pendingRowObserved", pendingSeen).put("pendingRowsRemaining", 0))
    }
}
