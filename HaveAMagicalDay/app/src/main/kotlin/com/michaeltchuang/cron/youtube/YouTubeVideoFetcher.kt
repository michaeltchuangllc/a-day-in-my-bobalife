package com.michaeltchuang.cron.youtube

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.system.exitProcess

data class VideoInfo(
    val videoId: String,
    val title: String?,
    val duration: String?,
    val captions: Boolean,
)

/**
 * Fetches videos of a YouTube channel (id or @handle) and prints title,
 * duration (ISO 8601) and caption availability.
 *
 * Run: YOUTUBE_API_KEY=xxx ./gradlew :app:runYoutube --args="<channelId|@handle> [count]"
 */
class YouTubeVideoFetcher(
    private val apiKey: String,
) {
    private val http = HttpClient.newHttpClient()

    fun fetchLatestVideo(channelId: String): VideoInfo =
        fetchVideos(channelId, 1).firstOrNull()
            ?: error("No videos found for channel: $channelId")

    /** Returns up to [max] most recent uploads, newest first. */
    fun fetchVideos(
        channelId: String,
        max: Int,
    ): List<VideoInfo> {
        val lookup = if (channelId.startsWith("@")) "forHandle=${enc(channelId)}" else "id=${enc(channelId)}"
        val channelJson = get("/channels?part=contentDetails&$lookup")
        val uploads =
            find(channelJson, """"uploads"\s*:\s*"([^"]+)"""")
                ?: error("Channel not found: $channelId")

        val ids = mutableListOf<String>()
        var pageToken: String? = null
        while (ids.size < max) {
            val pageSize = minOf(50, max - ids.size)
            val json =
                get(
                    "/playlistItems?part=contentDetails&maxResults=$pageSize&playlistId=${enc(uploads)}" +
                        (pageToken?.let { "&pageToken=${enc(it)}" } ?: ""),
                )
            VIDEO_ID.findAll(json).forEach { ids += it.groupValues[1] }
            pageToken = find(json, """"nextPageToken"\s*:\s*"([^"]+)"""") ?: break
        }

        return fetchByIds(ids)
    }

    /** Returns details for the given video ids, in the same order (unknown ids are skipped). */
    fun fetchByIds(ids: List<String>): List<VideoInfo> {
        return ids.chunked(50).flatMap { batch ->
            val json = get("/videos?part=snippet,contentDetails&maxResults=50&id=${enc(batch.joinToString(","))}")
            val byId =
                json
                    .split(VIDEO_KIND)
                    .drop(1)
                    .mapNotNull { item ->
                        val id = find(item, """"id"\s*:\s*"([^"]+)"""") ?: return@mapNotNull null
                        id to
                            VideoInfo(
                                videoId = id,
                                title = find(item, """"title"\s*:\s*"((?:[^"\\]|\\.)*)"""")?.let(::unescape),
                                duration = find(item, """"duration"\s*:\s*"([^"]+)""""),
                                captions = find(item, """"caption"\s*:\s*"([^"]+)"""") == "true",
                            )
                    }.toMap()
            batch.mapNotNull { byId[it] }
        }
    }

    private fun get(path: String): String {
        val sep = if ('?' in path) "&" else "?"
        val req = HttpRequest.newBuilder(URI.create("$BASE$path${sep}key=${enc(apiKey)}")).GET().build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        check(res.statusCode() == 200) { "HTTP ${res.statusCode()}: ${res.body()}" }
        return res.body()
    }

    private fun find(
        json: String,
        regex: String,
    ): String? = Regex(regex).find(json)?.groupValues?.get(1)

    private fun enc(s: String): String = URLEncoder.encode(s, Charsets.UTF_8)

    private fun unescape(s: String): String =
        UNICODE_ESCAPE
            .replace(s) {
                it.groupValues[1]
                    .toInt(16)
                    .toChar()
                    .toString()
            }.replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")

    companion object {
        private const val BASE = "https://www.googleapis.com/youtube/v3"
        private val VIDEO_ID = Regex(""""videoId"\s*:\s*"([^"]+)"""")
        private val VIDEO_KIND = Regex(""""kind"\s*:\s*"youtube#video"""")
        private val UNICODE_ESCAPE = Regex("""\\u([0-9a-fA-F]{4})""")
    }
}

/** Converts an ISO 8601 duration such as PT1H5M or PT15M51S to H:MM:SS / M:SS. */
fun readableDuration(iso: String?): String {
    if (iso == null) return ""
    val m = Regex("""P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""").matchEntire(iso) ?: return iso
    val (d, h, min, sec) = m.destructured.toList().map { it.toLongOrNull() ?: 0L }
    val hours = h + d * 24
    return if (hours > 0) "%d:%02d:%02d".format(hours, min, sec) else "%d:%02d".format(min, sec)
}

private operator fun <T> List<T>.component4(): T = this[3]

private const val DEFAULT_CHANNEL = "@MichaelTChuang"

/** Reads the key from YOUTUBE_API_KEY, falling back to youtube.api.key in the git-ignored local.properties. */
internal fun loadApiKey(): String? {
    System.getenv("YOUTUBE_API_KEY")?.takeIf { it.isNotBlank() }?.let { return it }
    val file =
        generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .map { java.io.File(it, "local.properties") }
            .firstOrNull { it.isFile }
            ?: return null
    return java.util
        .Properties()
        .apply { file.inputStream().use(::load) }
        .getProperty("youtube.api.key")
        ?.takeIf { it.isNotBlank() }
}

fun main(args: Array<String>) {
    val apiKey = loadApiKey()
    if (apiKey == null) {
        System.err.println("Set YOUTUBE_API_KEY or youtube.api.key in local.properties")
        exitProcess(1)
    }
    val channel = args.getOrNull(0) ?: DEFAULT_CHANNEL
    val max = args.getOrNull(1)?.toInt() ?: 10
    YouTubeVideoFetcher(apiKey).fetchVideos(channel, max).forEachIndexed { i, v ->
        println("#${i + 1}")
        println("Video ID : ${v.videoId}")
        println("Title    : ${v.title}")
        println("Duration : ${v.duration} (${readableDuration(v.duration)})")
        println("Captions : ${v.captions}")
        println()
    }
}
