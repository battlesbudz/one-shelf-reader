package com.oneshelf.reader.voice

import com.oneshelf.reader.core.Sentence
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** A40–A44: Piper pack manifest, checksum, extraction, engine choice. */
class VoicePackTest {

    @Test fun manifestIsExactForMaleAndFemalePiper() {
        val female = VOICE_PACKS.first { it.id == "piper-lessac" }
        val male = VOICE_PACKS.first { it.id == "piper-ryan" }
        assertEquals("female", female.gender)
        assertEquals("male", male.gender)
        // Publisher release values (k2-fsa/sherpa-onnx tts-models),
        // female pack re-downloaded and re-hashed 2026-12-31: match.
        assertEquals(67_230_653L, female.sizeBytes)
        assertEquals(
            "9e3febfacf0abf4270172d2958bcec246032b7e88efc2720840cc80c93de334e",
            female.sha256
        )
        assertEquals(67_213_100L, male.sizeBytes)
        assertEquals(
            "c546af78b6395b4e7c4ce1ed899438b64426a362f5d4ec5fecd090ded9ad7505",
            male.sha256
        )
        assertTrue(VOICE_PACKS.all { it.sha256.matches(Regex("[0-9a-f]{64}")) })
        assertTrue(VOICE_PACKS.all { it.sizeBytes > 0 })
        // Size labels shown to the user match the manifest, rounded.
        assertTrue(female.sizeLabel.startsWith("67"))
        assertTrue(male.sizeLabel.startsWith("67"))
    }

