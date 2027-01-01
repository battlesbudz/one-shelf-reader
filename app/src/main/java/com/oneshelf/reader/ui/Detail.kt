package com.oneshelf.reader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oneshelf.reader.core.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailScreen(
    entry: ShelfEntry,
    state: LibraryState,
    onBack: () -> Unit,
    onRead: (Book) -> Unit,
    onListen: (Book) -> Unit,
    onReadAloud: (Book) -> Unit,
    onOpenExternal: (Book) -> Unit,
    onExternalProgress: (Book, Float) -> Unit,
    onPairWith: (Book) -> Unit,
    onUnpair: (Book) -> Unit,
    onRemove: (Book) -> Unit,
    onOpenLoanDetails: (Book) -> Unit = onOpenExternal
) {
    val book = entry.book
    val paired = entry.paired
    val ebook = when {
        book.kind == BookKind.EBOOK -> book
        paired?.kind == BookKind.EBOOK -> paired
        else -> null
    }
    val audio = when {
        book.kind == BookKind.AUDIOBOOK -> book
        paired?.kind == BookKind.AUDIOBOOK -> paired
        else -> null
    }
    var confirmRemove by remember { mutableStateOf(false) }
    var showPairPicker by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(book.title, maxLines = 1) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
        }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row {
                    CoverArt(book, Modifier.width(120.dp).aspectRatio(0.68f))
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(book.title, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        Text(book.author, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 16.sp)
                        Spacer(Modifier.height(8.dp))
                        val progress = progressFraction(book, state.progress[book.id])
                        if (progress > 0f) {
                            LinearProgressIndicator(progress = { progress },
                                modifier = Modifier.fillMaxWidth())
                            Text("${(progress * 100).toInt()}% through",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (paired != null) {
                            Text("Paired: reading and listening share one place.",
                                color = ShelfTeal, fontSize = 13.sp)
                        }
                    }
                }
            }
            if (book.kind == BookKind.EXTERNAL) {
                item {
                    val service = book.externalService
                    val borrowed = service == ExternalService.ARCHIVE
                    Button(onClick = { onOpenExternal(book) }, Modifier.fillMaxWidth()) {
                        Text(if (borrowed) "Read online in One Shelf"
                             else "Open in ${service?.displayName ?: "its app"}")
                    }
                    if (borrowed) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Borrowed from Internet Archive. Reading here " +
                                "shows pictures of the printed pages, like " +
                                "photos you scroll and zoom. The words do " +
                                "not reflow like a normal ebook. Sign in " +
                                "there with your own account. Borrowed " +
                                "books are not downloaded into One Shelf. " +
                                "When the loan ends, that page shows the " +
                                "loan state and you can borrow again.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp)
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { onOpenLoanDetails(book) },
                            Modifier.fillMaxWidth()) {
                            Text("Get reflowable copy (14-day loan)")
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Want real ebook text that reflows? A 14-day " +
                                "loan can also download a locked EPUB file " +
                                "from Archive.org. That file only opens in " +
                                "a reader app made for library loans, like " +
                                "Cantook. It stops working when the loan " +
                                "ends. One Shelf cannot open that locked " +
                                "file itself. This button opens the " +
                                "Archive.org page where that download lives. " +
                                "The same title in Libby or your library " +
                                "app may also read reflowed there.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(12.dp))
                    var fraction by remember(book.id) {
                        mutableFloatStateOf(progressFraction(book, state.progress[book.id]))
                    }
                    Text("Your progress: ${(fraction * 100).toInt()}%")
                    Slider(value = fraction, valueRange = 0f..1f,
                        onValueChange = { fraction = it },
                        onValueChangeFinished = { onExternalProgress(book, fraction) })
                }
            } else {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (ebook != null) {
                            Button(onClick = { onRead(ebook) }, Modifier.fillMaxWidth()) {
                                Text("Read")
                            }
                            OutlinedButton(onClick = { onReadAloud(ebook) }, Modifier.fillMaxWidth()) {
                                Text("Read aloud")
                            }
                        }
                        if (audio != null) {
                            Button(onClick = { onListen(audio) }, Modifier.fillMaxWidth()) {
                                Text("Listen")
                            }
                        }
                    }
                }
                item {
                    if (paired != null) {
                        OutlinedButton(onClick = { onUnpair(book) }) { Text("Unpair formats") }
                    } else {
                        OutlinedButton(onClick = { showPairPicker = true }) {
                            Text("Pair with another format")
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = { confirmRemove = true }) {
                    Text("Remove from shelf", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove \"${book.title}\"?") },
            text = { Text("It leaves your shelf. The file copy inside the app is kept until you remove it from storage.") },
            confirmButton = {
                TextButton(onClick = { confirmRemove = false; onRemove(book) }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text("Keep") }
            }
        )
    }
    if (showPairPicker) {
        val wantKind = if (book.kind == BookKind.EBOOK) BookKind.AUDIOBOOK else BookKind.EBOOK
        val options = state.books.filter { it.kind == wantKind }
        ModalBottomSheet(onDismissRequest = { showPairPicker = false }) {
            Text("Pair with", fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.padding(16.dp))
            if (options.isEmpty()) Text("No matching format on your shelf yet.",
                Modifier.padding(16.dp))
            options.forEach { option ->
                ListItem(
                    headlineContent = { Text(option.title) },
                    supportingContent = { Text(option.author) },
                    modifier = Modifier.clickableNoRipple {
                        showPairPicker = false; onPairWith(option)
                    }
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(onClick = onClick))

@Composable
fun PairingPromptCard(prompt: PairPrompt, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(20.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Same book?", fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(
                "\"${prompt.ebook.title}\" by ${prompt.ebook.author} and " +
                    "\"${prompt.audiobook.title}\" by ${prompt.audiobook.author} " +
                    "look like the same book. Pair them so reading and " +
                    "listening share one place?"
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Not the same") }
                Button(onClick = onConfirm) { Text("Pair them") }
            }
        }
    }
}

@Composable
fun PairingPromptDialog(
    prompt: PairPrompt,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Same book?") },
        text = {
            Text(
                "\"${prompt.ebook.title}\" by ${prompt.ebook.author} and " +
                    "\"${prompt.audiobook.title}\" by ${prompt.audiobook.author} " +
                    "look like the same book. Pair them so reading and " +
                    "listening share one place?"
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Pair them") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not the same") } }
    )
}

