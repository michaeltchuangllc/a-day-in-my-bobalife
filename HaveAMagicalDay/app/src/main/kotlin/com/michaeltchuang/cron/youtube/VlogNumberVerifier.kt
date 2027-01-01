package com.michaeltchuang.cron.youtube

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Checks that the vlog number spoken at the start of a video (e.g. "Vlog 3-680")
 * matches the number in its title. Needs yt-dlp, ffmpeg and whisper-cli on the PATH
 * plus a whisper.cpp model (default: ggml-large-v3-turbo-q5_0.bin, small.en, base.en in ~/.cache/whisper; override with WHISPER_MODEL, a ":"-separated list).
 */
class VlogNumberVerifier(
    private val models: List<File> = defaultModels(),
    private val seconds: Int = 30,
) {
    data class Result(
        val expected: String?,
        val spoken: String?,
        val transcript: String,
        val skipReason: String? = null,
    ) {
        val matches: Boolean get() = expected != null && expected == spoken
    }

    /** Downloads the start of a YouTube video, then verifies it against the vlog number in its title. */
    fun verify(video: VideoInfo): Result = verifyAudio(vlogNumberFromTitle(video.title)) { dir -> downloadStart(video.videoId, dir) }

    /** Verifies a local video/audio file; [expected] is e.g. "3-680". */
    fun verifyFile(
        file: File,
        expected: String?,
    ): Result =
        verifyAudio(expected) { dir ->
            val wav = File(dir, "audio16k.wav")
            run("ffmpeg", "-y", "-loglevel", "error", "-i", file.path, "-t", "$seconds", "-vn", "-ar", "16000", "-ac", "1", wav.path)
            wav
        }

    /** Transcribes with each model in order and returns the first exact match, else the first result. */
    private fun verifyAudio(
        expected: String?,
        prepareWav: (File) -> File,
    ): Result {
        val dir = createTempDirectory()
        try {
            val wav = prepareWav(dir)
            val results =
                models.map { model ->
                    val lang = if (model.name.contains(".en")) emptyList() else listOf("-l", "en")
                    val transcript = run("whisper-cli", "-m", model.path, "-f", wav.path, "-nt", *lang.toTypedArray()).trim()
                    Result(expected, vlogNumberFromSpeech(transcript, expected), transcript)
                }
            return results.firstOrNull { it.matches } ?: results.first()
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun downloadStart(
        videoId: String,
        dir: File,
    ): File {
        val raw = File(dir, "audio.wav")
        val wav = File(dir, "audio16k.wav")
        run(
            "yt-dlp",
            "-q",
            "-f",
            "bestaudio",
            "-x",
            "--audio-format",
            "wav",
            "--download-sections",
            "*0-$seconds",
            "-o",
            File(dir, "audio.%(ext)s").path,
            "https://www.youtube.com/watch?v=$videoId",
        )
        run("ffmpeg", "-y", "-loglevel", "error", "-i", raw.path, "-ar", "16000", "-ac", "1", wav.path)
        return wav
    }

    private fun createTempDirectory(): File =
        kotlin.io.path
            .createTempDirectory("vlog")
            .toFile()

    private fun run(vararg cmd: String): String {
        val p = ProcessBuilder(*cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor(5, TimeUnit.MINUTES) && p.exitValue() == 0) { "Command failed: ${cmd.first()}" }
        return out
    }

    companion object {
        private val TITLE_NUMBER = Regex("""Vlog\s+(\d+)\s*-\s*(\d+)""", RegexOption.IGNORE_CASE)

        // Whisper often hears "Vlog" as "Volume"/"Vox", so only the two numbers are used.
        private val SPOKEN_NUMBER = Regex("""(\d+)\D{1,12}?(\d+)""")

        fun vlogNumberFromTitle(title: String?): String? =
            title?.let { TITLE_NUMBER.find(it) }?.let { "${it.groupValues[1]}-${it.groupValues[2]}" }

        private val NUMBER_WORDS =
            listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")

        fun normalizeNumberWords(text: String): String =
            NUMBER_WORDS.foldIndexed(text) { i, acc, w -> acc.replace(Regex("""\b$w\b""", RegexOption.IGNORE_CASE), "${i + 1}") }

        fun defaultModels(): List<File> {
            System.getenv("WHISPER_MODEL")?.let { return it.split(File.pathSeparator).map(::File) }
            val dir = File(System.getProperty("user.home"), ".cache/whisper")
            return listOf("large-v3-turbo-q5_0", "small.en", "base.en").map { File(dir, "ggml-$it.bin") }.filter { it.isFile }
        }

        /**
         * Exact match: the volume and the full vlog number must both be heard as standalone numbers.
         * Otherwise falls back to the first two numbers heard, only for display.
         */
        fun vlogNumberFromSpeech(
            transcript: String,
            expected: String? = null,
        ): String? {
            val text = normalizeNumberWords(transcript)
            if (expected != null) {
                val (volume, number) = expected.split("-")
                val heard = Regex("""\d+""").findAll(text).map { it.value }.toList()
                if (volume in heard && number in heard) return expected
            }
            return SPOKEN_NUMBER.find(text)?.let { "${it.groupValues[1]}-${it.groupValues[2]}" }
        }
    }
}

fun main(args: Array<String>) {
    val apiKey = requireApiKey()
    val channel = args.getOrNull(0) ?: "@MichaelTChuang"
    val count = args.getOrNull(1)?.toInt() ?: 5
    verifyAndPrint(YouTubeVideoFetcher(apiKey).fetchVideos(channel, count))
}

internal fun requireApiKey(): String {
    val apiKey = loadApiKey()
    if (apiKey == null) {
        System.err.println("Set YOUTUBE_API_KEY or youtube.api.key in local.properties")
        exitProcess(1)
    }
    return apiKey
}

/** One row of the result table: a label, a fallback title, and the check to run. */
internal class Target(
    val id: String,
    val title: String,
    val verify: () -> VlogNumberVerifier.Result,
)

/** Verifies each video's spoken vlog number against its title and prints a coloured result table. */
internal fun verifyAndPrint(videos: List<VideoInfo>) {
    val verifier = VlogNumberVerifier()
    verifyAndPrint("Video ID", videos.map { v -> Target(v.videoId, v.title.orEmpty()) { verifier.verify(v) } })
}

internal fun verifyAndPrint(
    idHeader: String,
    targets: List<Target>,
) {
    val rows =
        targets.map { t ->
            val r = runCatching { t.verify() }
            val res = r.getOrNull()
            val (status, reason) =
                when {
                    res == null -> "ERROR" to r.exceptionOrNull()?.message.orEmpty()
                    res.expected == null -> "SKIPPED" to (res.skipReason ?: "No vlog number to compare against")
                    res.matches -> "PASSED" to "Spoken number matches expected"
                    res.spoken == null -> "FAILED" to "Not heard exactly: \"${res.transcript}\""
                    else -> "FAILED" to "Expected ${res.expected}, heard: \"${res.transcript}\""
                }
            listOf(
                t.id,
                res?.expected?.let { "Vlog $it" } ?: t.title.take(20),
                res?.spoken ?: "-",
                status,
                reason.replace(Regex("\\s+"), " ").take(MAX_REASON).let { if (it.length < reason.length) "$it…" else it },
            )
        }
    printTable(listOf(idHeader, "Title", "Spoken", "Result", "Reason"), rows)
    val tally = { s: String -> rows.count { it[3] == s } }
    println(
        "\n${colorize("PASSED", "Passed: ${tally("PASSED")}")}  ${colorize("FAILED", "Failed: ${tally("FAILED")}")}  " +
            "${colorize("SKIPPED", "Skipped: ${tally("SKIPPED")}")}  ${colorize("ERROR", "Error: ${tally("ERROR")}")}",
    )
}

private const val MAX_REASON = 55

private val COLORS =
    mapOf(
        "PASSED" to "\u001B[32m",
        "FAILED" to "\u001B[31m",
        "ERROR" to "\u001B[31m",
        "SKIPPED" to "\u001B[33m",
    )

private fun colorize(
    text: String,
    padded: String,
): String {
    val color = COLORS[text.trim()]
    return if (color == null || System.getenv("NO_COLOR") != null) padded else "\u001B[1m$color$padded\u001B[0m"
}

private fun printTable(
    header: List<String>,
    rows: List<List<String>>,
) {
    val widths = header.indices.map { i -> (rows.map { it[i].length } + header[i].length).max() }

    fun line(cells: List<String>) = cells.indices.joinToString(" | ", "| ", " |") { colorize(cells[it], cells[it].padEnd(widths[it])) }
    println(line(header))
    println(widths.joinToString("-|-", "|-", "-|") { "-".repeat(it) })
    rows.forEach { println(line(it)) }
}
