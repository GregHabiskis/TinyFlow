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
    val needsRepairOption get() = listOf(asr, vad, para).any {
        it.isFile && it.length() > 0 && !File(it.parentFile, it.name + ".sha256").exists()
    }
}

internal data class Download(
    val language: Language,
    val percent: Int,
    val error: String? = null,
    val repairLegacy: Boolean = false,
    val autoDetect: Boolean = false
)

internal object Models {
    private const val REV = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
    val vad = ModelFile("silero_vad.onnx", 1936861, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13")
    val para = ModelFile("tinypar.tpar", 714826, "cc84c450dd4e4fd84932e09f1e4154cced22ce2026a2e949d26ceeca072a4d50")
    val lid = ModelFile("tinylid.bin", 3877996, "40237963d6012b31ac8a62a3efe887f0a1a1a07ed6dd99bf0b3e48b739029876")
    val current = MutableStateFlow<Language?>(null)
    val currentAuto = MutableStateFlow(false)
    val download = MutableStateFlow<Download?>(null)
    // Incremented whenever an installed file or auto-detect configuration changes.
    val invalidation = MutableStateFlow(0L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val installLock = Any()
    private val verified = mutableMapOf<String, List<Long>>()

    private fun prefs(context: Context) = context.getSharedPreferences("models", Context.MODE_PRIVATE)

    private fun root(context: Context) = File(context.noBackupFilesDir, "models/$REV")

    fun selected(context: Context): Language {
        val code = prefs(context).getString("language", "en")
        return Language.entries.firstOrNull { it.code == code } ?: Language.EN
    }

    fun refresh(context: Context) {
        current.value = selected(context)
        currentAuto.value = prefs(context).getBoolean("auto", false)
    }

    fun isAuto(context: Context): Boolean = prefs(context).getBoolean("auto", false)

    fun lidFile(context: Context): File = File(root(context), lid.name)

    fun lidReady(context: Context): Boolean {
        val file = lidFile(context)
        return file.isFile && file.length() > 0L
    }

    /** True when the app has a usable offline language path (fixed or auto-detect). */
    fun isReady(context: Context): Boolean =
        if (isAuto(context)) autoLanguages(context).isNotEmpty() else pack(context).ready

    fun select(context: Context, language: Language) {
        val p = prefs(context)
        val previous = selected(context)
        val choices = choices(context).toMutableList()
        if (p.contains("language") && pack(context, previous).ready &&
            choices.none { it.shortCode == previous.shortCode }) choices.add(previous)
        val index = choices.indexOfFirst { it.shortCode == language.shortCode }
        if (index < 0) choices.add(language) else choices[index] = language
        val autoSet = (p.getStringSet("auto_languages", emptySet()) ?: emptySet()).toMutableSet()
        if (pack(context, previous).ready) autoSet.add(previous.code)
        if (pack(context, language).ready) autoSet.add(language.code)
        p.edit {
            putString("language", language.code)
            putBoolean("auto", false)
            putString("choices", choices.joinToString(",") { it.code })
            putStringSet("auto_languages", autoSet)
        }
        current.value = language
        currentAuto.value = false
        download.value = null
        invalidation.value = invalidation.value + 1
    }

    /** Explicitly added auto-detect languages whose packs are installed. */
    fun autoSet(context: Context): List<Language> {
        val set = prefs(context).getStringSet("auto_languages", emptySet()) ?: emptySet()
        val stored = Language.entries.filter { it.code in set && pack(context, it).ready }
        if (stored.isNotEmpty() || prefs(context).contains("auto_languages")) return stored
        return choices(context).filter { pack(context, it).ready }
    }

    /** Explicitly chosen ready languages available to toggle in Auto-detect. */
    fun installedChoices(context: Context): List<Language> =
        (autoSet(context) + choices(context).filter { pack(context, it).ready }).distinct()

    /** Languages available to automatic detection, falling back to the selected ready pack. */
    fun autoLanguages(context: Context): List<Language> {
        val ready = autoSet(context)
        if (ready.isNotEmpty()) return ready
        val fallback = selected(context)
        return if (pack(context, fallback).ready) listOf(fallback) else emptyList()
    }

    /** True when at least two acoustically distinct ready languages are configured for TinyLID. */
    fun canAuto(context: Context): Boolean =
        autoSet(context).map { it.lidKey }.distinct().size >= 2

    fun setAuto(context: Context, on: Boolean) {
        val p = prefs(context)
        val readyAuto = autoSet(context)
        val effective = on && readyAuto.map { it.lidKey }.distinct().size >= 2 && lidReady(context)
        if (effective) {
            val currentLanguage = selected(context)
            if (!pack(context, currentLanguage).ready) {
                val replacement = readyAuto.first()
                p.edit { putString("language", replacement.code) }
                current.value = replacement
            }
            download.value = null
        }
        p.edit {
            putBoolean("auto", effective)
            if (!p.contains("auto_languages") && readyAuto.isNotEmpty()) {
                putStringSet("auto_languages", readyAuto.map { it.code }.toSet())
            }
        }
        currentAuto.value = effective
        invalidation.value = invalidation.value + 1
    }

    fun setAutoLanguage(context: Context, language: Language, on: Boolean) {
        val p = prefs(context)
        val set = autoSet(context).map { it.code }.toMutableSet()
        if (on) set.add(language.code) else set.remove(language.code)
        val distinct = Language.entries.filter { it.code in set && pack(context, it).ready }
            .map { it.lidKey }.distinct().size
        p.edit {
            putStringSet("auto_languages", set)
            if (distinct < 2 && isAuto(context)) putBoolean("auto", false)
        }
        if (distinct < 2) currentAuto.value = false
        invalidation.value = invalidation.value + 1
    }

    private fun choices(context: Context): List<Language> {
        val p = prefs(context)
        val codes = p.getString("choices", null)
        if (codes == null) {
            if (!p.contains("language")) return emptyList()
            // Legacy preferences did not record choices. Preserve the exact active variant,
            // and infer at most one default language per other installed model.
            val active = selected(context)
            val inferred = legacyChoices(active, Language.entries.filter { pack(context, it).ready })
            p.edit { putString("choices", inferred.joinToString(",") { it.code }) }
            return inferred
        }
        return codes.split(',').mapNotNull { code -> Language.entries.find { it.code == code } }
    }

    fun canCycle(context: Context, active: Language): Boolean {
        if (download.value?.let { it.error == null } == true) return false
        if (isAuto(context) && lidReady(context)) {
            return autoLanguages(context).distinctBy { it.lidKey }.size >= 2
        }
        return choices(context).let { chosen ->
            nextLanguage(active, chosen, chosen.filter { pack(context, it).ready }) != null
        }
    }

    fun cycle(context: Context, active: Language): Language? {
        if (download.value?.let { it.error == null } == true) return null
        val chosen = choices(context)
        val next = nextLanguage(active, chosen, chosen.filter { pack(context, it).ready }) ?: return null
        if (!pack(context, next).ready) return null
        prefs(context).edit { putString("language", next.code) }
        current.value = next
        return next
    }

    fun pack(context: Context, language: Language = selected(context)) =
        Pack(root(context), language)

    /** Call on a worker thread before loading a decoder. Legacy files have no metadata
     * and are left intact; use download's repairLegacy option to replace them. */
    @Synchronized
    fun verifyInstalled(pack: Pack) = verifyFiles(pack.root, listOf(vad, para, pack.language.model))

    /** Call on a worker thread before loading TinyLID. */
    @Synchronized
    fun verifyLid(context: Context) = verifyFiles(root(context), listOf(vad, lid))

    @Synchronized
    private fun verifyFiles(root: File, parts: List<ModelFile>) {
        var valid = true
        for (part in parts) {
            val file = File(root, part.name)
            val metadata = metadata(file)
            if (!file.isFile || file.length() == 0L) {
                valid = false
            } else if (metadata.exists()) {
                val stamp = listOf(file.length(), file.lastModified(), metadata.length(), metadata.lastModified())
                if (verified[file.absolutePath] != stamp) {
                    val expected = try { metadata.readText().trim() } catch (_: IOException) { "" }
                    val actual = try { digest(file) } catch (_: IOException) { "" }
                    if (!expected.matches(Regex("[0-9a-f]{64}")) || expected != actual) {
                        invalidate(file)
                        valid = false
                    } else {
                        verified[file.absolutePath] = stamp
                    }
                }
            }
        }
        if (!valid) throw IOException("Installed model is missing or damaged")
    }

    private fun metadata(file: File) = File(file.parentFile, file.name + ".sha256")

    private fun invalidate(file: File) {
        verified.remove(file.absolutePath)
        if (!file.delete() && file.exists()) throw IOException("Cannot invalidate model")
        metadata(file).delete()
        invalidation.value = invalidation.value + 1
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    fun download(context: Context, pack: Pack, repairLegacy: Boolean = false) {
        val app = context.applicationContext
        if (download.value?.let { it.error == null } == true) return
        val initial = Download(pack.language, 0, repairLegacy = repairLegacy)
        download.value = initial
        scope.launch {
            try {
                install(pack, repairLegacy) { download.value = initial.copy(percent = it) }
                withContext(Dispatchers.Main) {
                    select(app, pack.language)
                }
            } catch (e: IOException) {
                download.value = initial.copy(error = "Download failed. Check your connection and available space, then retry.")
            }
        }
    }

    /** Downloads TinyLID on demand (pinned SHA-256) and enables Auto-detect once ready. */
    fun downloadAuto(context: Context) {
        val app = context.applicationContext
        if (!canAuto(app)) return
        if (lidReady(app)) {
            setAuto(app, true)
            return
        }
        if (download.value?.let { it.error == null } == true) return
        val initial = Download(selected(app), 0, autoDetect = true)
        download.value = initial
        scope.launch {
            try {
                installFiles(root(app), listOf(vad, lid), false) { download.value = initial.copy(percent = it) }
                withContext(Dispatchers.Main) {
                    setAuto(app, true)
                }
            } catch (e: IOException) {
                download.value = initial.copy(error = "Download failed. Check your connection and available space, then retry.")
            }
        }
    }

    fun install(pack: Pack, repairLegacy: Boolean = false, progress: (Int) -> Unit = {}) =
        installFiles(pack.root, listOf(vad, para, pack.language.model), repairLegacy, progress)

    private fun installFiles(root: File, parts: List<ModelFile>, repairLegacy: Boolean,
                             progress: (Int) -> Unit = {}) = synchronized(installLock) {
        root.mkdirs()
        val missing = parts.filter {
            val file = File(root, it.name)
            needsDownload(file, repairLegacy)
        }
        val total = missing.sumOf { it.bytes }
        var done = 0L
        for (part in missing) {
            val archive = File(root, part.name + ".gz.part")
            val output = File(root, part.name + ".part")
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
                unpack(archive, output, File(root, part.name), hash.digest(), part.sha256)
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
        if (output.length() == 0L) throw IOException("Cannot install model")
        publish(output, destination, digest(output))
    }

    @Synchronized
    private fun publish(output: File, destination: File, outputDigest: String) {
        val meta = metadata(destination)
        val tempMeta = File(meta.parentFile, meta.name + ".part")
        try {
            tempMeta.writeText(outputDigest)
            // Remove stale metadata before publishing; an interrupted install is treated as legacy.
            if (meta.exists() && !meta.delete()) throw IOException("Cannot replace model metadata")
            if (!output.renameTo(destination)) throw IOException("Cannot install model")
            if (!tempMeta.renameTo(meta)) throw IOException("Cannot install model metadata")
            verified.remove(destination.absolutePath)
        } finally {
            tempMeta.delete()
        }
    }
}

internal fun legacyChoices(active: Language, ready: List<Language>): List<Language> =
    listOf(active) + ready.filter { it.model != active.model }.distinctBy { it.model }

internal fun needsDownload(file: File, repairLegacy: Boolean): Boolean =
    !file.isFile || file.length() == 0L ||
        (repairLegacy && !File(file.parentFile, file.name + ".sha256").exists())
