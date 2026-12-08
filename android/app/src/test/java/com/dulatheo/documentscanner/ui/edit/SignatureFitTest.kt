package com.dulatheo.documentscanner.ui.edit

import com.dulatheo.documentscanner.data.model.SigPoint
import com.dulatheo.documentscanner.data.model.SignatureStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Strokes drawn anywhere on the (screen-sized) pad must end up inside the
 * fixed signature canvas the placement box and exporter replay them in. */
class SignatureFitTest {
    @Test
    fun strokesFarFromOriginFitInsideCanvas() {
        val strokes = listOf(
            SignatureStroke(listOf(SigPoint(250f, 1700f), SigPoint(450f, 1500f)), "#171614", 5f),
            SignatureStroke(listOf(SigPoint(600f, 1750f), SigPoint(850f, 1550f)), "#171614", 5f),
        )
        val fitted = fitStrokesToSignatureCanvas(strokes)
        val pts = fitted.flatMap { it.points }
        assertTrue(pts.all { it.x in 0f..SIGNATURE_CANVAS_WIDTH && it.y in 0f..SIGNATURE_CANVAS_HEIGHT })
        // Uniform scale: the height-limited ink fills the canvas height
        // (minus the half-stroke padding) and is centered horizontally.
        val minX = pts.minOf { it.x }
        val maxX = pts.maxOf { it.x }
        assertEquals(SIGNATURE_CANVAS_WIDTH / 2f, (minX + maxX) / 2f, 0.5f)
        assertTrue(fitted.all { it.widthPx > 0f })
    }

    @Test
    fun emptyStrokesUnchanged() {
        assertEquals(emptyList<SignatureStroke>(), fitStrokesToSignatureCanvas(emptyList()))
    }
}
