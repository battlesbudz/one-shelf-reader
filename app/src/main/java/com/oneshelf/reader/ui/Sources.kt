package com.oneshelf.reader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.oneshelf.reader.core.LibraryState
import com.oneshelf.reader.core.sources.*
import com.oneshelf.reader.net.fetch
import com.oneshelf.reader.net.fetchSearchText
import com.oneshelf.reader.net.fetchText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREFS = "oneshelf-sources"

fun loadSources(context: Context): List<BookSource> {
    val saved = context.getSharedPreferences(PREFS, 0).getString("sources", null)
    if (saved.isNullOrBlank()) return defaultBookSources()
    val parsed = runCatching { importSourcesJson(saved) }.getOrDefault(emptyList())
    return parsed.ifEmpty { defaultBookSources() }
}

fun saveSources(context: Context, sources: List<BookSource>) {
    context.getSharedPreferences(PREFS, 0).edit()
        .putString("sources", exportSourcesJson(sources)).apply()
}

/** One source's search outcome: results, or a plain named error.
 *  Failures are never swallowed as an empty list (2027-01-01 fix). */
data class SourceSearchOutcome(
    val source: BookSource,
    val results: List<SourceResult> = emptyList(),
    val error: String = ""
)

suspend fun searchOneSource(source: BookSource, query: String): SourceSearchOutcome =
    withContext(Dispatchers.IO) {
        try {
            val outcome = withTimeoutOrNull(30_000) { searchOneSourceInner(source, query) }
            outcome ?: SourceSearchOutcome(source, error =
                "${source.name} took too long to answer and was skipped.")
        } catch (e: Exception) {
            SourceSearchOutcome(source,
                error = sourceErrorMessage(source.name, null, e))
        }
    }

private fun searchOneSourceInner(source: BookSource, query: String): SourceSearchOutcome {
    fun outcome(results: List<SourceResult>, status: Int? = 200) =
        SourceSearchOutcome(source, results,
            if (results.isEmpty()) sourceErrorMessage(source.name, status, null)
            else "")
    return when (source.builtinKey) {
        "gutenberg" -> {
            val fetched = fetchSearchText(searchUrlFor(source, query)!!)
            outcome(if (fetched.ok) parseGutendex(fetched.text) else emptyList(),
                fetched.status)
        }
        "librivox" -> {
            // LibriVox title search needs a near-exact title and
            // answers 404 for partials; fall back to author search.
            val byTitle = fetchSearchText(searchUrlFor(source, query)!!)
            if (byTitle.ok) outcome(parseLibriVox(byTitle.text), byTitle.status)
            else {
                val byAuthor = fetchSearchText(
                    "https://librivox.org/api/feed/audiobooks/?format=json&extended=1&author=" +
                        percentEncode(query.trim()))
                outcome(if (byAuthor.ok) parseLibriVox(byAuthor.text)
                    else emptyList(), byAuthor.status)
            }
        }
        "open-library" -> {
            val fetched = fetchSearchText(searchUrlFor(source, query)!!)
            outcome(if (fetched.ok) parseOpenLibrary(fetched.text) else emptyList(),
                fetched.status)
        }
        "wikisource" -> {
            val fetched = fetchSearchText(searchUrlFor(source, query)!!)
            outcome(if (fetched.ok) parseWikisource(fetched.text) else emptyList(),
                fetched.status)
        }
        "standard-ebooks", "feedbooks", "unglue-it" -> {
            val feed = fetchSearchText(source.url)
            if (!feed.ok) outcome(emptyList(), feed.status)
            else {
                val parsed = parseOpds(feed.text, source.name, source.url)
                val template = parsed.searchTemplate
                if (template != null) {
                    val searchFeed = fetchSearchText(
                        expandOpdsSearchTemplate(template, query))
                    outcome(if (searchFeed.ok)
                        parseOpds(searchFeed.text, source.name, source.url).results
                    else parsed.results.filter { it.title.contains(query, true) },
                        searchFeed.status)
                } else outcome(parsed.results.filter {
                    it.title.contains(query, true) || it.author.contains(query, true)
                })
            }
        }
        else -> when (source.kind) {
            SourceKind.OPDS -> {
                val feed = fetchSearchText(source.url)
                if (!feed.ok) outcome(emptyList(), feed.status)
                else {
                    val parsed = parseOpds(feed.text, source.name, source.url)
                    val template = parsed.searchTemplate
                    if (template != null) {
                        val searchFeed = fetchSearchText(
                            expandOpdsSearchTemplate(template, query))
                        outcome(if (searchFeed.ok)
                            parseOpds(searchFeed.text, source.name, source.url).results
                        else parsed.results, searchFeed.status)
                    } else outcome(parsed.results.filter {
                        it.title.contains(query, true) ||
                            it.author.contains(query, true)
                    })
                }
            }
            SourceKind.RSS -> {
                val feed = fetchSearchText(source.url)
                outcome(if (feed.ok) parseRss(feed.text, source.name, source.url)
                    .filter {
                        it.title.contains(query, true) ||
                            it.author.contains(query, true)
                    } else emptyList(), feed.status)
            }
            else -> outcome(emptyList())
        }
    }
}

