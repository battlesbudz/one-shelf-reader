package com.oneshelf.reader.ui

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
import com.oneshelf.reader.core.follows.*
import com.oneshelf.reader.net.fetchText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val PREFS = "oneshelf-follows"

fun saveFollows(context: Context, stories: List<FollowedStory>, videos: List<YouTubeEntry>) {
    val storyArray = JSONArray()
    stories.forEach { story ->
        val chapters = JSONArray()
        story.chapters.forEach { ch ->
            chapters.put(JSONObject()
                .put("title", ch.title).put("link", ch.link).put("guid", ch.guid)
                .put("pub", ch.pubDateEpochMs ?: 0L))
        }
        storyArray.put(JSONObject()
            .put("fictionId", story.fictionId).put("title", story.title)
            .put("author", story.author).put("coverUrl", story.coverUrl ?: "")
            .put("chapters", chapters)
            .put("read", JSONArray(story.readGuids.toList()))
            .put("new", JSONArray(story.newGuids.toList()))
            .put("place", story.savedPlaceGuid ?: "")
            .put("added", story.addedAtEpochMs))
    }
    val videoArray = JSONArray()
    videos.forEach { video ->
        videoArray.put(JSONObject()
            .put("videoId", video.videoId).put("title", video.title)
            .put("place", video.savedPlace?.encode() ?: "")
            .put("added", video.addedAtEpochMs))
    }
    context.getSharedPreferences(PREFS, 0).edit()
        .putString("stories", storyArray.toString())
        .putString("videos", videoArray.toString()).apply()
}

