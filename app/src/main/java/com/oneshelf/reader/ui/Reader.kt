package com.oneshelf.reader.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import com.oneshelf.reader.voice.VoicePlaybackState
import kotlin.math.abs
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oneshelf.reader.core.*
import java.io.File

/** Split chapter text into pages of roughly [chars] characters at word bounds. */
fun paginate(text: String, chars: Int): List<String> {
    if (text.isBlank()) return listOf("")
    val pages = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(start + chars, text.length)
        if (end < text.length) {
            val ws = text.lastIndexOf(' ', end)
            if (ws > start) end = ws
        }
        pages += text.substring(start, end).trim()
        start = end
        while (start < text.length && text[start].isWhitespace()) start++
    }
    return pages.ifEmpty { listOf("") }
}

fun highlightedText(text: String, sentences: List<Sentence>, activeIndex: Int): AnnotatedString {
    if (activeIndex !in sentences.indices) return AnnotatedString(text)
    val s = sentences[activeIndex]
    return buildAnnotatedString {
        append(text)
        addStyle(SpanStyle(background = Color(0xFFFFE082)), s.start.coerceIn(0, text.length),
            s.end.coerceIn(0, text.length))
    }
}

/**
 * Real page-turn gesture (2027-01-01 fix): horizontal drag follows the
 * finger via [onDragOffset]; releasing past the threshold turns the
 * page, a short tap on the left/right third also turns, anything else
 * springs back. Tap zones alone were undiscoverable and there was no
 * swipe at all in 1.0.
 */
