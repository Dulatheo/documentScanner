package com.dulatheo.documentscanner.service

import android.content.Context
import android.graphics.Bitmap
import com.dulatheo.documentscanner.data.model.OcrLine
import com.dulatheo.documentscanner.data.model.OcrWord
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device Tesseract OCR for scripts ML Kit has no model for (Cyrillic,
 * Arabic). Uses the bundled tessdata_fast models in assets/tessdata, each
 * paired with `eng` so Latin words, numbers and codes inside the document
 * still read correctly.
 *
 * One [TessBaseAPI] is shared app-wide: it isn't thread-safe and loading
 * models costs a few hundred ms, so calls are serialized behind a mutex and
 * the instance is kept (re-initialised only if the script changes).
 */
internal object TesseractOcr {
    /** A Tesseract language set; each model must exist in assets/tessdata. */
    enum class Script(val models: List<String>) {
        CYRILLIC(listOf("rus", "eng")),
        ARABIC(listOf("ara", "eng")),
        ;

        val languages: String get() = models.joinToString("+")
    }

    @Volatile
    private var appContext: Context? = null
    private val mutex = Mutex()
    private var api: TessBaseAPI? = null
    private var apiScript: Script? = null

    /** Called once from `Application.onCreate`; cheap, models load lazily. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    suspend fun recognize(bitmap: Bitmap, script: Script): OcrService.Result = withContext(Dispatchers.Default) {
        mutex.withLock {
            val tess = api?.takeIf { apiScript == script } ?: run {
                api?.recycle()
                api = null
                createApi(script).also { api = it; apiScript = script }
            }
            val w = bitmap.width.toFloat().coerceAtLeast(1f)
            val h = bitmap.height.toFloat().coerceAtLeast(1f)
            // Tesseract wants ARGB_8888; ML Kit-produced or decoded bitmaps
            // can be RGB_565 / HARDWARE.
            val input = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
            else bitmap.copy(Bitmap.Config.ARGB_8888, false)
            try {
                tess.setImage(input)
                val fullText = tess.utF8Text.orEmpty().trim()
                OcrService.Result(fullText = fullText, lines = readLines(tess, w, h))
            } finally {
                tess.clear()
                if (input !== bitmap) input.recycle()
            }
        }
    }

    private fun readLines(tess: TessBaseAPI, w: Float, h: Float): List<OcrLine> {
        val iterator = tess.resultIterator ?: return emptyList()
        val lines = mutableListOf<OcrLine>()
        try {
            iterator.begin()
            var lineText: String? = null
            var lineBox: android.graphics.Rect? = null
            var words = mutableListOf<OcrWord>()

            fun flushLine() {
                val text = lineText?.trim().orEmpty()
                val box = lineBox
                if (text.isNotEmpty() && box != null) {
                    lines += OcrLine(
                        text = text,
                        left = box.left / w,
                        top = box.top / h,
                        right = box.right / w,
                        bottom = box.bottom / h,
                        words = words,
                    )
                }
                lineText = null
                lineBox = null
                words = mutableListOf()
            }

            do {
                if (iterator.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)) {
                    flushLine()
                    lineText = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                    lineBox = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)
                }
                val wordText = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                val wordBox = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                if (!wordText.isNullOrEmpty() && wordBox != null) {
                    words += OcrWord(
                        text = wordText,
                        left = wordBox.left / w,
                        top = wordBox.top / h,
                        right = wordBox.right / w,
                        bottom = wordBox.bottom / h,
                    )
                }
            } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
            flushLine()
        } finally {
            iterator.delete()
        }
        return lines
    }

    private fun createApi(script: Script): TessBaseAPI {
        val context = checkNotNull(appContext) { "TesseractOcr.init() was not called" }
        // Tesseract reads models from "<dataPath>/tessdata/<lang>.traineddata"
        // on disk, so copy them out of the APK once (re-copied if the size
        // changes, e.g. after an app update ships a newer model).
        val dataDir = File(context.filesDir, "tesseract")
        val tessdata = File(dataDir, "tessdata").apply { mkdirs() }
        for (model in script.models) {
            val target = File(tessdata, "$model.traineddata")
            val assetPath = "tessdata/$model.traineddata"
            val assetSize = context.assets.openFd(assetPath).use { it.length }
            if (!target.exists() || target.length() != assetSize) {
                val tmp = File(tessdata, "$model.traineddata.tmp")
                context.assets.open(assetPath).use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                check(tmp.renameTo(target)) { "Couldn't install $model.traineddata" }
            }
        }
        val tess = TessBaseAPI()
        check(tess.init(dataDir.absolutePath, script.languages, TessBaseAPI.OEM_LSTM_ONLY)) {
            "Tesseract failed to initialise"
        }
        tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
        return tess
    }
}
