package com.michaeltchuang.cron.youtube

import kotlin.system.exitProcess

private val VIDEO_URL_ID = Regex("""(?:v=|youtu\.be/|shorts/)([A-Za-z0-9_-]{11})""")

/** Accepts a bare 11-character video id or a full YouTube URL. */
private fun toVideoId(arg: String): String = VIDEO_URL_ID.find(arg)?.groupValues?.get(1) ?: arg

/**
 * Verifies the spoken vlog number against the title for specific videos.
 *
 * Run: ./gradlew -q :app:verifyVideo --args="<videoId|url> [<videoId|url> ...]"
 */
fun main(args: Array<String>) {
    if (args.isEmpty()) {
        System.err.println("Usage: ./gradlew -q :app:verifyVideo --args=\"<videoId|url> [<videoId|url> ...]\"")
        exitProcess(1)
    }
    val ids = args.map(::toVideoId)
    val videos = YouTubeVideoFetcher(requireApiKey()).fetchByIds(ids)
    val missing = ids - videos.map { it.videoId }.toSet()
    if (missing.isNotEmpty()) System.err.println("Video not found: ${missing.joinToString()}")
    verifyAndPrint(videos)
}
