package com.oneshelf.reader.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oneshelf.reader.core.*

data class PlayerUiState(
    val book: Book,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val chapterIndex: Int = 0,
    val speed: Float = 1f,
    val sleepLabel: String = "Off",
    val paired: Boolean = false
)

fun coverAverageColor(book: Book): Color {
    val bmp = book.coverPath?.let { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() }
    if (bmp == null) {
        val hue = ((book.title.hashCode() and 0xFFFFFF) % 360).toFloat()
        return Color.hsv(hue, 0.5f, 0.35f)
    }
    var r = 0L; var g = 0L; var b = 0L; var n = 0
    val stepX = (bmp.width / 16).coerceAtLeast(1)
    val stepY = (bmp.height / 16).coerceAtLeast(1)
    var x = 0
    while (x < bmp.width) {
        var y = 0
        while (y < bmp.height) {
            val px = bmp.getPixel(x, y)
            r += android.graphics.Color.red(px); g += android.graphics.Color.green(px)
            b += android.graphics.Color.blue(px); n++
            y += stepY
        }
        x += stepX
    }
    if (n == 0) return ShelfTeal
    return Color((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    state: PlayerUiState,
    playerSettings: PlayerSettings,
    bookmarks: List<Bookmark>,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onChapter: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
    onSleep: (String) -> Unit,
    onAddBookmark: () -> Unit,
    onRead: (() -> Unit)?,
    onSyncHere: (() -> Unit)?
) {
    val book = state.book
    val base = remember(book.id, book.coverPath) { coverAverageColor(book) }
    var showChapters by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    val chapter = book.chapters.getOrNull(state.chapterIndex)
    val duration = state.durationMs.takeIf { it > 0 } ?: book.durationMs

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(base, base.copy(alpha = 0.75f), Color(0xFF101418)))
        )
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()
                .verticalScroll(rememberScrollState()).padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onBack) { Text("Back", color = Color.White) }
                if (onRead != null) TextButton(onClick = onRead) { Text("Read", color = Color.White) }
            }
            Spacer(Modifier.height(8.dp))
            CoverArt(book, Modifier.align(Alignment.CenterHorizontally)
                .fillMaxWidth(0.72f).aspectRatio(0.9f))
            Spacer(Modifier.height(20.dp))
            Text(book.title, color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = 24.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth())
            Text(book.author, color = Color.White.copy(alpha = 0.85f),
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            if (chapter != null) {
                Text(chapter.title, color = ShelfGold, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            Spacer(Modifier.height(20.dp))
            Slider(
                value = if (duration > 0) state.positionMs.toFloat() / duration else 0f,
                onValueChange = { onSeek((it * duration).toLong()) },
                colors = SliderDefaults.colors(thumbColor = ShelfGold, activeTrackColor = ShelfGold)
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatMs(state.positionMs), color = Color.White, fontSize = 13.sp)
                Text("-" + formatMs((duration - state.positionMs).coerceAtLeast(0)),
                    color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { if (state.chapterIndex > 0) onChapter(state.chapterIndex - 1) }) {
                    Text("Prev", color = Color.White)
                }
                TextButton(onClick = { onSkip(-playerSettings.skipBackSec * 1000L) }) {
                    Text("-${playerSettings.skipBackSec}s", color = Color.White)
                }
                FilledIconButton(
                    onClick = onPlayPause,
                    modifier = Modifier.size(76.dp).clip(CircleShape),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = ShelfGold)
                ) {
                    Text(if (state.isPlaying) "❚❚" else "▶", fontSize = 28.sp, color = Color.Black)
                }
                TextButton(onClick = { onSkip(playerSettings.skipForwardSec * 1000L) }) {
                    Text("+${playerSettings.skipForwardSec}s", color = Color.White)
                }
                TextButton(onClick = {
                    if (state.chapterIndex < book.chapters.lastIndex) onChapter(state.chapterIndex + 1)
                }) { Text("Next", color = Color.White) }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { showChapters = true }) { Text("Chapters", color = Color.White) }
                TextButton(onClick = { showSpeed = true }) {
                    Text("${state.speed}x", color = Color.White)
                }
                TextButton(onClick = { showSleep = true }) {
                    Text("Sleep: ${state.sleepLabel}", color = Color.White)
                }
                TextButton(onClick = onAddBookmark) { Text("Bookmark", color = Color.White) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { showBookmarks = true }) { Text("Marks", color = Color.White) }
                if (onSyncHere != null)
                    TextButton(onClick = onSyncHere) { Text("Sync here", color = ShelfGold) }
            }
        }
    }

    if (showChapters) {
        ModalBottomSheet(onDismissRequest = { showChapters = false }) {
            Text("Chapters", fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.padding(16.dp))
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                itemsIndexed(book.chapters) { index, ch ->
                    ListItem(
                        headlineContent = { Text(ch.title.ifBlank { "Chapter ${index + 1}" }) },
                        supportingContent = { Text(formatMs(ch.audioStartMs)) },
                        modifier = Modifier.clickable { onChapter(index); showChapters = false }
                    )
                }
            }
        }
    }
    if (showSpeed) {
        ModalBottomSheet(onDismissRequest = { showSpeed = false }) {
            Text("Playback speed", fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.padding(16.dp))
            listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { speed ->
                ListItem(headlineContent = { Text("${speed}x") },
                    modifier = Modifier.clickable { onSpeed(speed); showSpeed = false })
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (showSleep) {
        ModalBottomSheet(onDismissRequest = { showSleep = false }) {
            Text("Sleep timer", fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.padding(16.dp))
            listOf("Off", "15 min", "30 min", "45 min", "60 min", "End of chapter").forEach { label ->
                ListItem(headlineContent = { Text(label) },
                    modifier = Modifier.clickable { onSleep(label); showSleep = false })
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (showBookmarks) {
        ModalBottomSheet(onDismissRequest = { showBookmarks = false }) {
            Text("Bookmarks", fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.padding(16.dp))
            if (bookmarks.isEmpty()) Text("No bookmarks yet.", Modifier.padding(16.dp))
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                itemsIndexed(bookmarks) { _, bm ->
                    ListItem(
                        headlineContent = { Text(bm.label) },
                        supportingContent = { Text(formatMs(bm.progress.audioPositionMs)) },
                        modifier = Modifier.clickable {
                            onSeek(bm.progress.audioPositionMs); showBookmarks = false
                        }
                    )
                }
            }
        }
    }
}
