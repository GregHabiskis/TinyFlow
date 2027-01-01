// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test

class ModelIntegrityTest {
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    @Test fun verifiedInstallDetectsDamageAndPreservesOtherFiles() {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            val pack = Pack(root, Language.EN)
            val archive = File(root, "model.gz")
            GZIPOutputStream(archive.outputStream()).use { it.write("valid".toByteArray()) }
            val compressedHash = hash(archive.readBytes())
            val expected = compressedHash.joinToString("") { "%02x".format(it) }
            for (file in listOf(pack.asr, pack.vad, pack.para)) {
                Models.unpack(archive, File(root, file.name + ".part"), file, compressedHash, expected)
            }
            Models.verifyInstalled(pack)
            pack.asr.writeText("damaged")
            val before = Models.invalidation.value
            try {
                Models.verifyInstalled(pack)
                fail("damage must fail verification")
            } catch (_: IOException) { }
            assertFalse(pack.asr.exists())
            assertTrue(pack.vad.exists())
            assertTrue(pack.para.exists())
            assertEquals(before + 1, Models.invalidation.value)
        } finally { root.deleteRecursively() }
    }

    @Test fun legacyRepairIsExplicitAndBadArchiveDoesNotReplaceDestination() {
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            val pack = Pack(root, Language.EN)
            listOf(pack.asr, pack.vad, pack.para).forEach { it.writeText("legacy") }
            Models.verifyInstalled(pack)
            assertTrue(pack.needsRepairOption)
            assertFalse(needsDownload(pack.asr, false))
            assertTrue(needsDownload(pack.asr, true))
            val archive = File(root, "bad.gz").apply { writeText("bad") }
            try {
                Models.unpack(archive, File(root, "out"), pack.asr, hash(archive.readBytes()), "wrong")
                fail("checksum must fail")
            } catch (_: IOException) { }
            assertEquals("legacy", pack.asr.readText())
            assertTrue(pack.ready)
            assertTrue(pack.needsRepairOption)
            assertTrue(needsDownload(pack.asr, true))
        } finally { root.deleteRecursively() }
    }
}
