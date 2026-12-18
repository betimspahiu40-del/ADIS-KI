package de.adis.ai

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

/** A full-sized camera capture is needed for the TLS pin and multiple routes.
 * The file stays in private cache only for decoding, separate from chat attachments. */
@Composable
fun BackendQrButton(model: AppModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val directory = remember(context) { File(context.cacheDir, "mobile-pair") }
    var name by rememberSaveable { mutableStateOf("") }
    val scanner = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = File(directory, name)
        name = ""
        if (file.isFile) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    try {
                        if (success) runCatching { decodeBackendQr(file) }.getOrNull() else null
                    } finally { file.delete() }
                }
                if (success) {
                    if (text == null) model.notice(ui("QR-Code nicht erkannt. Bitte den ganzen Code fotografieren."))
                    else model.pairFromQr(text)
                }
            }
        }
    }
    Button(onClick = {
        try {
            directory.mkdirs()
            name = UUID.randomUUID().toString()+".jpg"
            val uri = FileProvider.getUriForFile(context,context.packageName+".previews",File(directory,name))
            scanner.launch(uri)
        } catch (_:Exception) {
            name = ""
            model.notice(ui("Die Kamera konnte nicht geöffnet werden."))
        }
    },enabled = name.isEmpty()) { Text(ui("QR-Code vom Laptop scannen")) }
    Text(ui("Öffne in ADIS KI Desktop die Einstellungen und wähle „Android verbinden“. Scanne nur den Code von deinem eigenen Laptop."))
}

internal fun decodeBackendQr(file:File):String? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    if (options.outWidth < 1 || options.outHeight < 1) return null
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 1600)
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
    options.inJustDecodeBounds = false
    val image = BitmapFactory.decodeFile(file.path,options) ?: return null
    return try {
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
        val source = RGBLuminanceSource(image.width,image.height,pixels)
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source)),mapOf(
            DecodeHintType.TRY_HARDER to true,DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)
        )).text
    } finally { image.recycle() }
}
