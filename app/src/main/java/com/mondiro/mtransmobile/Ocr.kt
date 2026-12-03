package com.mondiro.mtransmobile

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await

/** A piece of text in one language. [lines] helps size the translation; [vertical] = written top to bottom. */
data class OcrBlock(
    val text: String,
    val box: Rect,
    val lang: Lang = Lang.EN,
    val lines: Int = 1,
    val vertical: Boolean = false,
)

data class OcrResult(val blocks: List<OcrBlock>, val lang: Lang)

/** On-device text recognition (Latin + Chinese) and language detection. */
object Ocr {
    private val latin by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    /** Reads Chinese and Latin text; also used for live camera frames. */
    val chinese by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    private val langId by lazy { LanguageIdentification.getClient() }

    private fun cjkRatio(s: String): Float {
        val letters = s.count { it.isLetter() }
        if (letters == 0) return 0f
        val cjk = s.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        return cjk.toFloat() / letters
    }

    suspend fun read(bitmap: Bitmap): OcrResult = coroutineScope {
        val image = InputImage.fromBitmap(bitmap, 0)
        val a = async { latin.process(image).await() }
        val b = async { chinese.process(image).await() }
        val la = a.await()
        val zh = b.await()
        // The Chinese model also reads Latin letters, but the Latin model is better at accents.
        val useChinese = cjkRatio(zh.text) > 0.2f
        val src = if (useChinese) zh else la
        val blocks = blocksOf(src)
        val all = blocks.joinToString("\n") { it.text }
        val lang = when {
            useChinese -> Lang.ZH
            all.isBlank() -> Lang.EN
            else -> when (langId.identifyLanguage(all).await()) {
                "vi" -> Lang.VI
                "zh", "zh-Latn" -> Lang.ZH
                else -> Lang.EN
            }
        }
        OcrResult(blocks, lang)
    }

    private val VI_CHARS = Regex("[ăâđêôơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]", RegexOption.IGNORE_CASE)

    /** Instant guess for live frames: Chinese characters, Vietnamese letters, otherwise English. */
    fun quickLang(text: String): Lang = when {
        cjkRatio(text) > 0.2f -> Lang.ZH
        VI_CHARS.containsMatchIn(text) -> Lang.VI
        else -> Lang.EN
    }

    /** Split recognised text into pieces of a single language: a block that mixes Chinese and
     *  English lines (bilingual signs) becomes one piece per run of same-language lines. */
    fun blocksOf(text: Text): List<OcrBlock> {
        val out = mutableListOf<OcrBlock>()
        for (blk in text.textBlocks) {
            var run = mutableListOf<Text.Line>()
            var runLang: Lang? = null
            fun flush() {
                val lang = runLang ?: return
                val boxes = run.mapNotNull { it.boundingBox }
                if (boxes.isEmpty()) return
                val box = Rect(boxes[0]).apply { boxes.drop(1).forEach { union(it) } }
                val joined = run.joinToString(if (lang == Lang.ZH) "" else " ") { it.text }.trim()
                // Chinese written top to bottom: a tall, narrow piece.
                val vertical = lang == Lang.ZH && box.height() > box.width() * 1.8f
                if (joined.isNotEmpty()) out += OcrBlock(joined, box, lang, run.size, vertical)
            }
            for (line in blk.lines) {
                val l = quickLang(line.text)
                if (runLang != null && l != runLang) {
                    flush()
                    run = mutableListOf()
                }
                runLang = l
                run += line
            }
            flush()
        }
        return out
    }

    suspend fun detect(text: String): Lang? {
        if (cjkRatio(text) > 0.2f) return Lang.ZH
        return when (langId.identifyLanguage(text).await()) {
            "vi" -> Lang.VI
            "en" -> Lang.EN
            "zh", "zh-Latn" -> Lang.ZH
            else -> null
        }
    }
}
