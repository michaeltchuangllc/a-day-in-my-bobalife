package com.michaeltchuang.cron.youtube

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Downloads caption tracks through the official YouTube Data API using OAuth. */
class YouTubeCaptionsApi(
    private val clientId: String,
    private val clientSecret: String,
    private val refreshToken: String,
) {
    private val http = HttpClient.newHttpClient()
    private var cachedAccessToken: String? = null
    private var accessTokenExpiresAt = 0L

    fun downloadEnglishCaptions(videoId: String): String? {
        val listResponse = get("$BASE/captions?part=snippet&videoId=${encode(videoId)}")
        val captionId = selectEnglishCaptionTrackId(listResponse) ?: return null
        return get("$BASE/captions/${encode(captionId)}?tfmt=vtt")
    }

    @Synchronized
    private fun accessToken(): String {
        val now = System.currentTimeMillis()
        cachedAccessToken?.takeIf { now < accessTokenExpiresAt - TOKEN_EXPIRY_BUFFER_MS }?.let { return it }

        val form =
            listOf(
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "refresh_token" to refreshToken,
                "grant_type" to "refresh_token",
            ).joinToString("&") { (key, value) -> "${encode(key)}=${encode(value)}" }
        val request =
            HttpRequest
                .newBuilder(URI.create(TOKEN_URL))
                .timeout(HTTP_TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 200) {
            "Google OAuth token refresh failed (HTTP ${response.statusCode()}): ${response.body().take(MAX_ERROR_LENGTH)}"
        }
        val tokenResponse = JsonParser.parseString(response.body()).asJsonObject
        val token =
            tokenResponse.getString("access_token")
                ?: error("Google OAuth response did not contain an access token")
        val expiresIn = tokenResponse.get("expires_in")?.asLong ?: DEFAULT_TOKEN_LIFETIME_SECONDS
        cachedAccessToken = token
        accessTokenExpiresAt = now + expiresIn * 1000
        return token
    }

    private fun get(url: String): String {
        val request =
            HttpRequest
                .newBuilder(URI.create(url))
                .timeout(HTTP_TIMEOUT)
                .header("Authorization", "Bearer ${accessToken()}")
                .GET()
                .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 200) {
            "YouTube captions API failed (HTTP ${response.statusCode()}): ${response.body().take(MAX_ERROR_LENGTH)}"
        }
        return response.body()
    }

    companion object {
        private const val BASE = "https://youtube.googleapis.com/youtube/v3"
        private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private const val TOKEN_EXPIRY_BUFFER_MS = 60_000
        private const val DEFAULT_TOKEN_LIFETIME_SECONDS = 3600L
        private const val MAX_ERROR_LENGTH = 500
        private val HTTP_TIMEOUT: Duration = Duration.ofSeconds(30)

        fun fromEnvironment(): YouTubeCaptionsApi =
            YouTubeCaptionsApi(
                clientId = requiredEnvironmentVariable("YOUTUBE_OAUTH_CLIENT_ID"),
                clientSecret = requiredEnvironmentVariable("YOUTUBE_OAUTH_CLIENT_SECRET"),
                refreshToken = requiredEnvironmentVariable("YOUTUBE_OAUTH_REFRESH_TOKEN"),
            )
    }
}

internal fun selectEnglishCaptionTrackId(response: String): String? {
    val items =
        JsonParser
            .parseString(response)
            .asJsonObject
            .getAsJsonArray("items") ?: return null
    return items
        .mapNotNull { element ->
            val item = element.asJsonObject
            val id = item.getString("id") ?: return@mapNotNull null
            val snippet = item.getAsJsonObject("snippet") ?: return@mapNotNull null
            val language = snippet.getString("language") ?: return@mapNotNull null
            val status = snippet.getString("status")
            val isDraft = snippet.get("isDraft")?.asBoolean ?: false
            val isEnglish = language.equals("en", ignoreCase = true) || language.startsWith("en-", ignoreCase = true)
            if (!isEnglish || isDraft || status != "serving") {
                return@mapNotNull null
            }
            CaptionTrack(id, snippet.getString("trackKind").orEmpty())
        }.sortedBy { if (it.kind.equals("ASR", ignoreCase = true)) 1 else 0 }
        .firstOrNull()
        ?.id
}

private data class CaptionTrack(
    val id: String,
    val kind: String,
)

private fun JsonObject.getString(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun requiredEnvironmentVariable(name: String): String =
    System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: error("Set the $name environment variable to use YouTube's captions API")

private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)
