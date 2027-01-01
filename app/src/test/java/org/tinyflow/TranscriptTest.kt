// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class TranscriptTest {
    @Test fun longDictationSurvivesRepeatedPauses() {
        val text = Transcript()
        repeat(100) {
            text.accept("""[{"type":"commit","words":[{"text":"speech"}]},{"type":"eou"}]""")
        }
        assertEquals(List(100) { "speech" }.joinToString(" "), text.toString())
    }

    @Test fun partialAndPauseNeverInsert() {
        val text = Transcript()
        text.accept("""[{"type":"partial","open":[{"text":"wrong"}]},{"type":"eou"}]""")
        assertEquals("", text.toString())
    }

    @Test fun disabledCaptionsIgnoreGuessesAndKeepFinalWords() {
        val text = Transcript(captions = false)
        text.accept("""[{"type":"commit","words":[{"text":"done"}]},{"type":"partial","open":[{"text":"guess"}]}]""")
        assertEquals("done", text.preview())
        assertEquals("done", text.toString())
    }

    @Test fun partialPreviewShowsCommittedAndGuessSeparately() {
        val text = Transcript()
        text.accept("""[{"type":"partial","open":[{"text":"hel"}],"tail":[{"text":"lo","join":true}]}]""")
        assertEquals("hello", text.preview())
        assertEquals(0, text.committedLength())
        assertEquals("", text.toString())
        text.accept("""[{"type":"commit","words":[{"text":"Hello"}]}]""")
        assertEquals("Hello", text.preview())
        assertEquals(5, text.committedLength())
        text.accept("""[{"type":"partial","open":[],"tail":[{"text":"world"}]}]""")
        assertEquals("Hello world", text.preview())
        assertEquals(5, text.committedLength())
        assertEquals("Hello", text.toString())
        text.accept("""[{"type":"replace","words":[{"text":"Final."}]}]""")
        assertEquals("Final.", text.preview())
        assertEquals("Final.", text.toString())
    }

    @Test fun partialJoinFlagSuppressesSpaceForCjk() {
        val text = Transcript()
        text.accept("""[{"type":"commit","words":[{"text":"你好"}]}]""")
        text.accept("""[{"type":"partial","open":[],"tail":[{"text":"世界","join":true}]}]""")
        assertEquals("你好世界", text.preview())
    }

    @Test fun commitMatchingPartialTextStillAdvancesCommittedLength() {
        val text = Transcript()
        text.accept("""[{"type":"partial","open":[{"text":"Hello"}],"tail":[{"text":"world."}]}]""")
        assertEquals("Hello world.", text.preview())
        assertEquals(0, text.committedLength())
        text.accept("""[{"type":"commit","words":[{"text":"Hello"},{"text":"world."}]}]""")
        assertEquals("Hello world.", text.preview())
        assertEquals(12, text.committedLength())
    }

    @Test fun finalWordsKeepJoinsAndUnicode() {
        val text = Transcript()
        text.accept("""[{"type":"commit","words":[{"text":"Hello"},{"text":",","join":true}]}]""")
        text.accept("""[{"type":"commit","words":[{"text":"বাংলা!"},{"text":"नमस्ते।"}]}]""")
        assertEquals("Hello, বাংলা! नमस्ते।", text.toString())
    }

    @Test fun tinyParReplacesPreviousCommits() {
        val text = Transcript()
        text.accept("""[{"type":"commit","words":[{"text":"old"}]}]""")
        text.accept("""[{"type":"replace","words":[{"text":"First."},{"text":"\n\n","join":true},{"text":"Second."}]}]""")
        assertEquals("First.\n\nSecond.", text.toString())
    }

    @Test fun checksumFailureNeverPublishesAModel() {
        val dir = java.nio.file.Files.createTempDirectory("tinyflow").toFile()
        val archive = File(dir, "demo.gz")
        val tmp = File(dir, "demo.part")
        val dest = File(dir, "demo")
        try {
            GZIPOutputStream(archive.outputStream()).use { it.write("model".toByteArray()) }
            val hash = MessageDigest.getInstance("SHA-256").digest(archive.readBytes())
            assertThrows(IOException::class.java) { Models.unpack(archive, tmp, dest, hash, "invalid") }
            assertFalse(dest.exists())
            Models.unpack(archive, tmp, dest, hash, hash.joinToString("") { "%02x".format(it) })
            assertEquals("model", dest.readText())
            assertFalse(tmp.exists())
        } finally {
            archive.delete()
            tmp.delete()
            dest.delete()
            dir.delete()
        }
    }
}
