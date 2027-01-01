package com.oneshelf.reader

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.oneshelf.reader.core.*
import com.oneshelf.reader.player.PlaybackService
import com.oneshelf.reader.ui.*
import com.oneshelf.reader.voice.EngineChoice
import com.oneshelf.reader.voice.PiperVoiceEngine
import com.oneshelf.reader.voice.SystemTtsEngine
import com.oneshelf.reader.voice.VoiceEngine
import com.oneshelf.reader.voice.VoicePack
import com.oneshelf.reader.voice.VoicePlaybackState
import com.oneshelf.reader.voice.decideReadAloudEngine
import com.oneshelf.reader.voice.installVoicePack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Shelf : Screen
    data class Detail(val bookId: String) : Screen
    data class Reader(val bookId: String) : Screen
    data class Player(val bookId: String) : Screen
    data class BorrowedReader(val bookId: String,
                              val details: Boolean = false) : Screen
    data object Voices : Screen
    data object Settings : Screen
    data object Sources : Screen
    data object Follows : Screen
}

private val screenSaver = Saver<Screen, String>(
    save = { screen ->
        when (screen) {
            is Screen.Shelf -> "shelf"
            is Screen.Detail -> "detail:${screen.bookId}"
            is Screen.Reader -> "reader:${screen.bookId}"
            is Screen.Player -> "player:${screen.bookId}"
            is Screen.BorrowedReader ->
                if (screen.details) "borrowed-details:${screen.bookId}"
                else "borrowed:${screen.bookId}"
            is Screen.Voices -> "voices"
            is Screen.Settings -> "settings"
            is Screen.Sources -> "sources"
            is Screen.Follows -> "follows"
        }
    },
    restore = { key ->
        when {
            key.startsWith("detail:") -> Screen.Detail(key.removePrefix("detail:"))
            key.startsWith("reader:") -> Screen.Reader(key.removePrefix("reader:"))
            key.startsWith("player:") -> Screen.Player(key.removePrefix("player:"))
            key.startsWith("borrowed-details:") ->
                Screen.BorrowedReader(key.removePrefix("borrowed-details:"), details = true)
            key.startsWith("borrowed:") -> Screen.BorrowedReader(key.removePrefix("borrowed:"))
            key == "voices" -> Screen.Voices
            key == "settings" -> Screen.Settings
            key == "sources" -> Screen.Sources
            key == "follows" -> Screen.Follows
            else -> Screen.Shelf
        }
    }
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { OneShelfTheme { App() } }
    }
}

