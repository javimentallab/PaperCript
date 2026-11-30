package com.javimetallab.papercript.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.Binarizer
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

/**
 * The card QR as a standalone image, to send through a messaging app, and the
 * way back: finding card QRs in an image someone received.
 *
 * Plain Kotlin and ZXing, no Android classes, so both directions can be tested
 * on the JVM. Turning the pixels into a PNG is left to the caller.
 *
 * The image carries the same payload as the printed card (label and encrypted
 * code) and nothing else: never the password, never the master password.
 */
object QrImage {

    /**
     * White border, in modules. The spec asks for four; the extra two keep the
     * symbol clear of the rounded corners and the cropping that chat apps apply
     * to image previews.
     */
    const val QUIET_ZONE_MODULES = 6

    /**
     * Side of the exported image. WhatsApp and most messengers re-encode images
     * as JPEG and shrink them to somewhere around 1280–1600 px, so at this size
     * the image is not scaled, only recompressed, and each module stays about
     * 20 px wide: plenty for JPEG artefacts not to matter.
     */
    const val DEFAULT_SIDE_PX = 1080

    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    /** ARGB pixels, row by row, as Android's Bitmap.setPixels expects them. */
    class Raster(val width: Int, val height: Int, val pixels: IntArray)

    /**
     * Renders the payload as a square QR on white.
     *
     * Same error correction as the printed card (level Q). Each module is a
     * whole number of pixels: with scaling done here, nothing blurs the edges
     * before the messenger's own compression does.
     */
    fun render(payload: String, sidePx: Int = DEFAULT_SIDE_PX): Raster {
        val qr = Encoder.encode(
            payload,
            ErrorCorrectionLevel.Q,
            mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")
        )
        val matrix = qr.matrix
        val modules = matrix.width
        val totalModules = modules + 2 * QUIET_ZONE_MODULES
        val scale = (sidePx / totalModules).coerceAtLeast(1)
        val side = totalModules * scale
        val offset = QUIET_ZONE_MODULES * scale

        val pixels = IntArray(side * side) { WHITE }
        for (my in 0 until modules) {
            for (mx in 0 until modules) {
                if (matrix.get(mx, my).toInt() != 1) continue
                val left = offset + mx * scale
                val top = offset + my * scale
                for (y in top until top + scale) {
                    pixels.fill(BLACK, y * side + left, y * side + left + scale)
                }
            }
        }
        return Raster(side, side, pixels)
    }

    /**
     * Every QR text found in an image, in no particular order and without
     * repeats. Empty if there is none.
     *
     * Two binarizers are tried: the hybrid one copes with uneven lighting in a
     * photo, the global one with flat images such as screenshots, where the
     * hybrid one occasionally misses.
     */
    fun decode(pixels: IntArray, width: Int, height: Int): List<String> {
        val source = RGBLuminanceSource(width, height, pixels)
        val found = LinkedHashSet<String>()
        for (binarizer in listOf<(LuminanceSource) -> Binarizer>(::HybridBinarizer, ::GlobalHistogramBinarizer)) {
            found += decodeWith(BinaryBitmap(binarizer(source)))
            if (found.isNotEmpty()) break
        }
        return found.toList()
    }

    /** The cards among the QRs in an image, without repeats. */
    fun cards(texts: List<String>): List<QrCodec.Parsed> =
        texts.mapNotNull(QrCodec::parse).distinct()

    private fun decodeWith(bitmap: BinaryBitmap): List<String> {
        val reader = QRCodeMultiReader()
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true
        )
        return try {
            reader.decodeMultiple(bitmap, hints).mapNotNull { it.text }
        } catch (_: NotFoundException) {
            emptyList()
        }
    }
}
