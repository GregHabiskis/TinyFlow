// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal data class ModelFile(val name: String, val bytes: Long, val sha256: String)

internal data class Pack(val root: File, val language: Language) {
    val asr = File(root, language.model.name)
    val vad = File(root, Models.vad.name)
    val para = File(root, Models.para.name)
    val ready get() = listOf(asr, vad, para).all { it.isFile && it.length() > 0 }
}

internal data class Download(val language: Language, val percent: Int, val error: String? = null)

internal object Models {
    private const val REV = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
    val vad = ModelFile("silero_vad.onnx", 1936861, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13")
    val para = ModelFile("tinypar.tpar", 714826, "cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50")
    val current = MutableStateFlow<Language?>(null)
    val download = MutableStateFlow<Download?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun selected(context: Context): Language {
        val code = context.getSharedPreferences("models", Context.MODE_PRIVATE).getString("language", "en")
        return Language.entries.firstOrNull { it.code == code } ?: Language.EN
    }

    fun select(context: Context, language: Language) {
        val prefs = context.getSharedPreferences("models", Context.MODE_PRIVATE)
        val previous = selected(context)
        val choices = choices(context).toMutableList()
        if (pack(context, previous).ready && choices.none { it.shortCode == previous.shortCode }) choices.add(previous)
        val index = choices.indexOfFirst { it.shortCode == language.shortCode }
        if (index < 0) choices.add(language) else choices[index] = language
        prefs.edit {
            putString("language", language.code)
            putString("choices", choices.joinToString(",") { it.code })
        }
        current.value = language
        download.value = null
    }

    private fun choices(context: Context): List<Language> {
        val codes = context.getSharedPreferences("models", Context.MODE_PRIVATE)
            .getString("choices", null) ?: return emptyList()
        return codes.split(',').mapNotNull { code -> Language.entries.find { it.code == code } }
    }

    fun cycle(context: Context, active: Language): Language? {
        if (download.value?.let { it.error == null } == true) return null
        val root = pack(context, active).root
        val files = root.list()?.toSet() ?: return null
        val ready = Language.entries.filter { it.model.name in files }
        val next = nextLanguage(active, choices(context), ready) ?: return null
        if (!pack(context, next).ready) return null
        context.getSharedPreferences("models", Context.MODE_PRIVATE).edit { putString("language", next.code) }
        current.value = next
        return next
    }

    fun pack(context: Context, language: Language = selected(context)) =
        Pack(File(context.noBackupFilesDir, "models/$REV"), language)

    fun download(context: Context, pack: Pack) {
        val app = context.applicationContext
        if (download.value?.let { it.error == null } == true) return
        val initial = Download(pack.language, 0)
        download.value = initial
        scope.launch {
            try {
                install(pack) { download.value = initial.copy(percent = it) }
                withContext(Dispatchers.Main) {
                    select(app, pack.language)
                }
            } catch (e: IOException) {
                download.value = initial.copy(error = "Download failed. Check your connection and available space, then retry.")
            }
        }
    }

    @Synchronized
    fun install(pack: Pack, progress: (Int) -> Unit = {}) {
        pack.root.mkdirs()
        val missing = listOf(vad, para, pack.language.model).filter { File(pack.root, it.name).length() == 0L }
        val total = missing.sumOf { it.bytes }
        var done = 0L
        for (part in missing) {
            val archive = File(pack.root, part.name + ".gz.part")
            val output = File(pack.root, part.name + ".part")
            try {
                val url = URL("https://huggingface.co/TelegramMessenger/TinyASR/resolve/$REV/models/${part.name}.gz")
                val http = url.openConnection() as HttpsURLConnection
                val hash = MessageDigest.getInstance("SHA-256")
                try {
                    http.connectTimeout = 20_000
                    http.readTimeout = 45_000
                    http.setRequestProperty("Accept-Encoding", "identity")
                    if (http.responseCode != 200) throw IOException("Model HTTP ${http.responseCode}")
                    DigestInputStream(http.inputStream.buffered(), hash).use { source ->
                        archive.outputStream().buffered().use { out ->
                            val buf = ByteArray(65536)
                            var read = 0L
                            while (true) {
                                val n = source.read(buf)
                                if (n < 0) break
                                read += n
                                if (read > part.bytes) throw IOException("Unexpected download size")
                                out.write(buf, 0, n)
                                progress(((done + read) * 99 / total).toInt())
                            }
                            if (read != part.bytes) throw IOException("Incomplete download")
                        }
                    }
                } finally {
                    http.disconnect()
                }
                unpack(archive, output, File(pack.root, part.name), hash.digest(), part.sha256)
                done += part.bytes
            } finally {
                archive.delete()
                output.delete()
            }
        }
        progress(100)
    }

    internal fun unpack(archive: File, output: File, destination: File, digest: ByteArray, expected: String) {
        if (digest.joinToString("") { "%02x".format(it) } != expected) throw IOException("Model checksum mismatch")
        archive.inputStream().buffered().use { compressed ->
            GZIPInputStream(compressed).use { gzip ->
                output.outputStream().buffered().use { gzip.copyTo(it, 65536) }
            }
        }
        if (output.length() == 0L || !output.renameTo(destination)) throw IOException("Cannot install model")
    }
}