@Composable
fun App(vm: AppViewModel = viewModel()) {
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    val message by vm.message.collectAsState()
    val pairPrompt by vm.pairPrompt.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // Screen survives leaving/returning and process death: reopening
    // the app returns to the book/screen left open, not the shelf.
    var screen by rememberSaveable(stateSaver = screenSaver) {
        mutableStateOf<Screen>(Screen.Shelf)
    }
    var showAddExternal by remember { mutableStateOf(false) }
    var speakingSentence by remember { mutableIntStateOf(-1) }
    var voiceState by remember { mutableStateOf(VoicePlaybackState.IDLE) }
    var previewState by remember { mutableStateOf(VoicePlaybackState.IDLE) }
    var activeEngine by remember { mutableStateOf<VoiceEngine?>(null) }
    val tts = remember { SystemTtsEngine(context) }
    val voicesDir = remember { File(context.filesDir, "voices") }
    var piper by remember { mutableStateOf<PiperVoiceEngine?>(null) }
    var piperPackId by remember { mutableStateOf<String?>(null) }
    var voiceSpeed by remember {
        mutableFloatStateOf(
            context.getSharedPreferences("oneshelf", 0).getFloat("voiceSpeed", 1f))
    }
    DisposableEffect(Unit) {
        onDispose { tts.shutdown(); piper?.shutdown() }
    }

    fun piperFor(choice: EngineChoice.Piper): PiperVoiceEngine {
        val existing = piper
        if (existing != null && piperPackId == choice.pack.id) return existing
        existing?.shutdown()
        return PiperVoiceEngine(choice.pack, choice.modelDir).also {
            piper = it; piperPackId = choice.pack.id
        }
    }

    fun stopReadAloud() {
        activeEngine?.stop(); tts.stop(); piper?.stop()
        speakingSentence = -1; voiceState = VoicePlaybackState.IDLE
        previewState = VoicePlaybackState.IDLE
    }
    fun pauseReadAloud() { activeEngine?.pause() }
    fun resumeReadAloud() { activeEngine?.resume() }

    // Backgrounding pauses the voice (never trapped speech) and flushes
    // the saved place to disk immediately.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                if (voiceState == VoicePlaybackState.SPEAKING) pauseReadAloud()
                vm.flushProgress()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future: ListenableFuture<MediaController> =
            MediaController.Builder(context, token).buildAsync()
        future.addListener({ runCatching { controller = future.get() } },
            MoreExecutors.directExecutor())
        onDispose {
            controller?.release()
            MediaController.releaseFuture(future)
        }
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it, duration = SnackbarDuration.Long)
            vm.message.value = null
        }
    }

    fun displayName(uri: Uri): String {
        var name = uri.lastPathSegment ?: "book"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) name = cursor.getString(idx) ?: name
        }
        return name
    }

    fun importUri(uri: Uri) {
        scope.launch {
            val name = displayName(uri)
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.readBytes() }.getOrNull()
            }
            if (bytes == null) vm.message.value = "That file could not be opened."
            else vm.importBytes(name, bytes, uri.toString())
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> uris.forEach(::importUri) }

    var watchedLabel by remember {
        mutableStateOf(context.getSharedPreferences("oneshelf", 0).getString("watchedLabel", null))
    }

    fun scanWatchedFolder(treeUri: Uri) {
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                val root = DocumentFile.fromTreeUri(context, treeUri)
                val files = mutableListOf<DocumentFile>()
                fun walk(dir: DocumentFile?, depth: Int) {
                    if (dir == null || depth > 3) return
                    dir.listFiles().forEach { f ->
                        if (f.isDirectory) walk(f, depth + 1)
                        else {
                            val name = f.name?.lowercase() ?: ""
                            if (name.endsWith(".epub") || name.endsWith(".pdf") ||
                                name.endsWith(".mp3") || name.endsWith(".m4b") ||
                                name.endsWith(".zip")
                            ) files += f
                        }
                    }
                }
                walk(root, 0)
                files
            }
            if (found.isEmpty()) vm.message.value = "No book files found in that folder yet."
            else {
                vm.message.value = "Checking ${found.size} book files…"
                found.forEach { importUri(it.uri) }
            }
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val label = DocumentFile.fromTreeUri(context, uri)?.name ?: "Watched folder"
            watchedLabel = label
            context.getSharedPreferences("oneshelf", 0).edit()
                .putString("watchedUri", uri.toString())
                .putString("watchedLabel", label).apply()
            scanWatchedFolder(uri)
        }
    }

    LaunchedEffect(Unit) {
        val saved = context.getSharedPreferences("oneshelf", 0).getString("watchedUri", null)
        if (saved != null) scanWatchedFolder(Uri.parse(saved))
    }

    fun openExternal(book: Book) {
        // Borrowed loans read online inside One Shelf (A55).
        if (book.externalService == ExternalService.ARCHIVE) {
            vm.setLastOpened(book.id)
            screen = Screen.BorrowedReader(book.id)
            return
        }
        val pkg = book.externalService?.packageName ?: return
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) context.startActivity(intent)
        else vm.message.value = "That app is not installed on this device."
    }

    fun readAloud(book: Book, chapterIndex: Int) {
        val chapter = book.chapters.getOrNull(chapterIndex) ?: return
        val sentences = segmentSentences(chapter.text)
        val gender = state.voiceChoice.ifBlank { "female" }
        stopReadAloud()
        // Controls show immediately: state is set before the engine
        // starts, not when its first callback arrives.
        voiceState = VoicePlaybackState.SPEAKING
        val onState: (VoicePlaybackState) -> Unit = { next ->
            voiceState = next
            if (next == VoicePlaybackState.IDLE) speakingSentence = -1
        }
        when (val choice = decideReadAloudEngine(gender, voicesDir)) {
            is EngineChoice.Piper -> {
                val engine = piperFor(choice)
                engine.speed = voiceSpeed
                activeEngine = engine
                engine.speakSentences(sentences, 0,
                    onSentence = { speakingSentence = it },
                    onState = onState)
            }
            is EngineChoice.SystemVoice -> {
                // Never a silent swap: say plainly why the system voice speaks.
                vm.message.value = choice.reason
                tts.selectGender(gender)
                tts.setSpeed(voiceSpeed)
                activeEngine = tts
                tts.speakSentences(sentences, 0,
                    onSentence = { speakingSentence = it },
                    onState = onState)
            }
        }
        vm.setLastOpened(book.id)
        screen = Screen.Reader(book.id)
    }

    fun previewVoice(gender: String) {
        stopReadAloud()
        previewState = VoicePlaybackState.SPEAKING
        val onState: (VoicePlaybackState) -> Unit = { previewState = it }
        when (val choice = decideReadAloudEngine(gender, voicesDir)) {
            is EngineChoice.Piper -> {
                val engine = piperFor(choice)
                engine.speed = voiceSpeed
                activeEngine = engine
                engine.preview(VOICE_PREVIEW_TEXT, onState)
            }
            is EngineChoice.SystemVoice -> {
                vm.message.value = choice.reason
                tts.selectGender(gender)
                tts.setSpeed(voiceSpeed)
                activeEngine = tts
                tts.preview(VOICE_PREVIEW_TEXT, onState)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        when (val current = screen) {
            is Screen.Shelf -> ShelfScreen(
                state = state,
                onOpen = { entry -> vm.setLastOpened(entry.book.id); screen = Screen.Detail(entry.book.id) },
                onImport = {
                    importLauncher.launch(arrayOf(
                        "application/epub+zip", "application/pdf",
                        "audio/mpeg", "audio/mp4", "audio/x-m4b", "*/*"))
                },
                onWatchedFolder = { folderLauncher.launch(null) },
                onAddExternal = { showAddExternal = true },
                onVoices = { screen = Screen.Voices },
                onSettings = { screen = Screen.Settings },
                onSources = { screen = Screen.Sources },
                onFollows = { screen = Screen.Follows },
                onSortChange = { vm.setShelfSort(it) },
                onContinue = { book ->
                    vm.setLastOpened(book.id)
                    screen = when {
                        book.kind == BookKind.AUDIOBOOK -> Screen.Player(book.id)
                        book.externalService == ExternalService.ARCHIVE ->
                            Screen.BorrowedReader(book.id)
                        book.kind == BookKind.EXTERNAL -> Screen.Detail(book.id)
                        else -> Screen.Reader(book.id)
                    }
                }
            )
            is Screen.Detail -> {
                val book = vm.book(current.bookId)
                if (book == null) screen = Screen.Shelf
                else BookDetailScreen(
                    entry = ShelfEntry(book, vm.pairedWith(book)), state = state,
                    onBack = { screen = Screen.Shelf },
                    onRead = { vm.setLastOpened(it.id); screen = Screen.Reader(it.id) },
                    onListen = { vm.setLastOpened(it.id); screen = Screen.Player(it.id) },
                    onReadAloud = { b ->
                        readAloud(b, (state.progress[b.id] ?: Progress()).chapterIndex)
                    },
                    onOpenExternal = ::openExternal,
                    onOpenLoanDetails = { b ->
                        vm.setLastOpened(b.id)
                        screen = Screen.BorrowedReader(b.id, details = true)
                    },
                    onExternalProgress = { b, f -> vm.setExternalProgress(b.id, f) },
                    onPairWith = { other ->
                        if (book.kind == BookKind.EBOOK) vm.manualPair(book.id, other.id)
                        else vm.manualPair(other.id, book.id)
                    },
                    onUnpair = { vm.unpair(it) },
                    onRemove = { vm.removeBook(it); screen = Screen.Shelf }
                )
            }
            is Screen.BorrowedReader -> {
                val book = vm.book(current.bookId)
                if (book == null) screen = Screen.Shelf
                else BorrowedReaderScreen(
                    book = book,
                    onBack = { screen = Screen.Detail(book.id) },
                    startAtDetails = current.details)
            }
            is Screen.Reader -> {
                val book = vm.book(current.bookId)
                when {
                    book == null -> screen = Screen.Shelf
                    book.pageCount > 0 && book.chapters.isEmpty() -> PdfReaderScreen(
                        book = book,
                        initialPage = state.progress[book.id]?.page ?: 1,
                        settings = state.readerSettings,
                        onBack = { stopReadAloud(); screen = Screen.Detail(book.id) },
                        onProgress = { vm.setProgress(book.id, it) }
                    )
                    else -> ReaderScreen(
                        book = book,
                        settings = state.readerSettings,
                        initialProgress = state.progress[book.id] ?: Progress(),
                        bookmarks = state.bookmarks.filter { it.bookId == book.id },
                        speakingSentence = speakingSentence,
                        voiceState = voiceState,
                        onPauseVoice = { pauseReadAloud() },
                        onResumeVoice = { resumeReadAloud() },
                        onBack = { stopReadAloud(); screen = Screen.Detail(book.id) },
                        onProgress = { vm.setProgress(book.id, it) },
                        onSettings = { vm.setReaderSettings(it) },
                        onAddBookmark = {
                            val p = state.progress[book.id] ?: Progress()
                            vm.addBookmark(book,
                                book.chapters.getOrNull(p.chapterIndex)?.title ?: "Bookmark")
                        },
                        onJumpBookmark = { vm.setProgress(book.id, it.progress) },
                        onRemoveBookmark = { vm.removeBookmark(it) },
                        onListen = vm.pairedWith(book)?.let { audio ->
                            { vm.syncTextToAudio(book); screen = Screen.Player(audio.id) }
                        },
                        onReadAloud = { chapterIndex -> readAloud(book, chapterIndex) },
                        onStopReadAloud = { stopReadAloud() }
                    )
                }
            }
            is Screen.Player -> {
                val book = vm.book(current.bookId)
                if (book == null) screen = Screen.Shelf
                else PlayerHost(
                    book = book, vm = vm, state = state, controller = controller,
                    onBack = { screen = Screen.Detail(book.id) },
                    onRead = vm.pairedWith(book)?.let { ebook ->
                        { screen = Screen.Reader(ebook.id) }
                    }
                )
            }
            is Screen.Voices -> {
                var downloading by remember { mutableStateOf<String?>(null) }
                var progress by remember { mutableFloatStateOf(0f) }
                var packStates by remember {
                    mutableStateOf(currentPackStates(voicesDir))
                }
                val gender = state.voiceChoice.ifBlank { "female" }
                val engineStatus = when (val choice =
                    decideReadAloudEngine(gender, voicesDir)) {
                    is EngineChoice.Piper ->
                        "Offline voice ready: ${choice.pack.name}. " +
                            "It speaks read-aloud with no connection."
                    is EngineChoice.SystemVoice -> choice.reason
                }
                VoicesScreen(
                    voiceChoice = state.voiceChoice,
                    engineStatus = engineStatus,
                    packStates = packStates,
                    downloadingPack = downloading,
                    downloadProgress = progress,
                    speed = voiceSpeed,
                    onBack = { screen = Screen.Shelf },
                    onPickGender = { picked -> vm.setVoiceChoice(picked) },
                    onPreview = { picked -> previewVoice(picked) },
                    previewState = previewState,
                    onStopPreview = { stopReadAloud() },
                    onSpeed = { speed ->
                        voiceSpeed = speed
                        context.getSharedPreferences("oneshelf", 0).edit()
                            .putFloat("voiceSpeed", speed).apply()
                    },
                    onDownloadPack = { pack: VoicePack ->
                        downloading = pack.id; progress = 0f
                        scope.launch {
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    installVoicePack(pack, voicesDir) { p ->
                                        scope.launch { progress = p }
                                    }
                                }
                            }
                            downloading = null
                            packStates = currentPackStates(voicesDir)
                            vm.message.value = result.fold(
                                onSuccess = {
                                    "${pack.name} downloaded, checked, and ready to use offline."
                                },
                                onFailure = { error ->
                                    error.message
                                        ?: "That download did not finish. Check your connection and try again."
                                }
                            )
                        }
                    }
                )
            }
            is Screen.Settings -> SettingsScreen(
                readerSettings = state.readerSettings,
                onBack = { screen = Screen.Shelf },
                onReaderSettings = { vm.setReaderSettings(it) },
                onVoices = { screen = Screen.Voices },
                onWatchedFolder = { folderLauncher.launch(null) },
                watchedFolderLabel = watchedLabel
            )
            is Screen.Sources -> SourcesHost(vm = vm, state = state,
                onBack = { screen = Screen.Shelf })
            is Screen.Follows -> FollowsHost(vm = vm, state = state,
                onBack = { screen = Screen.Shelf })
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).padding(16.dp))
    }

    if (showAddExternal) {
        AddExternalDialog(
            onDismiss = { showAddExternal = false },
            onAdd = { title, author, service, fraction ->
                showAddExternal = false
                vm.addExternal(title, author, service, fraction)
            }
        )
    }
    pairPrompt?.let { prompt ->
        PairingPromptDialog(
            prompt = prompt,
            onConfirm = { vm.confirmPair(prompt) },
            onDismiss = { vm.dismissPairPrompt() }
        )
    }
}

