package com.oneshelf.reader.core

import com.oneshelf.reader.core.parse.Importer
import com.oneshelf.reader.core.parse.writeChapterFiles
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A37/A38/A39: LibriVox zip-of-chapters import, safely. */
class ZipImportTest {

    /** Minimal MP3: ID3v2.3 with TIT2/TPE1/TALB + MPEG1 Layer3 64kbps frames. */
    private fun mp3(title: String, artist: String, album: String, audioBytes: Int = 64_000): ByteArray {
        fun frame(id: String, text: String): ByteArray {
            val payload = byteArrayOf(3) + text.toByteArray(Charsets.UTF_8)
            val size = payload.size
            return id.toByteArray() + byteArrayOf(
                (size shr 24).toByte(), (size shr 16).toByte(),
                (size shr 8).toByte(), size.toByte()
            ) + byteArrayOf(0, 0) + payload
        }
        val frames = frame("TIT2", title) + frame("TPE1", artist) + frame("TALB", album)
        val size = frames.size
        val header = "ID3".toByteArray() + byteArrayOf(3, 0, 0) + byteArrayOf(
            ((size shr 21) and 127).toByte(), ((size shr 14) and 127).toByte(),
            ((size shr 7) and 127).toByte(), (size and 127).toByte()
        )
        // MPEG1 Layer III frame header: 64 kbps, 44100 Hz -> 0xFF 0xFB 0x50 0x00
        val audio = ByteArray(audioBytes)
        var i = 0
        while (i + 4 <= audioBytes) {
            audio[i] = 0xFF.toByte(); audio[i + 1] = 0xFB.toByte()
            audio[i + 2] = 0x50; audio[i + 3] = 0
            i += 208 // 144*64000/44100 = 208.98 -> frame ~209 bytes; sync scan tolerates
        }
        return header + frames + audio
    }

