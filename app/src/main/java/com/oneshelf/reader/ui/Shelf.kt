package com.oneshelf.reader.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oneshelf.reader.core.*
import java.io.File

/** One shelf card: a book, possibly paired with its other format. */
data class ShelfEntry(
    val book: Book, val paired: Book?,
    val matchedInText: Boolean = false, val snippet: String = ""
)

fun shelfEntries(state: LibraryState, query: String, filter: ShelfFilter): List<ShelfEntry> {
    val all = state.books + state.externalEntries
    val filtered = filterBooks(all, filter, state.pairings)
    // Library search ranks tokenized matches; browsing uses the chosen
    // sort (title / author / recent). Paired formats show once.
    val ordered: List<Pair<Book, LibrarySearchHit?>> =
        if (query.isBlank()) {
            sortBooks(filtered, shelfSortFrom(state.shelfSort)).map { it to null }
        } else {
            searchLibrary(filtered, query).map { it.book to it }
        }
    val seen = mutableSetOf<String>()
    val out = mutableListOf<ShelfEntry>()
    for ((b, hit) in ordered) {
        if (b.id in seen) continue
        val pairing = state.pairings.firstOrNull { it.ebookId == b.id || it.audiobookId == b.id }
        val other = pairing?.let { p ->
            all.firstOrNull { it.id == if (p.ebookId == b.id) p.audiobookId else p.ebookId }
        }
        val primary = if (other != null && b.kind == BookKind.AUDIOBOOK && other.kind == BookKind.EBOOK) other else b
        val secondary = if (primary == b) other else b
        seen += primary.id; secondary?.let { seen += it.id }
        out += ShelfEntry(primary, secondary,
            matchedInText = hit?.matchedInText == true,
            snippet = hit?.snippet ?: "")
    }
    return out
}

/** The book to offer as Continue reading: last opened, else the most
 *  recently progressed book with a real place saved. */
fun continueBook(state: LibraryState): Book? {
    val all = state.books + state.externalEntries
    state.lastOpenedBookId.takeIf { it.isNotBlank() }
        ?.let { id -> all.firstOrNull { it.id == id }?.let { return it } }
    return state.progress.entries
        .filter { (_, p) -> p.chapterIndex > 0 || p.page > 1 ||
            p.fractionInChapter > 0.01 || p.audioPositionMs > 0 }
        .maxByOrNull { it.value.updatedAt }
        ?.let { (id, _) -> all.firstOrNull { it.id == id } }
}

