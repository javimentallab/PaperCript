package com.javimetallab.papercript.qr

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * The Android half of [QrImage]: writing the card QR to a PNG that another app
 * can pick up, and reading the QRs back from an image the user chooses.
 *
 * No permission is involved either way. The PNG goes to the app's cache and is
 * lent through a FileProvider for the share only; images are picked with the
 * system photo picker, which hands over just the one the user chose.
 */
object QrImageFiles {

    /** Subfolder of the cache, and the only one the FileProvider exposes. */
    private const val SHARE_DIR = "shared_qr"

    /**
     * Images are scaled down until their longer side is at most this. A photo
     * from the camera is 4000 px or more, which is far more than a QR needs
     * and too much memory to hold as ARGB.
     */
    private const val MAX_READ_SIDE_PX = 2048

    /**
     * Writes the card QR as a PNG and returns the intent that opens the system
     * share sheet with it.
     *
     * Earlier exports are deleted first: there is never more than one image
     * lying around. The newest one has to stay until the receiving app has read
     * it, which may be after we lose focus, so it is cleared on the next export
     * or the next start ([clearShared]).
     */
    suspend fun shareIntent(
        context: Context,
        label: String,
        code: String,
        chooserTitle: String
    ): Intent = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, SHARE_DIR)
        dir.deleteRecursively()
        if (!dir.mkdirs()) throw IOException("Cannot create $dir")

        // A new name each time: some apps cache by URI and would resend the
        // previous card.
        val file = File(dir, "papercript-qr-${System.currentTimeMillis()}.png")

        val raster = QrImage.render(QrCodec.payload(label, code))
        val bitmap = Bitmap.createBitmap(
            raster.pixels, raster.width, raster.height, Bitmap.Config.ARGB_8888
        )
        try {
            file.outputStream().use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IOException("PNG encoding failed")
                }
            }
        } finally {
            bitmap.recycle()
        }

        val uri = FileProvider.getUriForFile(context, authority(context), file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            // The clip carries the read grant to the chosen app and lets the
            // share sheet show a thumbnail.
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(send, chooserTitle)
    }

    /** Deletes any image left from an earlier share. */
    fun clearShared(context: Context) {
        File(context.cacheDir, SHARE_DIR).deleteRecursively()
    }

    /**
     * Every QR text in the image at [uri]. Empty if there is none.
     *
     * @throws IOException if the image cannot be opened or decoded.
     */
    suspend fun readQrTexts(context: Context, uri: Uri): List<String> =
        withContext(Dispatchers.IO) {
            val bitmap = decodeBitmap(context, uri)
            try {
                val width = bitmap.width
                val height = bitmap.height
                val pixels = IntArray(width * height)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                withContext(Dispatchers.Default) { QrImage.decode(pixels, width, height) }
            } finally {
                bitmap.recycle()
            }
        }

    private fun authority(context: Context) = "${context.packageName}.qrshare"

    private fun decodeBitmap(context: Context, uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder also reads HEIF, which is what many cameras save.
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.setTargetSampleSize(sampleSize(info.size.width, info.size.height))
                // getPixels needs a software bitmap; the default may live on the GPU.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }

        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: throw IOException("Cannot open $uri")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Not an image")

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("Not an image")
    }

    /** Power of two that brings the longer side down to [MAX_READ_SIDE_PX]. */
    private fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (maxOf(width, height) / sample > MAX_READ_SIDE_PX) sample *= 2
        return sample
    }
}