fun loadFollows(context: Context): Pair<List<FollowedStory>, List<YouTubeEntry>> {
    val prefs = context.getSharedPreferences(PREFS, 0)
    val stories = mutableListOf<FollowedStory>()
    runCatching {
        val array = JSONArray(prefs.getString("stories", "[]"))
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            val chapters = mutableListOf<RoyalRoadChapter>()
            val chapterArray = o.optJSONArray("chapters") ?: JSONArray()
            for (j in 0 until chapterArray.length()) {
                val c = chapterArray.getJSONObject(j)
                chapters += RoyalRoadChapter(
                    title = c.optString("title"), link = c.optString("link"),
                    guid = c.optString("guid"),
                    pubDateEpochMs = c.optLong("pub").takeIf { it > 0 }
                )
            }
            fun stringSet(key: String): Set<String> {
                val a = o.optJSONArray(key) ?: return emptySet()
                return (0 until a.length()).map { a.getString(it) }.toSet()
            }
            stories += FollowedStory(
                fictionId = o.optString("fictionId"), title = o.optString("title"),
                author = o.optString("author"),
                coverUrl = o.optString("coverUrl").ifBlank { null },
                chapters = chapters, readGuids = stringSet("read"),
                newGuids = stringSet("new"),
                savedPlaceGuid = o.optString("place").ifBlank { null },
                addedAtEpochMs = o.optLong("added")
            )
        }
    }
    val videos = mutableListOf<YouTubeEntry>()
    runCatching {
        val array = JSONArray(prefs.getString("videos", "[]"))
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            videos += YouTubeEntry(
                videoId = o.optString("videoId"), title = o.optString("title"),
                savedPlace = YouTubeSavedPlace.decode(o.optString("place")),
                addedAtEpochMs = o.optLong("added")
            )
        }
    }
    return stories to videos
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowsHost(vm: AppViewModel, state: LibraryState, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stories by remember { mutableStateOf(loadFollows(context).first) }
    var videos by remember { mutableStateOf(loadFollows(context).second) }
    var linkInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var openStory by remember { mutableStateOf<FollowedStory?>(null) }
    var playVideo by remember { mutableStateOf<YouTubeEntry?>(null) }

    fun persist(nextStories: List<FollowedStory> = stories,
                nextVideos: List<YouTubeEntry> = videos) {
        stories = nextStories; videos = nextVideos
        saveFollows(context, nextStories, nextVideos)
        openStory?.let { current ->
            openStory = nextStories.firstOrNull { it.fictionId == current.fictionId }
        }
    }

    fun addLink() {
        val input = linkInput.trim()
        if (input.isBlank()) return
        val fictionId = RoyalRoad.fictionIdFromUrl(input)
        val video = YouTubeEntry.fromLink(input, addedAtEpochMs = System.currentTimeMillis())
        when {
            fictionId != null -> {
                busy = true
                scope.launch {
                    val feed = withContext(Dispatchers.IO) {
                        val url = RoyalRoad.syndicationUrl(fictionId)
                        if (url == null) null
                        else runCatching { fetchText(url) }.getOrNull()
                            ?.takeIf { it.ok }?.let { RoyalRoad.parseRss(it.text) }
                    }
                    busy = false
                    if (feed == null) {
                        vm.message.value = "That story feed could not be loaded."
                    } else {
                        val story = FollowedStory.fromFeed(
                            fictionId, feed, System.currentTimeMillis())
                        persist(stories.filterNot { it.fictionId == fictionId } + story)
                        linkInput = ""
                        vm.message.value = "Following \"${story.title}\"."
                    }
                }
            }
            video != null -> {
                persist(nextVideos = videos.filterNot { it.videoId == video.videoId } + video)
                linkInput = ""
                vm.message.value = "Added to your shelf."
            }
            else -> vm.message.value = "That link was not recognized."
        }
    }

    fun checkForNewChapters() {
        busy = true
        scope.launch {
            var totalNew = 0
            var failed = 0
            val updated = stories.map { story ->
                val feed = withContext(Dispatchers.IO) {
                    val url = RoyalRoad.syndicationUrl(story.fictionId)
                    if (url == null) null
                    else runCatching { fetchText(url) }.getOrNull()
                        ?.takeIf { it.ok }?.let { RoyalRoad.parseRss(it.text) }
                }
                if (feed == null) { failed++; story }
                else {
                    val result = story.mergeFeed(feed, System.currentTimeMillis())
                    totalNew += result.newChapters.size
                    result.story
                }
            }
            busy = false
            persist(updated)
            vm.message.value = when {
                totalNew > 0 && failed > 0 ->
                    "$totalNew new chapter${if (totalNew == 1) "" else "s"}. " +
                        "$failed ${if (failed == 1) "story" else "stories"} could not be checked."
                totalNew > 0 ->
                    "$totalNew new chapter${if (totalNew == 1) "" else "s"}."
                failed > 0 ->
                    "No new chapters found, and $failed " +
                        "${if (failed == 1) "story" else "stories"} could not be checked. " +
                        "Check the connection and try again."
                else -> "No new chapters."
            }
        }
    }

    playVideo?.let { video ->
        YouTubePlayerScreen(video = video, onBack = { playVideo = null },
            onSavePlace = { seconds ->
                val updated = video.withTimestamp(seconds, null, System.currentTimeMillis())
                persist(nextVideos = videos.map {
                    if (it.videoId == video.videoId) updated else it
                })
                playVideo = updated
                vm.message.value = "Place saved at ${YouTube.formatTimestamp(seconds)}."
            })
        return
    }

    openStory?.let { story ->
        StoryScreen(
            story = story,
            onBack = { openStory = null },
            onOpenChapter = { chapter ->
                val updated = story.openChapter(chapter.guid)
                persist(stories.map { if (it.fictionId == story.fictionId) updated else it })
                val opened = runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(chapter.link)))
                }.isSuccess
                if (!opened) vm.message.value =
                    "That chapter could not be opened. No browser answered." 
            },
            onToggleRead = { chapter ->
                val updated = if (story.isRead(chapter.guid)) story.markUnread(chapter.guid)
                else story.markRead(chapter.guid)
                persist(stories.map { if (it.fictionId == story.fictionId) updated else it })
            },
            onMarkAllRead = {
                persist(stories.map {
                    if (it.fictionId == story.fictionId) it.markAllRead() else it
                })
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Following", fontWeight = FontWeight.Bold) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = { checkForNewChapters() }, enabled = !busy) {
                        Text("Check for new")
                    }
                })
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = linkInput, onValueChange = { linkInput = it },
                    placeholder = { Text("Paste a Royal Road or YouTube link") },
                    singleLine = true, modifier = Modifier.weight(1f)
                )
                Button(onClick = { addLink() }, enabled = !busy) {
                    Text(if (busy) "Adding…" else "Add")
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (stories.isEmpty() && videos.isEmpty()) {
                    item {
                        Text("Follow a web story or save a video here. New chapters " +
                            "get a badge, and your place is remembered.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(stories, key = { "story-" + it.fictionId }) { story ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Row(Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(story.title.ifBlank { "Followed story" },
                                    fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                                    modifier = Modifier.weight(1f))
                                if (story.hasNewChapters) {
                                    Badge { Text("${story.newChapterCount} new") }
                                }
                            }
                            Text("${story.author} · ${story.chapters.size} chapters · " +
                                "${story.unreadCount} unread",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { openStory = story }) { Text("Chapters") }
                                story.resumeChapter()?.let { chapter ->
                                    OutlinedButton(onClick = {
                                        runCatching {
                                            context.startActivity(Intent(
                                                Intent.ACTION_VIEW, Uri.parse(chapter.link)))
                                        }
                                    }) { Text("Continue") }
                                }
                            }
                        }
                    }
                }
                items(videos, key = { "video-" + it.videoId }) { video ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text(video.title.ifBlank { "YouTube video" },
                                fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            Text(
                                if (video.resumeSeconds > 0)
                                    "Saved place ${YouTube.formatTimestamp(video.resumeSeconds)}"
                                else "Not started",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { playVideo = video }) { Text("Play") }
                                OutlinedButton(onClick = {
                                    runCatching {
                                        context.startActivity(Intent(
                                            Intent.ACTION_VIEW, Uri.parse(video.watchUrl)))
                                    }
                                }) { Text("Open in YouTube") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryScreen(
    story: FollowedStory,
    onBack: () -> Unit,
    onOpenChapter: (RoyalRoadChapter) -> Unit,
    onToggleRead: (RoyalRoadChapter) -> Unit,
    onMarkAllRead: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(story.title, maxLines = 1) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = onMarkAllRead) { Text("Mark all read") }
                })
        }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text("Chapters open on Royal Road. Your place and read marks stay here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(story.chaptersInReadingOrder(), key = { it.guid }) { chapter ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(chapter.title, fontWeight = FontWeight.Medium)
                            Text(
                                buildString {
                                    if (story.isNew(chapter.guid)) append("New · ")
                                    append(if (story.isRead(chapter.guid)) "Read" else "Unread")
                                    if (story.savedPlaceGuid == chapter.guid) append(" · Your place")
                                },
                                fontSize = 12.sp,
                                color = if (story.isNew(chapter.guid)) ShelfTeal
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { onToggleRead(chapter) }) {
                            Text(if (story.isRead(chapter.guid)) "Unread" else "Read")
                        }
                        Button(onClick = { onOpenChapter(chapter) }) { Text("Open") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubePlayerScreen(
    video: YouTubeEntry,
    onBack: () -> Unit,
    onSavePlace: (Long) -> Unit
) {
    var placeText by remember(video.videoId) {
        mutableStateOf(YouTube.formatTimestamp(video.resumeSeconds))
    }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(video.title.ifBlank { "YouTube" }, maxLines = 1) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        webViewClient = WebViewClient()
                        // Load the official embed inside a page with a real
                        // base URL: a bare loadUrl sends no referrer and
                        // YouTube answers "Video player configuration
                        // error" (Error 153) instead of the player.
                        val embed = video.embedUrl(autoplay = false)
                        loadDataWithBaseURL(
                            "https://www.youtube.com/",
                            "<html><body style=\"margin:0;background:#000\">" +
                                "<iframe width=\"100%\" height=\"100%\" " +
                                "src=\"$embed\" frameborder=\"0\" " +
                                "allow=\"autoplay; encrypted-media; " +
                                "picture-in-picture\" allowfullscreen>" +
                                "</iframe></body></html>",
                            "text/html", "utf-8", null)
                    }
                }
            )
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Playing in the official YouTube player. Save your place " +
                    "here and it reopens at that spot.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = placeText, onValueChange = { placeText = it },
                        label = { Text("Place (h:mm:ss)") }, singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        YouTube.parseTimestamp(placeText)?.let(onSavePlace)
                    }) { Text("Save place") }
                }
            }
        }
    }
}
