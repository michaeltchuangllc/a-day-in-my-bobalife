package com.michaeltchuang.cron.youtube

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Downloads English captions and compares their opening 30 seconds to the vlog number in the title. */
class CaptionNumberVerifier(
    private val seconds: Int = 30,
    private val captionsApi: YouTubeCaptionsApi? = null,
) {
    fun verify(video: VideoInfo): VlogNumberVerifier.Result {
        val expected = VlogNumberVerifier.vlogNumberFromTitle(video.title)
        if (expected == null) {
            return VlogNumberVerifier.Result(null, null, "", "No vlog number in title")
        }

        val captions =
            if (captionsApi == null) {
                downloadWithYtDlp(video.videoId)
            } else {
                captionsApi.downloadEnglishCaptions(video.videoId)
            }
        if (captions == null) {
            return VlogNumberVerifier.Result(null, null, "", "No English captions available")
        }
        val transcript = openingTranscript(captions, seconds)
        return VlogNumberVerifier.Result(
            expected,
            VlogNumberVerifier.vlogNumberFromSpeech(transcript, expected),
            transcript,
        )
    }

    private fun downloadWithYtDlp(videoId: String): String? {
        val dir =
            kotlin.io.path
                .createTempDirectory("vlog-captions")
                .toFile()
        try {
            val template = File(dir, "captions.%(ext)s").path
            val command =
                mutableListOf(
                    "yt-dlp",
                    "--quiet",
                    "--skip-download",
                    "--write-subs",
                    "--write-auto-subs",
                    "--sub-langs",
                    "en,en-US,en.*",
                    "--sub-format",
                    "vtt/best",
                    "--extractor-args",
                    "youtube:player_client=tv_samsung,visionos",
                    "--output",
                    template,
                )
            System
                .getenv("YOUTUBE_COOKIES_FILE")
                ?.takeIf { it.isNotBlank() }
                ?.let { cookiesPath ->
                    val cookies = File(cookiesPath)
                    check(cookies.isFile) { "YOUTUBE_COOKIES_FILE does not point to a readable cookies file" }
                    command.addAll(listOf("--cookies", cookies.absolutePath))
                }
            command.add("https://www.youtube.com/watch?v=$videoId")
            run(*command.toTypedArray())
            return dir.listFiles()?.firstOrNull { it.extension.equals("vtt", ignoreCase = true) }?.readText()
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun run(vararg command: String) {
        val process =
            ProcessBuilder(*command)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(5, TimeUnit.MINUTES) && process.exitValue() == 0) {
            "yt-dlp failed: ${output.trim().take(300)}"
        }
    }

    internal fun openingTranscript(
        vtt: String,
        maxSeconds: Int,
    ): String {
        val timestamp = Regex("""(?:(\d{2,}):)?(\d{2}):(\d{2})\.\d{3}\s+-->""")
        val tags = Regex("""<[^>]*>""")
        val seen = linkedSetOf<String>()
        var includeCue = false
        for (line in vtt.lineSequence()) {
            val match = timestamp.find(line)
            if (match != null) {
                val hours = match.groupValues[1].toLongOrNull() ?: 0L
                val cueSeconds = hours * 3600 + match.groupValues[2].toLong() * 60 + match.groupValues[3].toLong()
                includeCue = cueSeconds <= maxSeconds
                continue
            }
            if (!includeCue || line.isBlank() || line.startsWith("WEBVTT") || line.startsWith("NOTE")) continue
            val text = tags.replace(line, "").trim()
            if (text.isNotEmpty()) seen += text
        }
        return seen.joinToString(" ")
    }
}

/**
 * Verifies vlog numbers from YouTube captions without running speech recognition.
 *
 * Run with video IDs: ./gradlew -q :app:verifyCaption --args="<videoId|url> [<videoId|url> ...]"
 * Run latest channel uploads: ./gradlew -q :app:verifyCaption --args="--latest <channelId|@handle> <count>"
 */
fun main(args: Array<String>) {
    if (args.isEmpty()) {
        System.err.println(
            "Usage: ./gradlew -q :app:verifyCaption --args=\"<videoId|url> [...]\" " +
                "or --args=\"--latest <channelId|@handle> <count>\"",
        )
        exitProcess(1)
    }
    val api = YouTubeVideoFetcher(requireApiKey())
    if (args[0] == "--latest") {
        require(args.size == 3) { "Usage: --latest <channelId|@handle> <count>" }
        val count = args[2].toIntOrNull()?.takeIf { it > 0 } ?: error("Count must be a positive integer")
        val videos = api.fetchVideos(args[1], count)
        val verifier = createCaptionNumberVerifier()
        verifyAndPrint(
            "Video ID",
            videos.map { video -> Target(video.videoId, video.title.orEmpty()) { verifier.verify(video) } },
        )
        return
    }

    val ids = args.map(::captionVideoId)
    val videos = api.fetchByIds(ids)
    val missing = ids - videos.map { it.videoId }.toSet()
    if (missing.isNotEmpty()) System.err.println("Video not found: ${missing.joinToString()}")

    val verifier = createCaptionNumberVerifier()
    verifyAndPrint(
        "Video ID",
        videos.map { video -> Target(video.videoId, video.title.orEmpty()) { verifier.verify(video) } },
    )
}

private fun createCaptionNumberVerifier(): CaptionNumberVerifier =
    when (System.getenv("YOUTUBE_CAPTIONS_API")) {
        null, "false" -> CaptionNumberVerifier()
        "true" -> CaptionNumberVerifier(captionsApi = YouTubeCaptionsApi.fromEnvironment())
        else -> error("YOUTUBE_CAPTIONS_API must be set to 'true' or 'false'")
    }

private val CAPTION_VIDEO_URL_ID = Regex("""(?:v=|youtu\.be/|shorts/)([A-Za-z0-9_-]{11})""")

private fun captionVideoId(arg: String): String = CAPTION_VIDEO_URL_ID.find(arg)?.groupValues?.get(1) ?: arg