fun parseWikisource(json: String): List<SourceResult> {
    // MediaWiki list=search results: {"query":{"search":[{"title":...}]}}
    val titles = Regex("\"title\"\\s*:\\s*\"([^\"]+)\"").findAll(json)
        .map { it.groupValues[1] }.filter { !it.contains("Wikisource") }.take(20)
    return titles.map { title ->
        val slug = title.replace(' ', '_')
        SourceResult(
            title = title, author = "", format = "EPUB",
            downloadUrl = "https://en.wikisource.org/api/rest_v1/page/pdf/$slug",
            sourceName = "Wikisource", borrowOnly = false,
            summary = "Read online or save the PDF."
        )
    }.toList()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesHost(vm: AppViewModel, state: LibraryState, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf(loadSources(context)) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var outcomes by remember { mutableStateOf<List<SourceSearchOutcome>>(emptyList()) }
    var pendingSources by remember { mutableStateOf<List<String>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    val results = outcomes.flatMap { it.results }
    var showManage by remember { mutableStateOf(false) }
    var browseSource by remember { mutableStateOf<BookSource?>(null) }
    var downloading by remember { mutableStateOf<String?>(null) }

    fun persist(next: List<BookSource>) {
        sources = next
        saveSources(context, next)
    }

    fun download(result: SourceResult) {
        if (result.downloadUrl.isBlank()) return
        downloading = result.downloadUrl
        scope.launch {
            var fetched = withContext(Dispatchers.IO) {
                runCatching { fetch(result.downloadUrl, 200 * 1024 * 1024,
                            connectTimeoutMs = 30_000, readTimeoutMs = 120_000) }.getOrNull()
            }
            var format = result.format
            // Public-domain archive items: EPUB first; the generated
            // text PDF is only a fallback when no EPUB exists (A56).
            if (fetched == null || !fetched.ok) {
                archivePdfFallbackUrl(result.downloadUrl)?.let { pdfUrl ->
                    fetched = withContext(Dispatchers.IO) {
                        runCatching { fetch(pdfUrl, 200 * 1024 * 1024,
                                connectTimeoutMs = 30_000, readTimeoutMs = 120_000) }.getOrNull()
                    }
                    if (fetched?.ok == true) format = "PDF"
                }
            }
            downloading = null
            if (fetched == null || !fetched.ok) {
                vm.message.value = "That download did not finish."
            } else {
                val ext = format.lowercase().ifBlank { "epub" }
                val filename = result.title.replace(Regex("[^A-Za-z0-9 ]"), "").trim()
                    .ifBlank { "book" } + "." + ext
                vm.importBytes(filename, fetched.body, result.downloadUrl)
            }
        }
    }

    if (browseSource != null) {
        WebsiteSourceScreen(
            source = browseSource!!,
            onBack = { browseSource = null },
            onSaveFile = { url, name ->
                browseSource = null
                download(SourceResult(title = name, format = url.substringAfterLast('.', "")
                    .uppercase(), downloadUrl = url, sourceName = browseSource?.name ?: ""))
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Find free books", fontWeight = FontWeight.Bold) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = { showManage = !showManage }) {
                        Text(if (showManage) "Search" else "Sources")
                    }
                })
        }
    ) { padding ->
        if (showManage) {
            ManageSources(
                sources = sources,
                onChange = ::persist,
                onBrowse = { browseSource = it },
                modifier = Modifier.padding(padding)
            )
        } else {
            Column(Modifier.padding(padding).fillMaxSize()) {
                fun runSearch() {
                    val q = query.trim()
                    if (q.isBlank() || searching) return
                    searching = true; searched = true
                    outcomes = emptyList()
                    val enabled = sources.enabledSources()
                        .filter { it.kind != SourceKind.WEBSITE }
                    pendingSources = enabled.map { it.name }
                    scope.launch {
                        // Results appear per source as each answers; one
                        // slow or broken source never blocks the rest.
                        enabled.map { source ->
                            async {
                                val outcome = searchOneSource(source, q)
                                outcomes = outcomes + outcome
                                pendingSources = pendingSources - source.name
                            }
                        }.awaitAll()
                        searching = false
                    }
                }
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        placeholder = { Text("Title or author") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onSearch = { runSearch() }),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        enabled = query.isNotBlank() && !searching,
                        onClick = { runSearch() }
                    ) { Text(if (searching) "Searching…" else "Search") }
                }
                Text(
                    "Searching ${sources.enabledSources().size} legal free sources. " +
                        "Borrow-only books are labelled; add one to your shelf to borrow and read it online inside One Shelf.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                if (searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                if (searched) {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        if (pendingSources.isNotEmpty())
                            Text("Still asking: ${pendingSources.joinToString(", ")}…",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp)
                        outcomes.forEach { outcome ->
                            Text(
                                when {
                                    outcome.results.isNotEmpty() ->
                                        "${outcome.source.name}: ${outcome.results.size} found"
                                    outcome.error.isNotBlank() -> outcome.error
                                    else -> "${outcome.source.name}: no matches"
                                },
                                color = if (outcome.error.isNotBlank() &&
                                    outcome.results.isEmpty())
                                    MaterialTheme.colorScheme.error else ShelfTeal,
                                fontSize = 13.sp)
                        }
                        if (!searching && results.isNotEmpty())
                            Text("${results.size} books found. Tap Download to shelf to keep one offline.",
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 6.dp))
                    }
                }
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (searched && !searching && results.isEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Nothing found for \"$query\" in the sources above. " +
                                    "Try a shorter title or the author's last name.")
                                OutlinedButton(onClick = {
                                    query = ""; searched = false
                                    outcomes = emptyList()
                                }) { Text("Clear search") }
                            }
                        }
                    }
                    items(results, key = { it.sourceName + it.downloadUrl + it.title }) { result ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Text(result.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                if (result.author.isNotBlank())
                                    Text(result.author,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    buildString {
                                        append(result.sourceName)
                                        if (result.format.isNotBlank()) append(" · ${result.format}")
                                        if (result.borrowOnly) append(" · Borrow only")
                                    },
                                    color = if (result.borrowOnly) MaterialTheme.colorScheme.error
                                    else ShelfTeal,
                                    fontSize = 13.sp, fontWeight = FontWeight.Medium
                                )
                                result.summary?.let {
                                    Text(it, fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.height(8.dp))
                                if (result.borrowOnly) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(onClick = {
                                            vm.addBorrowed(result.title, result.author,
                                                result.downloadUrl, result.coverUrl)
                                        }) { Text("Add borrowed book to shelf") }
                                        Text(
                                            "Borrowed books read online inside One Shelf. " +
                                                "They are not downloaded.",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        OutlinedButton(onClick = {
                                            val pkg = "com.overdrive.mobile.android.libby"
                                            val intent = context.packageManager
                                                .getLaunchIntentForPackage(pkg)
                                                ?: Intent(Intent.ACTION_VIEW, Uri.parse(result.downloadUrl))
                                            runCatching { context.startActivity(intent) }
                                        }) { Text("Borrow in Libby") }
                                    }
                                } else {
                                    Button(
                                        enabled = downloading == null,
                                        onClick = { download(result) }
                                    ) {
                                        Text(if (downloading == result.downloadUrl)
                                            "Downloading…" else "Download to shelf")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ManageSources(
    sources: List<BookSource>,
    onChange: (List<BookSource>) -> Unit,
    onBrowse: (BookSource) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAdd by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf<String?>(null) }
    var testMessage by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("Your sources", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Turn sources on or off, change their order, or add your own " +
                "catalogs and saved legal websites. New sources work right away — " +
                "no update needed.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            testMessage?.let { Text(it, color = ShelfTeal) }
        }
        items(sources.sortedSources(), key = { it.id }) { source ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(source.name, fontWeight = FontWeight.SemiBold)
                            Text("${source.kind.name.lowercase()} · ${source.url}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = source.enabled, onCheckedChange = {
                            onChange(setSourceEnabled(sources, source.id, it))
                        })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onChange(moveSource(sources, source.id, -1)) }) {
                            Text("Up")
                        }
                        TextButton(onClick = { onChange(moveSource(sources, source.id, 1)) }) {
                            Text("Down")
                        }
                        if (source.kind == SourceKind.WEBSITE) {
                            TextButton(onClick = { onBrowse(source) }) { Text("Browse") }
                        }
                        if (source.kind != SourceKind.BUILTIN) {
                            TextButton(onClick = {
                                testMessage = "Testing ${source.name}…"
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { fetchText(source.url) }.getOrNull()
                                    }
                                    testMessage = when {
                                        result == null -> "${source.name}: could not connect."
                                        result.ok -> "${source.name}: connected."
                                        else -> "${source.name}: answered ${result.status}."
                                    }
                                }
                            }) { Text("Test") }
                            TextButton(onClick = { onChange(removeSource(sources, source.id)) }) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { showAdd = true }, Modifier.fillMaxWidth()) {
                    Text("Add a source")
                }
                OutlinedButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                        as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText("sources", exportSourcesJson(sources)))
                    testMessage = "Source list copied. Paste it anywhere to back it up."
                }, Modifier.fillMaxWidth()) { Text("Copy source list (backup)") }
                OutlinedButton(onClick = { importText = "" }, Modifier.fillMaxWidth()) {
                    Text("Restore source list")
                }
            }
        }
    }

    if (showAdd) {
        AddSourceDialog(
            existing = sources,
            onDismiss = { showAdd = false },
            onAdd = { source ->
                showAdd = false
                onChange(addSource(sources, source))
            }
        )
    }
    importText?.let { text ->
        AlertDialog(
            onDismissRequest = { importText = null },
            title = { Text("Restore source list") },
            text = {
                OutlinedTextField(value = text, onValueChange = { importText = it },
                    placeholder = { Text("Paste your backed-up source list") },
                    modifier = Modifier.fillMaxWidth().height(160.dp))
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = runCatching { importSourcesJson(text) }.getOrDefault(emptyList())
                    if (parsed.isNotEmpty()) onChange(parsed)
                    importText = null
                }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { importText = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun AddSourceDialog(existing: List<BookSource>, onDismiss: () -> Unit, onAdd: (BookSource) -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(SourceKind.OPDS) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a source") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Add a book catalog (OPDS), a feed (RSS), or a saved legal " +
                    "website you browse yourself. Only add sources you have the " +
                    "right to use.")
                OutlinedTextField(name, { name = it }, label = { Text("Name") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(url, { url = it }, label = { Text("Address (https://…)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(SourceKind.OPDS to "Catalog", SourceKind.RSS to "Feed",
                        SourceKind.WEBSITE to "Website").forEach { (k, label) ->
                        FilterChip(selected = kind == k, onClick = { kind = k },
                            label = { Text(label) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && url.startsWith("http"),
                onClick = { onAdd(newCustomSource(existing, name, kind, url)) }
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebsiteSourceScreen(
    source: BookSource,
    onBack: () -> Unit,
    onSaveFile: (String, String) -> Unit
) {
    var pendingSave by remember { mutableStateOf<Pair<String, String>?>(null) }
    var currentUrl by remember { mutableStateOf(source.url) }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(source.name, maxLines = 1) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = {
                        pendingSave = currentUrl to source.name
                    }) { Text("Save page") }
                })
        }
    ) { padding ->
        AndroidView(
            modifier = Modifier.padding(padding).fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (url != null) currentUrl = url
                        }
                    }
                    setDownloadListener { url, _, _, _, _ ->
                        val ext = url.substringAfterLast('.', "").lowercase()
                            .substringBefore('?')
                        if (ext in listOf("epub", "pdf", "mp3", "m4b")) {
                            pendingSave = url to url.substringAfterLast('/')
                                .substringBeforeLast('.').replace('-', ' ')
                        }
                    }
                    loadUrl(source.url)
                }
            }
        )
    }
    pendingSave?.let { (url, name) ->
        AlertDialog(
            onDismissRequest = { pendingSave = null },
            title = { Text("Save to shelf?") },
            text = { Text("Save this book from ${source.name} to your shelf for offline reading?\n\n$url") },
            confirmButton = {
                TextButton(onClick = { pendingSave = null; onSaveFile(url, name) }) {
                    Text("Save to shelf")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSave = null }) { Text("Cancel") }
            }
        )
    }
}