@Composable
fun CoverArt(book: Book, modifier: Modifier = Modifier) {
    val bitmap = remember(book.coverPath) {
        book.coverPath?.let { path ->
            runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), contentDescription = book.title,
            modifier = modifier.clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
    } else {
        val hue = (book.title.hashCode() and 0xFFFFFF) % 360
        val bg = Color.hsv(hue.toFloat(), 0.45f, 0.42f)
        Box(modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(10.dp)) {
            Column {
                Text(book.title, color = Color.White, fontWeight = FontWeight.Bold,
                    fontSize = 15.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(book.author, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShelfScreen(
    state: LibraryState,
    onOpen: (ShelfEntry) -> Unit,
    onImport: () -> Unit,
    onWatchedFolder: () -> Unit,
    onAddExternal: () -> Unit,
    onVoices: () -> Unit,
    onSettings: () -> Unit,
    onSources: () -> Unit = {},
    onFollows: () -> Unit = {},
    onSortChange: (ShelfSort) -> Unit = {},
    onContinue: (Book) -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ShelfFilter.ALL) }
    var grid by remember { mutableStateOf(true) }
    var menuOpen by remember { mutableStateOf(false) }
    val entries = remember(state, query, filter) { shelfEntries(state, query, filter) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("One Shelf", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = { grid = !grid }) { Text(if (grid) "List" else "Grid") }
                    Box {
                        TextButton(onClick = { menuOpen = true }) { Text("More") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Watched folder") },
                                onClick = { menuOpen = false; onWatchedFolder() })
                            DropdownMenuItem(text = { Text("Add external book") },
                                onClick = { menuOpen = false; onAddExternal() })
                            DropdownMenuItem(text = { Text("Find free books") },
                                onClick = { menuOpen = false; onSources() })
                            DropdownMenuItem(text = { Text("Following") },
                                onClick = { menuOpen = false; onFollows() })
                            DropdownMenuItem(text = { Text("Voices") },
                                onClick = { menuOpen = false; onVoices() })
                            DropdownMenuItem(text = { Text("Settings") },
                                onClick = { menuOpen = false; onSettings() })
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onImport) { Text("Import book") }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Search title or author") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            )
            // Free books, voices, and following live on the shelf
            // itself, never buried in the More menu (A54).
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = onSources, Modifier.weight(1.4f),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Find free books", maxLines = 1)
                }
                OutlinedButton(onClick = onVoices, Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Voices", maxLines = 1)
                }
                OutlinedButton(onClick = onFollows, Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Following", maxLines = 1)
                }
            }
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ShelfFilter.ALL to "All", ShelfFilter.EBOOKS to "Ebooks",
                    ShelfFilter.AUDIOBOOKS to "Audiobooks", ShelfFilter.EXTERNAL to "External"
                ).forEach { (f, label) ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(label) })
                }
            }
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Sort:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                listOf(
                    ShelfSort.RECENT to "Recent", ShelfSort.TITLE to "Title",
                    ShelfSort.AUTHOR to "Author"
                ).forEach { (sort, label) ->
                    FilterChip(
                        selected = shelfSortFrom(state.shelfSort) == sort,
                        onClick = { onSortChange(sort) },
                        label = { Text(label) })
                }
            }
            if (query.isNotBlank()) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (entries.isEmpty())
                            "No books in your library match \"$query\"."
                        else "${entries.size} ${if (entries.size == 1) "book" else "books"} match \"$query\"",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = { query = "" }) { Text("Clear search") }
                }
            }
            val resume = if (query.isBlank()) continueBook(state) else null
            if (resume != null && entries.isNotEmpty()) {
                val place = state.progress[resume.id]
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                        .clickable { onContinue(resume) }
                ) {
                    Row(
                        Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Continue reading", color = ShelfTeal,
                                fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(resume.title, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                when {
                                    resume.kind == BookKind.AUDIOBOOK ->
                                        "Listening place saved"
                                    place != null && place.page > 0 ->
                                        "Chapter ${place.chapterIndex + 1}, page ${place.page}"
                                    place != null && place.chapterIndex > 0 ->
                                        "Chapter ${place.chapterIndex + 1}"
                                    else -> "Pick up where you left off"
                                },
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = { onContinue(resume) }) { Text("Continue") }
                    }
                }
            }
            if (entries.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (query.isNotBlank()) {
                        Text("No matches in your library.",
                            fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text("Nothing on your shelf matches \"$query\". " +
                            "Try the author's last name or part of the title.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { query = "" }) { Text("Clear search") }
                    } else {
                        Text("Your shelf is empty.", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text("Import an ebook or audiobook file to get started.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = onImport) { Text("Import book") }
                    }
                }
            } else if (grid) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(entries, key = { it.book.id }) { entry ->
                        BookCard(entry, state, Modifier.clickable { onOpen(entry) })
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(entries, key = { it.book.id }) { entry ->
                        BookRow(entry, state, Modifier.clickable { onOpen(entry) })
                    }
                }
            }
        }
    }
}

@Composable
private fun entryBadges(entry: ShelfEntry): List<String> {
    val badges = mutableListOf<String>()
    if (entry.paired != null) badges += "Read + Listen"
    else badges += when (entry.book.kind) {
        BookKind.EBOOK -> "Ebook"
        BookKind.AUDIOBOOK -> "Audiobook"
        BookKind.EXTERNAL ->
            if (entry.book.externalService == ExternalService.ARCHIVE)
                "Borrowed · Internet Archive"
            else entry.book.externalService?.displayName ?: "External"
    }
    return badges
}

@Composable
fun BookCard(entry: ShelfEntry, state: LibraryState, modifier: Modifier = Modifier) {
    val book = entry.book
    val progress = progressFraction(book, state.progress[book.id])
    Column(modifier) {
        CoverArt(book, Modifier.fillMaxWidth().aspectRatio(0.68f))
        Spacer(Modifier.height(6.dp))
        Text(book.title, fontWeight = FontWeight.SemiBold, maxLines = 2,
            overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
        Text(book.author, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
        Text(entryBadges(entry).joinToString(" · "), color = ShelfTeal, fontSize = 12.sp,
            fontWeight = FontWeight.Medium)
        if (entry.matchedInText) {
            Text("Found in text", color = ShelfGold, fontSize = 12.sp,
                fontWeight = FontWeight.Bold)
            if (entry.snippet.isNotBlank())
                Text(entry.snippet, fontSize = 12.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (progress > 0f) {
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text("${(progress * 100).toInt()}%", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun BookRow(entry: ShelfEntry, state: LibraryState, modifier: Modifier = Modifier) {
    val book = entry.book
    val progress = progressFraction(book, state.progress[book.id])
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CoverArt(book, Modifier.width(56.dp).aspectRatio(0.68f))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(book.title, fontWeight = FontWeight.SemiBold, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Text(book.author, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            Text(entryBadges(entry).joinToString(" · "), color = ShelfTeal, fontSize = 12.sp)
            if (entry.matchedInText)
                Text("Found in text", color = ShelfGold, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold)
            if (progress > 0f) LinearProgressIndicator(progress = { progress },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}
