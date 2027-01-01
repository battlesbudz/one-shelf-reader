package com.oneshelf.reader.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.oneshelf.reader.core.*
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h850dp")
class ScreenshotTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val chapterText = """
        The tide bell rang before dawn, and every boat in the harbor answered.
        Mara counted the strokes the way her grandfather had taught her, one
        finger for every bell, until the count ran past her hands. "That's
        not a tide," said the harbor master. "That's a warning." The water
        was already pulling back from the pilings, leaving the mud shining
        and strange, and somewhere below the harbor wall something old was
        turning over in its sleep. Mara tightened her grip on the lantern
        and went down the steps to see.
    """.trimIndent().replace("\n", " ")

    private fun chapters() = listOf(
        Chapter("Chapter 1: The Tide Bell", chapterText, audioStartMs = 0, audioEndMs = 30_000),
        Chapter("Chapter 2: The Mud Flats", chapterText, audioStartMs = 30_000, audioEndMs = 60_000),
        Chapter("Chapter 3: The Turning", chapterText, audioStartMs = 60_000, audioEndMs = 90_000)
    )

    private val ebook = Book(
        id = "e1", title = "The Clockwork Harbor", author = "Marina Vale",
        kind = BookKind.EBOOK, sourceUri = "/books/clockwork.epub",
        chapters = chapters(), addedAt = 3
    )
    private val audio = Book(
        id = "a1", title = "The Clockwork Harbor", author = "Marina Vale",
        kind = BookKind.AUDIOBOOK, sourceUri = "/books/clockwork.m4b",
        chapters = chapters(), durationMs = 90_000, addedAt = 2
    )
    private val winter = Book(
        id = "e2", title = "The Winter Orchard", author = "June Hartley",
        kind = BookKind.EBOOK, sourceUri = "/books/winter.epub",
        chapters = chapters(), addedAt = 1
    )
    private val external = Book(
        id = "x1", title = "A Borrowed Star", author = "R. Okafor",
        kind = BookKind.EXTERNAL, sourceUri = "com.audible.application",
        externalService = ExternalService.AUDIBLE, addedAt = 4
    )
    private val library = LibraryState(
        books = listOf(ebook, audio, winter),
        externalEntries = listOf(external),
        progress = mapOf(
            "e1" to Progress(1, 0.4, 42_000),
            "a1" to Progress(1, 0.4, 42_000),
            "x1" to Progress(fractionInChapter = 0.62)
        ),
        pairings = listOf(Pairing("e1", "a1")),
        voiceChoice = "female"
    )

    private fun shot(name: String, content: @Composable () -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            OneShelfTheme {
                Box(Modifier.fillMaxSize().background(Color.White)) { content() }
            }
        }
        composeRule.mainClock.advanceTimeBy(500)
        val decor = composeRule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(
            decor.width.coerceAtLeast(1), decor.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888)
        decor.draw(android.graphics.Canvas(bitmap))
        val dir = File("../evidence/screenshots").apply { mkdirs() }
        val file = File(dir, "$name.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        assertTrue("screenshot $name should exist", file.exists() && file.length() > 5_000)
    }

    @Test fun shelf() = shot("01-shelf") {
        ShelfScreen(library, {}, {}, {}, {}, {}, {})
    }

    @Test fun shelfEmpty() = shot("02-shelf-empty") {
        ShelfScreen(LibraryState(), {}, {}, {}, {}, {}, {})
    }

    @Test fun detailPaired() = shot("03-detail-paired") {
        BookDetailScreen(ShelfEntry(ebook, audio), library, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {})
    }

    @Test fun readerLight() = shot("04-reader-light") {
        ReaderScreen(ebook, ReaderSettings(theme = "light"), Progress(0, 0.0),
            emptyList(), -1, {}, {}, {}, {}, {}, {}, null, {}, {})
    }

    @Test fun readerDark() = shot("05-reader-dark") {
        ReaderScreen(ebook, ReaderSettings(theme = "dark"), Progress(0, 0.0),
            emptyList(), -1, {}, {}, {}, {}, {}, {}, null, {}, {})
    }

    @Test fun readerSepia() = shot("06-reader-sepia") {
        ReaderScreen(ebook, ReaderSettings(theme = "sepia"), Progress(0, 0.0),
            emptyList(), -1, {}, {}, {}, {}, {}, {}, null, {}, {})
    }

    @Test fun readerBlack() = shot("07-reader-black") {
        ReaderScreen(ebook, ReaderSettings(theme = "black"), Progress(0, 0.0),
            emptyList(), -1, {}, {}, {}, {}, {}, {}, null, {}, {})
    }

    @Test fun readerScrollHighlight() = shot("08-reader-scroll-highlight") {
        ReaderScreen(ebook, ReaderSettings(theme = "sepia", paged = false),
            Progress(0, 0.0), emptyList(), 1, {}, {}, {}, {}, {}, {}, null, {}, {})
    }

    @Test fun readerCalligraphy() = shot("09-reader-calligraphy") {
        ReaderScreen(ebook,
            ReaderSettings(theme = "light", fontChoice = "calligraphy", fontSizeSp = 22f),
            Progress(0, 0.0), emptyList(), -1, {}, {}, {}, {}, {}, {}, null, {}, {})
    }

    @Test fun readerVoiceControls() = shot("17-reader-voice-controls") {
        ReaderScreen(ebook, ReaderSettings(theme = "light"), Progress(0, 0.0),
            emptyList(), 0, {}, {}, {}, {}, {}, {}, null, {}, {},
            voiceState = com.oneshelf.reader.voice.VoicePlaybackState.SPEAKING,
            onPauseVoice = {}, onResumeVoice = {})
    }

    @Test fun player() = shot("10-player") {
        PlayerScreen(
            PlayerUiState(audio, isPlaying = true, positionMs = 42_000,
                durationMs = 90_000, chapterIndex = 1, speed = 1.25f,
                sleepLabel = "30 min", paired = true),
            PlayerSettings(speed = 1.25f), emptyList(),
            {}, {}, {}, {}, {}, {}, {}, {}, {}, {}
        )
    }

    @Test fun pairingPrompt() = shot("11-pairing-prompt") {
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
            PairingPromptCard(PairPrompt(ebook, audio), {}, {})
        }
    }

    @Test fun voices() = shot("12-voices") {
        VoicesScreen(
            voiceChoice = "female",
            engineStatus = "Offline voice ready: Piper — Lessac (female). " +
                "It speaks read-aloud with no connection.",
            packStates = mapOf(
                "piper-lessac" to com.oneshelf.reader.voice.PackState.Ready(
                    java.io.File("/voices/vits-piper-en_US-lessac-medium")),
                "piper-ryan" to com.oneshelf.reader.voice.PackState.NotDownloaded,
                "kokoro" to com.oneshelf.reader.voice.PackState.NotDownloaded
            ),
            downloadingPack = null, downloadProgress = 0f, speed = 1.25f,
            onBack = {}, onPickGender = {}, onPreview = {},
            onDownloadPack = {}, onSpeed = {}
        )
    }

    @Test fun externalDetail() = shot("13-external-detail") {
        BookDetailScreen(ShelfEntry(external, null), library, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {})
    }

    @Test fun settings() = shot("14-settings") {
        SettingsScreen(ReaderSettings(theme = "sepia"), {}, {}, {}, {}, "Books")
    }

    @Test fun sourcesManage() = shot("15-sources-manage") {
        ManageSources(com.oneshelf.reader.core.sources.defaultBookSources(), {}, {})
    }

    @Test fun storyChapters() = shot("16-story-chapters") {
        val story = com.oneshelf.reader.core.follows.FollowedStory(
            fictionId = "21220", title = "Mother of Learning", author = "nobody103",
            chapters = listOf(
                com.oneshelf.reader.core.follows.RoyalRoadChapter(
                    "Chapter 1", "https://www.royalroad.com/fiction/21220/x/chapter/1", "g1"),
                com.oneshelf.reader.core.follows.RoyalRoadChapter(
                    "Chapter 2", "https://www.royalroad.com/fiction/21220/x/chapter/2", "g2")
            ),
            readGuids = setOf("g1"), newGuids = setOf("g2"), savedPlaceGuid = "g1"
        )
        StoryScreen(story, {}, {}, {}, {})
    }
}
