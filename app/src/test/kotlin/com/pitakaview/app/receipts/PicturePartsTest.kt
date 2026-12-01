package com.pitakaview.app.receipts

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * How a screenshot is cut for reading (Pictures.parts): a short screen whole, a tall one in overlapping parts that
 * cover it from top to bottom at a phone screen's width, so nothing is squeezed out of reach.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicturePartsTest {
    /** A white screen with a red band at the very top and a blue band at the very bottom. */
    private fun screen(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            drawRect(0f, 0f, width.toFloat(), 40f, Paint().apply { color = Color.RED })
            drawRect(0f, height - 40f, width.toFloat(), height.toFloat(), Paint().apply { color = Color.BLUE })
        }
        return ByteArrayOutputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
    }

    private fun decode(bytes: ByteArray) = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)!!

    private fun isRed(c: Int) = Color.red(c) > 200 && Color.green(c) < 60 && Color.blue(c) < 60
    private fun isBlue(c: Int) = Color.blue(c) > 200 && Color.red(c) < 60 && Color.green(c) < 60

    @Test
    fun aShortScreenIsReadWhole() {
        val parts = Pictures.parts(screen(1080, 1300))!!
        assertEquals(1, parts.size)
        val only = decode(parts.single())
        assertEquals(1080, only.width)
        assertEquals(1300, only.height)
    }

    @Test
    fun theOwnersPhoneScreenIsReadInTwoOverlappingPartsAtReadingWidth() {
        // The owner's phone: 1268 x 2756.
        val parts = Pictures.parts(screen(1268, 2756))!!.map(::decode)
        assertEquals(2, parts.size)
        assertTrue(parts.all { it.width == Pictures.READ_WIDTH })
        assertTrue("the top of the screen is in the first part", isRed(parts.first().getPixel(500, 10)))
        assertTrue("the bottom of the screen is in the last part", isBlue(parts.last().getPixel(500, parts.last().height - 10)))
        assertEquals("every part has the same shape, the last one ending at the bottom", 1, parts.map { it.height }.distinct().size)
        // Together they are taller than the screen read at that width (2347 px): they overlap.
        assertTrue(parts.sumOf { it.height } > 2347)
    }

    @Test
    fun aVeryLongScrollingScreenshotIsReadInAtMostFourTallerParts() {
        val parts = Pictures.parts(screen(1080, 8000))!!.map(::decode)
        assertEquals(Pictures.MAX_PARTS, parts.size)
        assertTrue(isRed(parts.first().getPixel(500, 10)))
        assertTrue(isBlue(parts.last().getPixel(500, parts.last().height - 10)))
        assertEquals(1, parts.map { it.height }.distinct().size)
        // No gap: each part starts before the one above ends (each is taller than a quarter of the screen).
        assertTrue(parts.all { it.height > 8000 / 4 })
    }

    @Test
    fun somethingThatIsNotAPictureGivesNothing() {
        assertNull(Pictures.parts("not a picture".toByteArray()))
    }
}
