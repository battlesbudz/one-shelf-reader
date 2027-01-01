package com.oneshelf.reader.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

val ShelfTeal = Color(0xFF14555A)
val ShelfGold = Color(0xFFC9A227)
val ShelfPaper = Color(0xFFFAF7F0)

@Composable
fun OneShelfTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = ShelfTeal, secondary = ShelfGold,
            background = ShelfPaper, surface = Color.White,
            onPrimary = Color.White, onBackground = Color(0xFF1A1A1A)
        ),
        content = content
    )
}

data class ReaderColors(val bg: Color, val fg: Color, val name: String)

fun readerColors(theme: String): ReaderColors = when (theme) {
    "dark" -> ReaderColors(Color(0xFF1C1C1E), Color(0xFFE8E8E8), "Dark")
    "sepia" -> ReaderColors(Color(0xFFF4ECD8), Color(0xFF433422), "Sepia")
    "black" -> ReaderColors(Color(0xFF000000), Color(0xFFD8D8D8), "True black")
    else -> ReaderColors(Color(0xFFFAF7F0), Color(0xFF1A1A1A), "Light")
}

fun readerFont(choice: String): FontFamily = when (choice) {
    "sans" -> FontFamily.SansSerif
    "mono" -> FontFamily.Monospace
    "calligraphy" -> FontFamily.Cursive
    else -> FontFamily.Serif
}

fun formatMs(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

fun progressFraction(book: com.oneshelf.reader.core.Book, p: com.oneshelf.reader.core.Progress?): Float {
    if (p == null) return 0f
    return when {
        book.pageCount > 0 -> (p.page.toFloat() / book.pageCount).coerceIn(0f, 1f)
        book.durationMs > 0 && p.audioPositionMs > 0 ->
            (p.audioPositionMs.toFloat() / book.durationMs).coerceIn(0f, 1f)
        book.chapters.isNotEmpty() ->
            ((p.chapterIndex + p.fractionInChapter) / book.chapters.size).toFloat().coerceIn(0f, 1f)
        else -> p.fractionInChapter.toFloat().coerceIn(0f, 1f)
    }
}
