package com.javimetallab.papercript

import com.javimetallab.papercript.crypto.Base32
import com.javimetallab.papercript.crypto.PasswordGenerator
import com.javimetallab.papercript.crypto.SecretCodec
import com.javimetallab.papercript.qr.QrCodec
import com.javimetallab.papercript.qr.QrImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The exported QR image and the way back.
 *
 * Unit tests compile against android.jar, which has neither Android's real
 * Bitmap nor the JDK's ImageIO, so the PNG step itself is not covered here.
 * What is covered is that the pixels QrImage draws still decode after the kind
 * of damage a messenger does: shrinking, blurring, noise.
 */
class QrImageTest {

    private val code = "K3F92MQX7BTRW8ZP4DHC6NJ5AYGE0V1S2K3F92MQX7BTRW8ZP4"

    @Test
    fun `the rendered image decodes back to the same card`() {
        val label = "Compañía eléctrica | casa"
        val raster = QrImage.render(QrCodec.payload(label, code))

        val cards = QrImage.cards(QrImage.decode(raster.pixels, raster.width, raster.height))

        assertEquals(listOf(QrCodec.Parsed(label, code)), cards)
    }

    @Test
    fun `the image is square, big enough and has a white margin`() {
        val raster = QrImage.render(QrCodec.payload("gmail", code))

        assertEquals(raster.width, raster.height)
        assertTrue("Too small: ${raster.width}", raster.width >= 900)
        assertTrue("Too big: ${raster.width}", raster.width <= QrImage.DEFAULT_SIDE_PX)

        // More than the four-module quiet zone the spec asks for, all white.
        val margin = raster.width / 12
        val white = 0xFFFFFFFF.toInt()
        val side = raster.width
        for (i in 0 until margin) {
            for (j in 0 until side) {
                assertEquals(white, raster.pixels[i * side + j])                  // top
                assertEquals(white, raster.pixels[(side - 1 - i) * side + j])     // bottom
                assertEquals(white, raster.pixels[j * side + i])                  // left
                assertEquals(white, raster.pixels[j * side + side - 1 - i])       // right
            }
        }
    }

    @Test
    fun `it survives being shrunk, blurred and made noisy`() {
        // Worse than what WhatsApp does to an image of this size.
        val raster = QrImage.render(QrCodec.payload("gmail", code))
        val damaged = noise(blur(scale(Img(raster), 0.4)), amplitude = 50, seed = 1)

        assertEquals(QrCodec.Parsed("gmail", code), QrImage.cards(damaged.decode()).single())
    }

    @Test
    fun `it is found inside a larger noisy picture`() {
        // A screenshot of a chat or a photo of a screen: the QR is a fraction of
        // the image and the rest is clutter.
        val qr = scale(Img(QrImage.render(QrCodec.payload("trabajo", code))), 0.45)
        val random = Random(7)
        val canvas = Img(1600, 1200, IntArray(1600 * 1200) { grey(90 + random.nextInt(60)) })
        paste(qr, canvas, 700, 400)

        assertEquals("trabajo", QrImage.cards(canvas.decode()).single().label)
    }

    @Test
    fun `several cards in one image are all found`() {
        val a = Img(QrImage.render(QrCodec.payload("uno", code), 500))
        val b = Img(QrImage.render(QrCodec.payload("dos", code.reversed()), 500))
        val canvas = Img(a.w + b.w, maxOf(a.h, b.h), IntArray((a.w + b.w) * maxOf(a.h, b.h)) { grey(255) })
        paste(a, canvas, 0, 0)
        paste(b, canvas, a.w, 0)

        val labels = QrImage.cards(canvas.decode()).map { it.label }.toSet()
        assertEquals(setOf("uno", "dos"), labels)
    }

    @Test
    fun `an image without a QR gives nothing`() {
        val blank = IntArray(400 * 300) { grey(238) }
        assertTrue(QrImage.decode(blank, 400, 300).isEmpty())
    }

    @Test
    fun `a foreign QR is read but is not a card`() {
        val raster = QrImage.render("https://example.com")
        val texts = QrImage.decode(raster.pixels, raster.width, raster.height)

        assertEquals(listOf("https://example.com"), texts)
        assertTrue(QrImage.cards(texts).isEmpty())
    }

    @Test
    fun `encrypt, export as image, read it back and decrypt`() {
        val master = "a test master password"
        val password = PasswordGenerator.generate(20)
        val encrypted = Base32.normalize(SecretCodec.encrypt(password, master))

        val raster = QrImage.render(QrCodec.payload("Gmail", encrypted))
        val texts = noise(scale(Img(raster), 0.6), amplitude = 30, seed = 2).decode()

        // What travels in the image is the encrypted code, not the password.
        assertFalse(texts.single().contains(password))

        val card = QrImage.cards(texts).single()
        assertEquals(SecretCodec.DecryptResult.Success(password), SecretCodec.decrypt(card.code, master))
    }

    // --- Minimal greyscale image tools ---------------------------------------

    private class Img(val w: Int, val h: Int, val px: IntArray) {
        constructor(r: QrImage.Raster) : this(r.width, r.height, r.pixels.copyOf())

        fun lum(x: Int, y: Int) = px[y * w + x] and 0xFF
        fun decode() = QrImage.decode(px, w, h)
    }

    private fun grey(v: Int): Int {
        val c = v.coerceIn(0, 255)
        return (0xFF shl 24) or (c shl 16) or (c shl 8) or c
    }

    /** Bilinear resampling, as image viewers and messengers do. */
    private fun scale(src: Img, factor: Double): Img {
        val w = (src.w * factor).toInt()
        val h = (src.h * factor).toInt()
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val sy = ((y + 0.5) / factor - 0.5).coerceIn(0.0, src.h - 1.0)
            val y0 = floor(sy).toInt()
            val y1 = minOf(y0 + 1, src.h - 1)
            val fy = sy - y0
            for (x in 0 until w) {
                val sx = ((x + 0.5) / factor - 0.5).coerceIn(0.0, src.w - 1.0)
                val x0 = floor(sx).toInt()
                val x1 = minOf(x0 + 1, src.w - 1)
                val fx = sx - x0
                val top = src.lum(x0, y0) * (1 - fx) + src.lum(x1, y0) * fx
                val bottom = src.lum(x0, y1) * (1 - fx) + src.lum(x1, y1) * fx
                out[y * w + x] = grey((top * (1 - fy) + bottom * fy).roundToInt())
            }
        }
        return Img(w, h, out)
    }

    /** 3×3 box blur: soft edges, like a heavily compressed JPEG. */
    private fun blur(src: Img): Img {
        val out = IntArray(src.w * src.h)
        for (y in 0 until src.h) {
            for (x in 0 until src.w) {
                var sum = 0
                var n = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val xx = x + dx
                    val yy = y + dy
                    if (xx in 0 until src.w && yy in 0 until src.h) {
                        sum += src.lum(xx, yy); n++
                    }
                }
                out[y * src.w + x] = grey(sum / n)
            }
        }
        return Img(src.w, src.h, out)
    }

    private fun noise(src: Img, amplitude: Int, seed: Long): Img {
        val random = Random(seed)
        val out = IntArray(src.w * src.h) { i ->
            grey((src.px[i] and 0xFF) + random.nextInt(2 * amplitude + 1) - amplitude)
        }
        return Img(src.w, src.h, out)
    }

    private fun paste(src: Img, dst: Img, left: Int, top: Int) {
        for (y in 0 until src.h) {
            System.arraycopy(src.px, y * src.w, dst.px, (top + y) * dst.w + left, src.w)
        }
    }
}