fun Modifier.pageTurnGestures(
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onDragOffset: (Float) -> Unit
): Modifier = pointerInput(onNext, onPrevious) {
    val threshold = 72.dp.toPx()
    awaitPointerEventScope {
        while (true) {
            val down = awaitFirstDown(requireUnconsumed = false)
            val startX = down.position.x
            val startTime = down.uptimeMillis
            var dragX = 0f
            var up: PointerInputChange? = null
            drag(down.id) { change ->
                dragX = change.position.x - startX
                if (abs(dragX) > viewConfiguration.touchSlop) {
                    change.consume()
                    onDragOffset(dragX.coerceIn(-size.width * 0.6f, size.width * 0.6f))
                }
                up = change
            }
            onDragOffset(0f)
            val elapsed = (up?.uptimeMillis ?: startTime) - startTime
            when {
                dragX <= -threshold -> onNext()
                dragX >= threshold -> onPrevious()
                abs(dragX) <= viewConfiguration.touchSlop && elapsed < 400 -> {
                    val third = size.width / 3f
                    when {
                        startX < third -> onPrevious()
                        startX > third * 2 -> onNext()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalAnimationApi::class)
@Composable
fun ReaderScreen(
    book: Book,
    settings: ReaderSettings,
    initialProgress: Progress,
    bookmarks: List<Bookmark>,
    speakingSentence: Int,
    onBack: () -> Unit,
    onProgress: (Progress) -> Unit,
    onSettings: (ReaderSettings) -> Unit,
    onAddBookmark: () -> Unit,
    onJumpBookmark: (Bookmark) -> Unit,
    onRemoveBookmark: (Bookmark) -> Unit,
    onListen: (() -> Unit)?,
    onReadAloud: (chapterIndex: Int) -> Unit,
    onStopReadAloud: () -> Unit,
    voiceState: VoicePlaybackState = VoicePlaybackState.IDLE,
    onPauseVoice: () -> Unit = {},
    onResumeVoice: () -> Unit = {}
) {
    BackHandler { onBack() }
    val colors = readerColors(settings.theme)
    var chapterIndex by remember(book.id) {
        mutableIntStateOf(initialProgress.chapterIndex.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0)))
    }
    var showSettings by remember { mutableStateOf(false) }
    var showChapters by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    val chapter = book.chapters.getOrNull(chapterIndex)
    val charsPerPage = (1400 * (18f / settings.fontSizeSp)).toInt().coerceIn(500, 3000)
    val pages = remember(chapterIndex, charsPerPage) { paginate(chapter?.text ?: "", charsPerPage) }
    // Exact saved page within the chapter (Progress.page), restored on
    // entry; navigation below is the only thing that moves it.
    var pageIndex by remember(book.id) {
        mutableIntStateOf(readerPageIndex(initialProgress, pages.size))
    }
    var pendingLastPage by remember(book.id) { mutableStateOf(false) }
    var dragOffset by remember(book.id) { mutableFloatStateOf(0f) }
    val sentences = remember(chapterIndex) { segmentSentences(chapter?.text ?: "") }

    fun goNextPage() {
        when {
            pageIndex < pages.lastIndex -> pageIndex++
            chapterIndex < book.chapters.lastIndex -> {
                chapterIndex++; pageIndex = 0
            }
        }
    }
    fun goPreviousPage() {
        when {
            pageIndex > 0 -> pageIndex--
            chapterIndex > 0 -> { chapterIndex--; pendingLastPage = true }
        }
    }
    LaunchedEffect(chapterIndex, pages.size) {
        if (pendingLastPage) {
            pageIndex = pages.lastIndex.coerceAtLeast(0)
            pendingLastPage = false
        }
    }
    // Report only real movement: opening the reader must never
    // overwrite the saved place (1.0 reported on entry).
    var reportedOnce by remember(book.id) { mutableStateOf(false) }
    LaunchedEffect(chapterIndex, pageIndex) {
        if (!reportedOnce) { reportedOnce = true; return@LaunchedEffect }
        if (pendingLastPage) return@LaunchedEffect
        if (settings.paged) {
            onProgress(readerProgress(chapterIndex, pageIndex, pages.size,
                initialProgress))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(chapter?.title ?: book.title, maxLines = 1) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    if (onListen != null) TextButton(onClick = onListen) { Text("Listen") }
                    TextButton(onClick = { showChapters = true }) { Text("Chapters") }
                    TextButton(onClick = { showSettings = true }) { Text("Aa") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.bg, titleContentColor = colors.fg)
            )
        },
        bottomBar = {
            Column {
                // Read-aloud controls: visible from the moment speech
                // starts (voiceState is set synchronously), never gated
                // on engine callbacks, never under the snackbar.
                if (voiceState != VoicePlaybackState.IDLE) {
                    Surface(color = ShelfTeal) {
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (voiceState == VoicePlaybackState.PAUSED)
                                    "Voice paused" else "Reading aloud",
                                color = Color.White, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (voiceState == VoicePlaybackState.PAUSED) {
                                    Button(onClick = onResumeVoice) {
                                        Text("Resume voice")
                                    }
                                } else {
                                    Button(onClick = onPauseVoice) {
                                        Text("Pause voice")
                                    }
                                }
                                Button(
                                    onClick = onStopReadAloud,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error)
                                ) { Text("Stop voice") }
                            }
                        }
                    }
                }
                Surface(color = colors.bg) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onAddBookmark) {
                            Text("Bookmark", color = colors.fg)
                        }
                        TextButton(onClick = { showBookmarks = true }) {
                            Text("Marks", color = colors.fg)
                        }
                        TextButton(onClick = {
                            onSettings(settings.copy(paged = !settings.paged))
                        }) {
                            Text(if (settings.paged) "Scroll" else "Pages",
                                color = colors.fg)
                        }
                        if (voiceState == VoicePlaybackState.IDLE)
                            TextButton(onClick = { onReadAloud(chapterIndex) }) {
                                Text("Read aloud", color = colors.fg)
                            }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize().background(colors.bg)) {
            if (chapter == null) {
                Text("This book has no readable chapters.", color = colors.fg,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp))
            } else if (settings.paged) {
                Column(Modifier.fillMaxSize().padding(horizontal = settings.marginDp.dp)) {
                    AnimatedContent(
                        targetState = chapterIndex * 100000 + pageIndex,
                        transitionSpec = {
                            when (settings.animation) {
                                "fade" -> fadeIn() togetherWith fadeOut()
                                "curl" -> (slideInHorizontally { it / 3 } + fadeIn()) togetherWith
                                    (slideOutHorizontally { -it / 3 } + fadeOut())
                                "slide" -> slideInHorizontally { it } togetherWith slideOutHorizontally { -it }
                                else -> EnterTransition.None togetherWith ExitTransition.None
                            }
                        },
                        label = "page", modifier = Modifier.weight(1f)
                    ) {
                        val text = pages.getOrElse(pageIndex) { "" }
                        // Highlight only when the spoken sentence is on this page.
                        val pageStart = chapter.text.indexOf(text.take(40)).coerceAtLeast(0)
                        val display = if (speakingSentence in sentences.indices) {
                            val s = sentences[speakingSentence]
                            if (s.start >= pageStart && s.start < pageStart + text.length)
                                highlightedText(text, listOf(Sentence(0, s.text, s.start - pageStart, s.end - pageStart)), 0)
                            else AnnotatedString(text)
                        } else AnnotatedString(text)
                        Text(
                            display, color = colors.fg,
                            fontSize = settings.fontSizeSp.sp,
                            lineHeight = (settings.fontSizeSp * settings.lineSpacing).sp,
                            fontFamily = readerFont(settings.fontChoice),
                            modifier = Modifier.fillMaxSize().padding(vertical = 16.dp)
                                .graphicsLayer { translationX = dragOffset }
                                .pageTurnGestures(
                                    onNext = { goNextPage() },
                                    onPrevious = { goPreviousPage() },
                                    onDragOffset = { dragOffset = it }
                                )
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { goPreviousPage() }) {
                            Text("Previous", color = colors.fg)
                        }
                        Text("Chapter ${chapterIndex + 1} · Page ${pageIndex + 1} of ${pages.size}",
                            color = colors.fg.copy(alpha = 0.7f), fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.CenterVertically))
                        TextButton(onClick = { goNextPage() }) {
                            Text("Next", color = colors.fg)
                        }
                    }
                }
            } else {
                val listState = rememberLazyListState(
                    initialFirstVisibleItemIndex =
                        (initialProgress.fractionInChapter * sentences.size)
                            .toInt().coerceIn(0, sentences.size.coerceAtLeast(0)))
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = settings.marginDp.dp),
                    contentPadding = PaddingValues(vertical = 16.dp)
                ) {
                    item {
                        Text(chapter.title, color = colors.fg, fontWeight = FontWeight.Bold,
                            fontSize = (settings.fontSizeSp + 4).sp,
                            fontFamily = readerFont(settings.fontChoice))
                        Spacer(Modifier.height(12.dp))
                    }
                    itemsIndexed(sentences) { index, sentence ->
                        Text(
                            sentence.text, color = colors.fg,
                            fontSize = settings.fontSizeSp.sp,
                            lineHeight = (settings.fontSizeSp * settings.lineSpacing).sp,
                            fontFamily = readerFont(settings.fontChoice),
                            modifier = Modifier.fillMaxWidth()
                                .background(if (index == speakingSentence) Color(0xFFFFE082) else Color.Transparent)
                                .padding(vertical = 2.dp)
                        )
                    }
                    item {
                        Row(Modifier.fillMaxWidth().padding(top = 24.dp),
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { if (chapterIndex > 0) { chapterIndex--; pageIndex = 0 } }) {
                                Text("Previous chapter", color = colors.fg)
                            }
                            TextButton(onClick = {
                                if (chapterIndex < book.chapters.lastIndex) {
                                    chapterIndex++; pageIndex = 0
                                }
                            }) { Text("Next chapter", color = colors.fg) }
                        }
                    }
                }
                var scrollReportedOnce by remember(book.id) { mutableStateOf(false) }
                LaunchedEffect(listState.firstVisibleItemIndex) {
                    if (!scrollReportedOnce) {
                        scrollReportedOnce = true
                        return@LaunchedEffect
                    }
                    if (sentences.isNotEmpty()) {
                        val fraction = listState.firstVisibleItemIndex.toDouble() / sentences.size
                        val approxPage = (fraction * pages.size).toInt()
                        onProgress(readerProgress(chapterIndex, approxPage,
                            pages.size, initialProgress))
                    }
                }
            }
        }
    }

    if (showSettings) {
        ReaderSettingsSheet(settings, onSettings) { showSettings = false }
    }
    if (showChapters) {
        ModalBottomSheet(onDismissRequest = { showChapters = false }) {
            Text("Chapters", fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.padding(16.dp))
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                itemsIndexed(book.chapters) { index, ch ->
                    ListItem(
                        headlineContent = { Text(ch.title.ifBlank { "Chapter ${index + 1}" }) },
                        modifier = Modifier.clickable {
                            chapterIndex = index; pageIndex = 0
                            showChapters = false
                        }
                    )
                }
            }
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
                        supportingContent = {
                            Text("Chapter ${bm.progress.chapterIndex + 1}")
                        },
                        trailingContent = {
                            TextButton(onClick = { onRemoveBookmark(bm) }) { Text("Remove") }
                        },
                        modifier = Modifier.clickable {
                            chapterIndex = bm.progress.chapterIndex
                            pageIndex = (bm.progress.page - 1).coerceAtLeast(0)
                            onJumpBookmark(bm); showBookmarks = false
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderSettingsSheet(
    settings: ReaderSettings,
    onSettings: (ReaderSettings) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(20.dp).fillMaxWidth()) {
            Text("Reading settings", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(12.dp))
            Text("Theme", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("light" to "Light", "dark" to "Dark", "sepia" to "Sepia", "black" to "True black")
                    .forEach { (key, label) ->
                        FilterChip(selected = settings.theme == key,
                            onClick = { onSettings(settings.copy(theme = key)) },
                            label = { Text(label) })
                    }
            }
            Spacer(Modifier.height(12.dp))
            Text("Mode", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = settings.paged,
                    onClick = { onSettings(settings.copy(paged = true)) }, label = { Text("Pages") })
                FilterChip(selected = !settings.paged,
                    onClick = { onSettings(settings.copy(paged = false)) }, label = { Text("Scroll") })
            }
            Spacer(Modifier.height(12.dp))
            Text("Page turn", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("none" to "None", "slide" to "Slide", "fade" to "Fade", "curl" to "Curl")
                    .forEach { (key, label) ->
                        FilterChip(selected = settings.animation == key,
                            onClick = { onSettings(settings.copy(animation = key)) },
                            label = { Text(label) })
                    }
            }
            Spacer(Modifier.height(12.dp))
            Text("Font", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("serif" to "Serif", "sans" to "Sans", "mono" to "Mono",
                    "calligraphy" to "Calligraphy").forEach { (key, label) ->
                    FilterChip(selected = settings.fontChoice == key,
                        onClick = { onSettings(settings.copy(fontChoice = key)) },
                        label = { Text(label, fontFamily = readerFont(key)) })
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Font size: ${settings.fontSizeSp.toInt()}")
            Slider(value = settings.fontSizeSp, valueRange = 13f..30f,
                onValueChange = { onSettings(settings.copy(fontSizeSp = it)) })
            Text("Line spacing: ${"%.1f".format(settings.lineSpacing)}")
            Slider(value = settings.lineSpacing, valueRange = 1.0f..2.2f,
                onValueChange = { onSettings(settings.copy(lineSpacing = it)) })
            Text("Margins: ${settings.marginDp}")
            Slider(value = settings.marginDp.toFloat(), valueRange = 8f..48f,
                onValueChange = { onSettings(settings.copy(marginDp = it.toInt())) })
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfReaderScreen(
    book: Book, initialPage: Int, settings: ReaderSettings,
    onBack: () -> Unit, onProgress: (Progress) -> Unit
) {
    val colors = readerColors(settings.theme)
    var page by remember(book.id) {
        mutableIntStateOf(initialPage.coerceIn(1, book.pageCount.coerceAtLeast(1)))
    }
    var dragOffset by remember(book.id) { mutableFloatStateOf(0f) }
    val bitmap = remember(book.id, page) { renderPdfPage(book.sourceUri, page - 1) }
    var reportedOnce by remember(book.id) { mutableStateOf(false) }
    LaunchedEffect(page) {
        if (!reportedOnce) { reportedOnce = true; return@LaunchedEffect }
        onProgress(Progress(page = page))
    }
    BackHandler { onBack() }
    fun goNext() { if (page < book.pageCount) page++ }
    fun goPrevious() { if (page > 1) page-- }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(book.title, maxLines = 1) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.bg, titleContentColor = colors.fg))
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().background(colors.bg),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), contentDescription = "Page $page",
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(12.dp)
                        .graphicsLayer { translationX = dragOffset }
                        .pageTurnGestures(
                            onNext = { goNext() },
                            onPrevious = { goPrevious() },
                            onDragOffset = { dragOffset = it }))
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("This page could not be shown.", color = colors.fg)
                }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { goPrevious() }) { Text("Previous", color = colors.fg) }
                Text("Page $page of ${book.pageCount.coerceAtLeast(1)}", color = colors.fg)
                TextButton(onClick = { goNext() }) { Text("Next", color = colors.fg) }
            }
        }
    }
}

fun renderPdfPage(path: String, index: Int): Bitmap? = runCatching {
    val file = File(path)
    if (!file.exists()) return null
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { renderer ->
            if (index !in 0 until renderer.pageCount) return null
            renderer.openPage(index).use { page ->
                val scale = 2
                val bmp = Bitmap.createBitmap(page.width * scale, page.height * scale,
                    Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }
}.getOrNull()