@Composable
fun AddExternalDialog(
    onDismiss: () -> Unit,
    onAdd: (String, String, ExternalService, Float) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("") }
    var service by remember { mutableStateOf(ExternalService.AUDIBLE) }
    var fraction by remember { mutableFloatStateOf(0f) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add external book") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Title") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(author, { author = it }, label = { Text("Author") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Where it lives", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExternalService.entries.filter { it != ExternalService.ARCHIVE }.forEach { s ->
                        FilterChip(selected = service == s, onClick = { service = s },
                            label = { Text(s.displayName) })
                    }
                }
                Text("Progress: ${(fraction * 100).toInt()}%")
                Slider(value = fraction, valueRange = 0f..1f, onValueChange = { fraction = it })
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(title, author, service, fraction) }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    readerSettings: ReaderSettings,
    onBack: () -> Unit,
    onReaderSettings: (ReaderSettings) -> Unit,
    onVoices: () -> Unit,
    onWatchedFolder: () -> Unit,
    watchedFolderLabel: String?
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings", fontWeight = FontWeight.Bold) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
        }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text("Reading", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("Theme, pages or scroll, page turn, font and size are " +
                    "adjusted inside the reader with the Aa button, and they " +
                    "are remembered here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Text("Current: ${readerColors(readerSettings.theme).name}, " +
                    if (readerSettings.paged) "pages" else "scroll")
            }
            item {
                ListItem(headlineContent = { Text("Voices") },
                    supportingContent = { Text("Read-aloud voice and downloadable packs") },
                    modifier = Modifier.clickableNoRipple(onVoices))
            }
            item {
                ListItem(headlineContent = { Text("Watched folder") },
                    supportingContent = {
                        Text(watchedFolderLabel ?: "Pick a folder; new book files in it join your shelf")
                    },
                    modifier = Modifier.clickableNoRipple(onWatchedFolder))
            }
            item {
                Spacer(Modifier.height(12.dp))
                Text("About", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("One Shelf keeps your books on this device. No account, " +
                    "no store, nothing leaves the phone except downloads you start.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
