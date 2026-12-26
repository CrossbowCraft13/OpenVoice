package io.github.crossbowcraft13.openvoice.speech

import android.content.Context
import io.github.crossbowcraft13.openvoice.Settings
import io.github.crossbowcraft13.openvoice.download.Download
import io.github.crossbowcraft13.openvoice.download.DownloadState
import io.github.crossbowcraft13.openvoice.download.Downloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.InputStream

/**
 * How replies are delivered. [speed] and [pitch] change the sound of any voice.
 * [wording] is added to the language model's instructions, so its answers read that way too.
 */
enum class Tone(val title: String, val about: String, val speed: Float, val pitch: Float, val wording: String) {
    NATURAL("Natural", "The voice as it is.", 1f, 1f, ""),
    CALM("Calm", "Slower and a little lower.", 0.88f, 0.96f, "Sound calm and reassuring. "),
    CHEERFUL("Cheerful", "Quicker and brighter.", 1.08f, 1.06f, "Sound cheerful and warm. "),
    FORMAL("Formal", "Measured and polite, like a butler.", 0.95f, 0.94f, "Sound formal and courteous, like a discreet butler with a dry wit. "),
    BRISK("Brisk", "Fast and to the point.", 1.25f, 1f, "Be as brief as you can, without small talk. "),
}

/** The voices in the downloaded pack. [speaker] is the position in its voice file, which lists F1 to F5 and then M1 to M5. */
enum class NaturalVoice(val title: String, val about: String, val speaker: Int) {
    ATLAS("Atlas", "Deep, calm and serious", 6),
    GRANT("Grant", "Polished and confident", 7),
    LEO("Leo", "Lively and upbeat", 5),
    FINN("Finn", "Soft and friendly", 8),
    OWEN("Owen", "Warm, like a storyteller", 9),
    CLARA("Clara", "Calm and steady", 0),
    NORA("Nora", "Clear, like a newsreader", 2),
    MAYA("Maya", "Crisp and confident", 3),
    POPPY("Poppy", "Bright and playful", 1),
    ELISE("Elise", "Gentle and soothing", 4);

    companion object {
        fun find(id: String?): NaturalVoice? = entries.find { it.name == id }
    }
}

/** A voice of the phone's own text to speech engine. */
data class PhoneVoice(val id: String, val title: String)

/** The optional pack of natural voices: fetching, unpacking and deleting it. */
class NaturalVoices(private val context: Context, private val settings: Settings, scope: CoroutineScope) {
    private val folder: File get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "voices").apply { mkdirs() }
    private val pack: File get() = File(folder, "supertonic-3")

    private val downloader = Downloader(
        context, scope, listOf(PACK), { folder },
        isInstalled = { installed != null },
        install = { _, file -> file.inputStream().use(::install) },
    )
    val state: Flow<DownloadState> = downloader.states.map { it.getValue(PACK.fileName) }

    /** The unpacked voices, or null when they are not on the phone. */
    val installed: File? get() = pack.takeIf { it.isDirectory }

    fun download() = downloader.start(PACK)
    fun cancel() = downloader.cancel(PACK)

    fun delete() {
        settings.update { if (NaturalVoice.find(it.voice) != null) it.copy(voice = null) else it }
        pack.deleteRecursively()
        downloader.refresh(PACK)
    }

    /** Unpacks the archive and starts using one of its voices. */
    fun install(archive: InputStream) {
        val unpacked = File(folder, "unpacking")
        unpacked.deleteRecursively()
        try {
            unpackVoices(archive, unpacked)
            pack.deleteRecursively()
            // Renamed last, so a folder with this name is always complete.
            check(unpacked.renameTo(pack)) { "Could not save the voices" }
        } finally {
            unpacked.deleteRecursively()
        }
        settings.update { if (NaturalVoice.find(it.voice) == null) it.copy(voice = NaturalVoice.ATLAS.name) else it }
        downloader.refresh(PACK)
    }

    companion object {
        /** Supertonic 3 by Supertone, in the smaller form made by the sherpa-onnx project. */
        val PACK = Download(
            "Natural voices",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
            sha256 = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427", bytes = 128_774_318, spaceNeeded = 300_000_000,
        )
    }
}

internal val VOICE_FILES = setOf(
    "duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx", "vocoder.int8.onnx",
    "tts.json", "unicode_indexer.bin", "voice.bin",
)

/** Takes only the files the voices need out of a .tar.bz2, whatever folder they are in. */
internal fun unpackVoices(archive: InputStream, into: File) {
    into.mkdirs()
    val found = mutableSetOf<String>()
    TarArchiveInputStream(BZip2CompressorInputStream(archive.buffered(1 shl 16))).use { tar ->
        while (true) {
            val entry = tar.nextEntry ?: break
            val name = entry.name.substringAfterLast('/')
            if (!entry.isFile || name !in VOICE_FILES) continue
            File(into, name).outputStream().use { tar.copyTo(it, 1 shl 16) }
            found += name
        }
    }
    check(found == VOICE_FILES) { "Missing from the voice pack: ${VOICE_FILES - found}" }
}