    @Test fun checksumAcceptsRealBytesAndRejectsTampered() {
        val dir = Files.createTempDirectory("oneshelf-voice").toFile()
        try {
            val pack = VOICE_PACKS.first { it.id == "piper-lessac" }
            val good = File(dir, "good.bin").apply { writeBytes("voice".toByteArray()) }
            val realHash = sha256Hex(good)
            assertTrue(verifyPackFile(pack.copy(sha256 = realHash), good))
            val tampered = File(dir, "bad.bin").apply { writeBytes("voicf".toByteArray()) }
            assertFalse(verifyPackFile(pack.copy(sha256 = realHash), tampered))
            assertFalse(verifyPackFile(pack, File(dir, "missing.bin")))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun tarBz2(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        TarArchiveOutputStream(BZip2CompressorOutputStream(out)).use { tar ->
            entries.forEach { (name, bytes) ->
                val entry = TarArchiveEntry(name)
                entry.size = bytes.size.toLong()
                tar.putArchiveEntry(entry)
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        return out.toByteArray()
    }

    private fun fakePackArchive(modelDir: String, modelFile: String): ByteArray = tarBz2(
        listOf(
            "$modelDir/$modelFile" to byteArrayOf(1, 2, 3),
            "$modelDir/tokens.txt" to "a 1\n".toByteArray(),
            "$modelDir/espeak-ng-data/en_dict" to byteArrayOf(4, 5)
        )
    )

    @Test fun extractionInstallsReadyPack() {
        val dir = Files.createTempDirectory("oneshelf-voice").toFile()
        try {
            val pack = VOICE_PACKS.first { it.id == "piper-lessac" }
            val archive = File(dir, pack.fileName)
            archive.writeBytes(fakePackArchive(pack.modelDirName, pack.modelFileName))
            val installed = extractVoicePack(pack, archive, dir)
            assertTrue(File(installed, pack.modelFileName).isFile)
            assertTrue(File(installed, "tokens.txt").isFile)
            assertTrue(File(installed, "espeak-ng-data").isDirectory)
            val state = packState(pack, dir)
            assertTrue(state is PackState.Ready)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun extractionRejectsTraversalAndCorruptArchives() {
        val dir = Files.createTempDirectory("oneshelf-voice").toFile()
        try {
            val pack = VOICE_PACKS.first { it.id == "piper-lessac" }
            val evil = File(dir, "evil.tar.bz2")
            evil.writeBytes(
                tarBz2(
                    listOf(
                        "../evil.txt" to "x".toByteArray(),
                        "${pack.modelDirName}/${pack.modelFileName}" to byteArrayOf(1)
                    )
                )
            )
            assertThrows(IllegalStateException::class.java) {
                extractVoicePack(pack, evil, dir)
            }
            assertFalse(File(dir.parentFile, "evil.txt").exists())

            val corrupt = File(dir, "corrupt.tar.bz2")
            corrupt.writeBytes("not bzip2 at all".toByteArray())
            assertThrows(IllegalStateException::class.java) {
                extractVoicePack(pack, corrupt, dir)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun readinessReportsMissingPiecesPlainly() {
        val dir = Files.createTempDirectory("oneshelf-voice").toFile()
        try {
            val pack = VOICE_PACKS.first { it.id == "piper-ryan" }
            assertTrue(packState(pack, dir) is PackState.NotDownloaded)
            val modelDir = File(dir, pack.modelDirName).apply { mkdirs() }
            File(modelDir, pack.modelFileName).writeBytes(byteArrayOf(1))
            val state = packState(pack, dir)
            assertTrue(state is PackState.NotReady)
            assertTrue((state as PackState.NotReady).reason.contains("tokens"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun engineChoiceIsExplicitNeverSilent() {
        val dir = Files.createTempDirectory("oneshelf-voice").toFile()
        try {
            val female = VOICE_PACKS.first { it.id == "piper-lessac" }
            val male = VOICE_PACKS.first { it.id == "piper-ryan" }
            // Nothing downloaded: system voice, with a plain reason.
            var choice = decideReadAloudEngine("female", dir)
            assertTrue(choice is EngineChoice.SystemVoice)
            assertTrue(
                (choice as EngineChoice.SystemVoice).reason.contains("system voice"))
            // Female pack ready, male chosen: still system, reason names it.
            val archive = File(dir, female.fileName)
            archive.writeBytes(fakePackArchive(female.modelDirName, female.modelFileName))
            extractVoicePack(female, archive, dir)
            choice = decideReadAloudEngine("male", dir)
            assertTrue(choice is EngineChoice.SystemVoice)
            assertTrue(
                (choice as EngineChoice.SystemVoice).reason.contains("male", ignoreCase = true))
            // Female chosen and ready: Piper speaks.
            choice = decideReadAloudEngine("female", dir)
            assertTrue(choice is EngineChoice.Piper)
            assertEquals(female.id, (choice as EngineChoice.Piper).pack.id)
            assertEquals(male.gender, "male")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun sentencePlayerOrdersHighlightsSpeedAndStop() {
        val spoken = mutableListOf<Pair<String, Float>>()
        val synth = SentenceSynthesizer { text, speed ->
            spoken += text to speed
            SynthesizedAudio(floatArrayOf(0f, 0.1f), 22050)
        }
        val played = mutableListOf<Int>()
        val sink = AudioSink { samples, _ -> played += samples.size }
        val player = SentencePlayer(synth, sink)
        val sentences = listOf(
            Sentence(0, "One.", 0, 4),
            Sentence(1, "Two.", 5, 9),
            Sentence(2, "Three.", 10, 16)
        )
        val highlighted = mutableListOf<Int>()
        var done = false
        player.play(sentences, startIndex = 1, speed = 1.5f,
            onSentence = { highlighted += it }, onDone = { done = true })
        assertEquals(listOf("Two.", "Three."), spoken.map { it.first })
        assertTrue(spoken.all { it.second == 1.5f })
        assertEquals(listOf(1, 2), highlighted)
        assertEquals(2, played.size)
        assertTrue(done)
        assertFalse(player.isPlaying)

        // Stop mid-queue: nothing after the stop point is spoken.
        spoken.clear(); highlighted.clear()
        val stopping = SentencePlayer(synth, sink)
        stopping.play(sentences, startIndex = 0, speed = 1f,
            onSentence = { index ->
                highlighted += index
                if (index == 0) stopping.stop()
            },
            onDone = { })
        assertEquals(listOf("One."), spoken.map { it.first })
    }
}
