package com.oneshelf.reader.voice

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.security.MessageDigest

/**
 * Voice-pack storage: exact manifest, checksum verification, safe
 * extraction, readiness, and explicit engine choice. A pack that is
 * missing, corrupt, or incomplete never silently becomes the voice;
 * the caller gets a plain-language reason and uses the system voice.
 */

sealed interface PackState {
    data object NotDownloaded : PackState
    data class Ready(val modelDir: File) : PackState
    data class NotReady(val reason: String) : PackState
}

sealed interface EngineChoice {
    data class Piper(val pack: VoicePack, val modelDir: File) : EngineChoice
    data class SystemVoice(val reason: String) : EngineChoice
}

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

fun verifyPackFile(pack: VoicePack, file: File): Boolean =
    file.isFile && file.length() > 0 && sha256Hex(file) == pack.sha256

private fun isSafeArchiveName(name: String): Boolean {
    if (name.isBlank() || name.startsWith("/") || name.startsWith("\\")) return false
    if (Regex("^[A-Za-z]:").containsMatchIn(name)) return false
    return name.split('/', '\\').none { it == ".." }
}

/**
 * Extract a verified .tar.bz2 voice pack into [voicesDir], returning the
 * model directory. Throws IllegalStateException with a plain message on
 * a corrupt archive or any entry that would escape [voicesDir]; nothing
 * is left half-installed in that case.
 */
fun extractVoicePack(pack: VoicePack, archive: File, voicesDir: File): File {
    voicesDir.mkdirs()
    val root = voicesDir.canonicalFile
    val staging = File(root, ".staging-${pack.id}")
    staging.deleteRecursively()
    staging.mkdirs()
    try {
        TarArchiveInputStream(
            BZip2CompressorInputStream(archive.inputStream().buffered())
        ).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val name = entry.name.replace('\\', '/')
                if (!isSafeArchiveName(name)) {
                    error("That voice pack contains an unsafe file path and was not installed.")
                }
                val dest = File(staging, name).canonicalFile
                if (!dest.path.startsWith(staging.canonicalPath + File.separator) &&
                    dest != staging.canonicalFile
                ) {
                    error("That voice pack contains an unsafe file path and was not installed.")
                }
                if (entry.isDirectory) {
                    dest.mkdirs()
                } else {
                    dest.parentFile?.mkdirs()
                    dest.outputStream().use { tar.copyTo(it) }
                }
            }
        }
    } catch (e: IllegalStateException) {
        staging.deleteRecursively()
        throw e
    } catch (e: Throwable) {
        staging.deleteRecursively()
        throw IllegalStateException(
            "That voice pack could not be opened. It may be damaged; download it again.", e)
    }
    val stagedModel = File(staging, pack.modelDirName)
    if (!stagedModel.isDirectory) {
        staging.deleteRecursively()
        error("That voice pack does not contain the expected voice files and was not installed.")
    }
    val target = File(root, pack.modelDirName)
    target.deleteRecursively()
    if (!stagedModel.renameTo(target)) {
        stagedModel.copyRecursively(target, overwrite = true)
        staging.deleteRecursively()
    } else {
        staging.deleteRecursively()
    }
    return target
}

/** What state is this pack in on disk right now? */
fun packState(pack: VoicePack, voicesDir: File): PackState {
    val modelDir = File(voicesDir, pack.modelDirName)
    if (!modelDir.isDirectory) return PackState.NotDownloaded
    val missing = mutableListOf<String>()
    if (!File(modelDir, pack.modelFileName).isFile) missing += "the voice model file"
    if (!File(modelDir, "tokens.txt").isFile) missing += "tokens.txt"
    if (!File(modelDir, "espeak-ng-data").isDirectory) missing += "the pronunciation data"
    return if (missing.isEmpty()) PackState.Ready(modelDir)
    else PackState.NotReady(
        "This voice pack is incomplete: missing ${missing.joinToString(", ")}. " +
            "Download it again to repair it.")
}

/**
 * Which engine speaks read-aloud for [gender] ("female"/"male")?
 * Piper only when that gender's pack is installed and ready; otherwise
 * the system voice with a plain reason the app shows the user.
 */
fun decideReadAloudEngine(gender: String, voicesDir: File): EngineChoice {
    val pack = VOICE_PACKS.firstOrNull { it.engine == "piper" && it.gender == gender }
        ?: return EngineChoice.SystemVoice(
            "No downloaded voice is picked yet, so the system voice is used for read-aloud.")
    return when (val state = packState(pack, voicesDir)) {
        is PackState.Ready -> EngineChoice.Piper(pack, state.modelDir)
        is PackState.NotDownloaded -> EngineChoice.SystemVoice(
            "The $gender voice pack is not downloaded yet, so the system voice " +
                "is used for read-aloud. Download it below to use the offline voice.")
        is PackState.NotReady -> EngineChoice.SystemVoice(
            "The $gender voice pack is not ready (${state.reason}) " +
                "The system voice is used for read-aloud until it is repaired.")
    }
}