    private fun zipOf(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun librivoxZip(): ByteArray = zipOf(
        listOf(
            "clockwork_harbor_10_vale_64kb.mp3" to mp3("Chapter 10 - The Last Tide", "Marina Vale", "The Clockwork Harbor"),
            "clockwork_harbor_01_vale_64kb.mp3" to mp3("Chapter 1 - The Tide Bell", "Marina Vale", "The Clockwork Harbor"),
            "clockwork_harbor_02_vale_64kb.mp3" to mp3("Chapter 2 - Salt and Iron", "Marina Vale", "The Clockwork Harbor"),
            "cover.jpg" to byteArrayOf(1, 2, 3),
            "readme.txt" to "public domain".toByteArray()
        )
    )

    @Test fun zipOfChaptersImportsAsOneAudiobookInOrder() {
        val result = Importer.import("clockwork_harbor_librivox.zip", librivoxZip())
        assertNull(result.failureReason)
        val book = result.book!!
        assertEquals(BookKind.AUDIOBOOK, book.kind)
        assertEquals("The Clockwork Harbor", book.title)
        assertEquals("Marina Vale", book.author)
        assertEquals(3, book.chapters.size)
        // Natural order: 1, 2, 10 — never 1, 10, 2.
        assertEquals("Chapter 1 - The Tide Bell", book.chapters[0].title)
        assertEquals("Chapter 2 - Salt and Iron", book.chapters[1].title)
        assertEquals("Chapter 10 - The Last Tide", book.chapters[2].title)
        // Cumulative timing, each chapter ~8s (64_000 bytes at 64 kbps).
        assertEquals(0L, book.chapters[0].audioStartMs)
        assertTrue(book.chapters[0].audioEndMs in 7_000..9_000)
        assertEquals(book.chapters[0].audioEndMs, book.chapters[1].audioStartMs)
        assertEquals(book.chapters[2].audioEndMs, book.durationMs)
        assertTrue(book.durationMs > 20_000)
        // Chapter files ride along for the importer to write to disk.
        assertEquals(3, result.chapterFiles.size)
        assertTrue(result.chapterFiles.all { it.name.endsWith(".mp3") && it.bytes.isNotEmpty() })
    }

    @Test fun zipNamedMp3StillImports() {
        // Source downloads name the file after the format ("MP3") even
        // though LibriVox ships a zip. Sniffing must win over the name.
        val result = Importer.import("The Clockwork Harbor.mp3", librivoxZip())
        assertNotNull(result.book)
        assertEquals(3, result.book!!.chapters.size)
    }

    @Test fun traversalEntriesNeverEscapeBookFolder() {
        val evil = zipOf(
            listOf(
                "../../evil.mp3" to mp3("Evil", "E", "E"),
                "/abs/path/evil2.mp3" to mp3("Evil2", "E", "E"),
                "good_01.mp3" to mp3("Chapter 1", "Marina Vale", "The Clockwork Harbor")
            )
        )
        val result = Importer.import("evil.zip", evil)
        val book = result.book!!
        assertEquals(1, book.chapters.size)
        assertEquals("Chapter 1", book.chapters[0].title)
        assertTrue(result.chapterFiles.none { it.name.contains("..") || it.name.startsWith("/") })

        // The disk writer itself refuses anything outside the target dir.
        val dir = createTempDir("oneshelf-zip")
        try {
            val written = writeChapterFiles(dir, result.chapterFiles)
            assertEquals(1, written.size)
            assertTrue(written[0].canonicalPath.startsWith(dir.canonicalPath))
            assertFalse(File(dir.parentFile, "evil.mp3").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun corruptEmptyAndNoAudioZipsFailPlainly() {
        val corrupt = Importer.import("bad.zip", "PK\u0003\u0004garbagegarbage".toByteArray())
        assertNull(corrupt.book)
        assertFalse(corrupt.failureReason.isNullOrBlank())

        val empty = Importer.import("empty.zip", zipOf(emptyList()))
        assertNull(empty.book)
        assertFalse(empty.failureReason.isNullOrBlank())

        val noAudio = Importer.import(
            "notes.zip",
            zipOf(listOf("a.txt" to "hello".toByteArray(), "b.jpg" to byteArrayOf(1)))
        )
        assertNull(noAudio.book)
        assertFalse(noAudio.failureReason.isNullOrBlank())
    }

    @Test fun playlistPositionMappingRoundTrips() {
        val chapters = listOf(
            Chapter("1", "", 0, 0, 8_000, "chapter-001.mp3"),
            Chapter("2", "", 0, 8_000, 16_000, "chapter-002.mp3"),
            Chapter("3", "", 0, 16_000, 24_000, "chapter-003.mp3")
        )
        assertEquals(10_500L, playlistPositionMs(chapters, 1, 2_500))
        assertEquals(1 to 2_500L, playlistSeekTarget(chapters, 10_500))
        assertEquals(0 to 0L, playlistSeekTarget(chapters, -5))
        assertEquals(2 to 8_000L, playlistSeekTarget(chapters, 24_000))
    }

    @Test fun chapterFilesSurviveStoreReload() {
        val result = Importer.import("clockwork.zip", librivoxZip())
        val book = result.book!!.copy(
            chapters = result.book.chapters.mapIndexed { i, c ->
                c.copy(audioFile = "/books/x/chapter-$i.mp3")
            }
        )
        val f = File.createTempFile("shelf-zip", "json")
        try {
            val state = LibraryState(
                books = listOf(book),
                progress = mapOf(book.id to Progress(1, 0.5, 12_000))
            )
            LibraryStore(f).save(state)
            val loaded = LibraryStore(f).load()
            assertEquals(book.chapters.map { it.audioFile },
                loaded.books[0].chapters.map { it.audioFile })
            assertEquals(12_000L, loaded.progress[book.id]?.audioPositionMs)
        } finally {
            f.delete()
        }
    }
}
