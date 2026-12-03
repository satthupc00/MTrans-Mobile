package com.mondiro.mtransmobile

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await

/** On-device translation with ML Kit (one ~30 MB pack per language). */
object OfflineTranslate {
    private val manager = RemoteModelManager.getInstance()

    suspend fun downloaded(): Set<Lang> {
        val models = manager.getDownloadedModels(TranslateRemoteModel::class.java).await()
        val codes = models.map { it.language }.toSet()
        return Lang.entries.filter { it == Lang.EN || it.mlkit in codes }.toSet()
    }

    suspend fun download(lang: Lang) {
        val model = TranslateRemoteModel.Builder(lang.mlkit).build()
        manager.download(model, DownloadConditions.Builder().build()).await()
    }

    suspend fun delete(lang: Lang) {
        if (lang == Lang.EN) return
        manager.deleteDownloadedModel(TranslateRemoteModel.Builder(lang.mlkit).build()).await()
    }

    /** Translate on the device. Downloads missing packs only when [mayDownload]. */
    suspend fun translate(text: String, from: Lang, to: Lang, mayDownload: Boolean): String {
        val have = downloaded()
        val missing = listOf(from, to).filter { it !in have }
        if (missing.isNotEmpty()) {
            if (!mayDownload) {
                throw TranslateException("Chưa tải gói offline ${missing.joinToString { it.label }} (vào Cài đặt để tải)")
            }
            missing.forEach { download(it) }
        }
        return translatorFor(from, to).translate(text).await()
    }

    private val translators = mutableMapOf<Pair<Lang, Lang>, com.google.mlkit.nl.translate.Translator>()

    /** Translators are kept open: live camera mode translates many short texts per second. */
    @Synchronized
    private fun translatorFor(from: Lang, to: Lang) = translators.getOrPut(from to to) {
        Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from.mlkit).setTargetLanguage(to.mlkit).build())
    }

    /** True when both packs are on the phone, so translating needs no network. */
    suspend fun ready(from: Lang, to: Lang): Boolean = downloaded().let { from in it && to in it }
}
