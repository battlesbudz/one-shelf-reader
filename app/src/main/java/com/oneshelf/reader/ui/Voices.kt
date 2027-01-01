package com.oneshelf.reader.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oneshelf.reader.voice.PackState
import com.oneshelf.reader.voice.VOICE_PACKS
import com.oneshelf.reader.voice.VoicePack
import com.oneshelf.reader.voice.VoicePlaybackState
import com.oneshelf.reader.voice.packState
import java.io.File

const val VOICE_PREVIEW_TEXT =
    "The tide bell rang before dawn, and every boat in the harbor answered."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicesScreen(
    voiceChoice: String,
    engineStatus: String,
    packStates: Map<String, PackState>,
    downloadingPack: String?,
    downloadProgress: Float,
    speed: Float,
    onBack: () -> Unit,
    onPickGender: (String) -> Unit,
    onPreview: (String) -> Unit,
    onDownloadPack: (VoicePack) -> Unit,
    onSpeed: (Float) -> Unit,
    previewState: VoicePlaybackState = VoicePlaybackState.IDLE,
    onStopPreview: () -> Unit = {}
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Voices", fontWeight = FontWeight.Bold) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
        }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (previewState != VoicePlaybackState.IDLE) {
                item {
                    Button(
                        onClick = onStopPreview,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Stop preview") }
                }
            }
            item {
                Text("Read-aloud voice", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(
                    "Pick the voice that reads ebooks aloud. Preview uses this " +
                        "sentence: \"$VOICE_PREVIEW_TEXT\"",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Speaking now", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(engineStatus,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                VoiceChoiceCard(
                    title = "Female voice", selected = voiceChoice == "female",
                    onPick = { onPickGender("female") }, onPreview = { onPreview("female") }
                )
            }
            item {
                VoiceChoiceCard(
                    title = "Male voice", selected = voiceChoice == "male",
                    onPick = { onPickGender("male") }, onPreview = { onPreview("male") }
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Reading speed: ${"%.2f".format(speed)}x",
                            fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Slider(
                            value = speed,
                            onValueChange = onSpeed,
                            valueRange = 0.75f..2.0f,
                            steps = 4
                        )
                    }
                }
            }
            item {
                Spacer(Modifier.height(8.dp))
                Text("Downloadable voice packs", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(
                    "Voice packs download once, are checked against their " +
                        "checksum, and stay on this device, so the app itself " +
                        "stays small and read-aloud works offline. A downloaded " +
                        "Piper pack speaks read-aloud for its voice; until then " +
                        "the system voice speaks and this screen says so.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(VOICE_PACKS, key = { it.id }) { pack ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(pack.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text("${pack.detail} · ${pack.sizeLabel}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (pack.engine != "piper") {
                            Text(
                                "Stored on this device. Read-aloud currently " +
                                    "uses a Piper pack or the system voice.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        when {
                            downloadingPack == pack.id -> {
                                LinearProgressIndicator(
                                    progress = { downloadProgress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text("Downloading… ${(downloadProgress * 100).toInt()}%",
                                    fontSize = 12.sp)
                            }
                            packStates[pack.id] is PackState.Ready ->
                                Text("Ready to use — speaks offline",
                                    color = ShelfTeal, fontWeight = FontWeight.Medium)
                            packStates[pack.id] is PackState.NotReady -> {
                                Text(
                                    (packStates[pack.id] as PackState.NotReady).reason,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = { onDownloadPack(pack) }) {
                                    Text("Download again (${pack.sizeLabel})")
                                }
                            }
                            else -> Button(onClick = { onDownloadPack(pack) }) {
                                Text("Download (${pack.sizeLabel})")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceChoiceCard(
    title: String, selected: Boolean, onPick: () -> Unit, onPreview: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                if (selected) Text("Selected", color = ShelfTeal, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPick) { Text(if (selected) "Using this voice" else "Use this voice") }
                OutlinedButton(onClick = onPreview) { Text("Preview") }
            }
        }
    }
}

fun currentPackStates(voicesDir: File): Map<String, PackState> =
    VOICE_PACKS.associate { it.id to packState(it, voicesDir) }
