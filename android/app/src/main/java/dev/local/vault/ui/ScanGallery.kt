package dev.local.vault.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.local.vault.library
import dev.local.vault.library.Scan
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Opens the phone's photo picker. Each picked photo becomes a scan of one book. */
val LocalGallery = staticCompositionLocalOf<() -> Unit> { {} }

/** Goes around the whole app: Perch can lock while photos are being picked, and they must not get lost then. */
@Composable
fun GalleryHost(content: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { photos ->
        photos.forEach { reader.execute { read(app, it) } }
    }
    // Play Services downloads the readers once. Asking at the start has them ready before the first scan; until then a scan sends its photo.
    LaunchedEffect(Unit) { ModuleInstall.getClient(app).installModules(ModuleInstallRequest.newBuilder().addApi(textReader()).addApi(codeReader()).build()) }
    CompositionLocalProvider(LocalGallery provides { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, content = content)
}

fun textReader() = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
fun codeReader() = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_EAN_13).build())

/** Reads pictures one at a time, and goes on when the screen that asked is closed. */
val reader: java.util.concurrent.ExecutorService = Executors.newSingleThreadExecutor()

/** Reads the text and the barcode on the phone, as the camera does, and leaves the rest to the queue. */
private fun read(ctx: Context, photo: Uri) {
    val picture = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, photo)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // the text reader needs the pixels
            val f = (1600f / maxOf(info.size.width, info.size.height)).coerceAtMost(1f)
            d.setTargetSize((info.size.width * f).toInt().coerceAtLeast(1), (info.size.height * f).toInt().coerceAtLeast(1))
        }
    } catch (e: Exception) {
        ctx.mainExecutor.execute { Toast.makeText(ctx, "A photo could not be opened", Toast.LENGTH_LONG).show() }
        return
    }
    // When reading fails the photo itself is still there to look at.
    val text = runCatching { textReader().use { Tasks.await(it.process(InputImage.fromBitmap(picture, 0))) } }.getOrNull()
    val (_, blocks) = readCover(null, text, picture.width.toFloat(), picture.height.toFloat())
    ctx.library.queue(Scan(UUID.randomUUID().toString(), barcodeIn(picture), blocks, System.currentTimeMillis()), picture.small())
}

/** Blocking. */
fun barcodeIn(picture: Bitmap): String? =
    runCatching { codeReader().use { Tasks.await(it.process(InputImage.fromBitmap(picture, 0))) } }.getOrNull().orEmpty().firstNotNullOfOrNull(::isbn)

/** Only a book's barcode starts with 978 or 979. */
fun isbn(b: Barcode) = b.rawValue?.takeIf { it.startsWith("978") || it.startsWith("979") }

/** A JPEG small enough to send over a phone connection, and large enough to read a cover. */
fun Bitmap.small(): ByteArray {
    val f = (1200f / maxOf(width, height)).coerceAtMost(1f)
    val b = Bitmap.createScaledBitmap(this, (width * f).toInt().coerceAtLeast(1), (height * f).toInt().coerceAtLeast(1), true)
    return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
}

/** The photo a scan was made from, [shrink] times smaller. Null until it is loaded, or when there is none. */
@Composable
fun scanPhoto(scanId: String, shrink: Int): ImageBitmap? {
    val lib = LocalContext.current.library
    return produceState<ImageBitmap?>(null, scanId) {
        value = withContext(Dispatchers.IO) {
            lib.photo(scanId)?.let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = shrink }) }?.asImageBitmap()
        }
    }.value
}