@Composable
fun PlayerHost(
    book: Book, vm: AppViewModel, state: LibraryState,
    controller: MediaController?, onBack: () -> Unit, onRead: (() -> Unit)?
) {
    val playerSettings = state.playerSettings[book.id] ?: PlayerSettings()
    var isPlaying by remember(book.id) { mutableStateOf(false) }
    var positionMs by remember(book.id) {
        mutableLongStateOf(state.progress[book.id]?.audioPositionMs ?: 0L)
    }
    var sleepLabel by remember(book.id) { mutableStateOf("Off") }
    var sleepDeadline by remember(book.id) { mutableLongStateOf(0L) }
    var loadedFor by remember { mutableStateOf<String?>(null) }

    val chapterFiles = book.chapters.filter { it.audioFile.isNotBlank() }
    fun seekGlobal(c: MediaController, ms: Long) {
        if (chapterFiles.isNotEmpty()) {
            val (window, offset) = playlistSeekTarget(book.chapters, ms)
            c.seekTo(window, offset)
        } else c.seekTo(ms)
    }

    LaunchedEffect(controller, book.id) {
        val c = controller ?: return@LaunchedEffect
        if (loadedFor != book.id) {
            val metadata = MediaMetadata.Builder()
                .setTitle(book.title).setArtist(book.author).build()
            if (chapterFiles.isNotEmpty()) {
                // Zip-imported audiobook: one media item per chapter file,
                // queued in chapter order; position stays global.
                val items = chapterFiles.map { chapter ->
                    MediaItem.Builder()
                        .setUri(Uri.fromFile(File(chapter.audioFile)))
                        .setMediaMetadata(
                            MediaMetadata.Builder().setTitle(chapter.title)
                                .setArtist(book.author).setAlbumTitle(book.title).build())
                        .build()
                }
                val (window, offset) = playlistSeekTarget(book.chapters, positionMs)
                c.setMediaItems(items, window, offset)
            } else {
                val item = MediaItem.Builder()
                    .setUri(Uri.fromFile(File(book.sourceUri)))
                    .setMediaMetadata(metadata)
                    .build()
                c.setMediaItem(item, positionMs)
            }
            c.setPlaybackSpeed(playerSettings.speed)
            c.prepare()
            loadedFor = book.id
        }
    }

    LaunchedEffect(controller, book.id) {
        while (true) {
            delay(500)
            val c = controller ?: continue
            isPlaying = c.isPlaying
            val global = if (chapterFiles.isNotEmpty())
                playlistPositionMs(book.chapters, c.currentMediaItemIndex, c.currentPosition)
            else c.currentPosition
            if (global > 0) positionMs = global
            if (sleepDeadline > 0 && System.currentTimeMillis() >= sleepDeadline) {
                c.pause(); sleepDeadline = 0; sleepLabel = "Off"
            }
            if (isPlaying) {
                val idx = book.chapters.indexOfLast { positionMs >= it.audioStartMs }
                    .coerceAtLeast(0)
                vm.setProgress(book.id, Progress(idx, 0.0, positionMs))
            }
        }
    }

    DisposableEffect(book.id) {
        onDispose {
            val idx = book.chapters.indexOfLast { positionMs >= it.audioStartMs }
                .coerceAtLeast(0)
            vm.setProgress(book.id, Progress(idx, 0.0, positionMs))
        }
    }

    val chapterIndex = book.chapters.indexOfLast { positionMs >= it.audioStartMs }
        .coerceAtLeast(0)

    PlayerScreen(
        state = PlayerUiState(
            book = book, isPlaying = isPlaying, positionMs = positionMs,
            durationMs = book.durationMs, chapterIndex = chapterIndex,
            speed = playerSettings.speed, sleepLabel = sleepLabel,
            paired = vm.pairedWith(book) != null
        ),
        playerSettings = playerSettings,
        bookmarks = state.bookmarks.filter { it.bookId == book.id },
        onBack = onBack,
        onPlayPause = {
            val c = controller
            if (c == null) {
                vm.message.value = "The player is still starting. Try again in a moment."
            } else {
                if (c.isPlaying) c.pause() else c.play()
                isPlaying = !isPlaying
            }
        },
        onSeek = { ms -> positionMs = ms; controller?.let { seekGlobal(it, ms) } },
        onSkip = { delta ->
            val target = (positionMs + delta).coerceIn(0, book.durationMs.coerceAtLeast(0))
            positionMs = target; controller?.let { seekGlobal(it, target) }
        },
        onChapter = { index ->
            val start = book.chapters.getOrNull(index)?.audioStartMs ?: 0L
            positionMs = start; controller?.let { seekGlobal(it, start) }
        },
        onSpeed = { speed ->
            controller?.setPlaybackSpeed(speed)
            vm.setPlayerSettings(book.id, playerSettings.copy(speed = speed))
        },
        onSleep = { label ->
            sleepLabel = label
            sleepDeadline = when (label) {
                "15 min" -> System.currentTimeMillis() + 15 * 60_000L
                "30 min" -> System.currentTimeMillis() + 30 * 60_000L
                "45 min" -> System.currentTimeMillis() + 45 * 60_000L
                "60 min" -> System.currentTimeMillis() + 60 * 60_000L
                "End of chapter" -> {
                    val end = book.chapters.getOrNull(chapterIndex)?.audioEndMs ?: 0L
                    if (end > positionMs) System.currentTimeMillis() + (end - positionMs) else 0L
                }
                else -> 0L
            }
        },
        onAddBookmark = { vm.addBookmark(book, "At ${formatMs(positionMs)}") },
        onRead = onRead?.let { read ->
            { vm.syncAudioToText(book, positionMs); read() }
        },
        onSyncHere = if (vm.pairedWith(book) != null) {
            { vm.pinSyncHere(book, positionMs) }
        } else null
    )
}
