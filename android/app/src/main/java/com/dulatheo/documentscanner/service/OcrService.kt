package com.dulatheo.documentscanner.service

import android.graphics.Bitmap
import com.dulatheo.documentscanner.data.model.OcrLine
import com.dulatheo.documentscanner.data.model.OcrWord
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device text recognition via ML Kit Text Recognition v2 (bundled
 * models, runs fully offline). The script model follows the user's
 * language: Chinese for `zh`, Devanagari for Hindi / Marathi / Nepali,
 * Latin otherwise. The Chinese and Devanagari models also read Latin text,
 * so mixed documents still work. ML Kit has no Cyrillic or Arabic model,
 * so those users go through [TesseractOcr] (rus + eng / ara + eng) instead.
 */
class OcrService(private val locale: Locale = Locale.getDefault()) {

    private val tesseractScript: TesseractOcr.Script?
        get() = when (locale.language) {
            in CYRILLIC_LANGUAGES -> TesseractOcr.Script.CYRILLIC
            in ARABIC_SCRIPT_LANGUAGES -> TesseractOcr.Script.ARABIC
            else -> null
        }

    private val recognizer: TextRecognizer by lazy {
        when (locale.language) {
            "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            "hi", "mr", "ne" -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
            else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
    }

    data class Result(val fullText: String, val lines: List<OcrLine>)

    /** Recognizes text in [bitmap] and returns the full text plus per-line
     * regions normalized to the bitmap's dimensions (0f..1f), suitable for
     * both "Copy text" and the tap-to-highlight tool. */
    suspend fun recognize(bitmap: Bitmap): Result =
        tesseractScript?.let { TesseractOcr.recognize(bitmap, it) } ?: recognizeWithMlKit(bitmap)

    private suspend fun recognizeWithMlKit(bitmap: Bitmap): Result = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        val w = bitmap.width.toFloat().coerceAtLeast(1f)
        val h = bitmap.height.toFloat().coerceAtLeast(1f)

        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                val lines = mutableListOf<OcrLine>()
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val box = line.boundingBox ?: continue
                        // Word-level boxes, used only for DOCX table
                        // detection (DESIGN_SPEC §5/§9) — ML Kit already
                        // returns these per line via `elements`, just not
                        // previously read.
                        val words = line.elements.mapNotNull { element ->
                            val elementBox = element.boundingBox ?: return@mapNotNull null
                            OcrWord(
                                text = element.text,
                                left = elementBox.left / w,
                                top = elementBox.top / h,
                                right = elementBox.right / w,
                                bottom = elementBox.bottom / h,
                            )
                        }
                        lines += OcrLine(
                            text = line.text,
                            left = box.left / w,
                            top = box.top / h,
                            right = box.right / w,
                            bottom = box.bottom / h,
                            words = words,
                        )
                    }
                }
                val fullText = if (lines.isNotEmpty()) DocxLineLayout.readingOrderText(lines) else visionText.text
                cont.resume(Result(fullText = fullText, lines = lines))
            }
            .addOnFailureListener { e ->
                if (cont.isActive) cont.resumeWithException(e)
            }
    }

    private companion object {
        /** Languages whose documents are mostly Cyrillic. The bundled `rus`
         * model also covers Belarusian, Kazakh and Kyrgyz text reasonably
         * (minus a few letters unique to those alphabets). */
        val CYRILLIC_LANGUAGES = setOf("ru", "be", "kk", "ky", "uk", "bg", "sr", "mk", "tg", "mn")

        /** Arabic, plus languages written in Arabic script that the `ara`
         * model reads partially (Persian / Urdu add a few letters). */
        val ARABIC_SCRIPT_LANGUAGES = setOf("ar", "fa", "ur")
    }
}
