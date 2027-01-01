package com.michaeltchuang.cron.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeCaptionsApiTest {
    @Test
    fun `selects serving English manual captions before automatic captions`() {
        val response =
            """
            {
              "items": [
                {"id":"french","snippet":{"language":"fr","trackKind":"standard","status":"serving"}},
                {"id":"auto","snippet":{"language":"en","trackKind":"ASR","status":"serving"}},
                {"id":"draft","snippet":{"language":"en-US","trackKind":"standard","status":"serving","isDraft":true}},
                {"id":"manual","snippet":{"language":"en-US","trackKind":"standard","status":"serving"}},
                {"id":"failed","snippet":{"language":"en-GB","trackKind":"standard","status":"failed"}}
              ]
            }
            """.trimIndent()

        assertEquals("manual", selectEnglishCaptionTrackId(response))
    }

    @Test
    fun `returns no track when no English captions are available`() {
        val response = """{"items":[{"id":"french","snippet":{"language":"fr","trackKind":"standard","status":"serving"}}]}"""

        assertNull(selectEnglishCaptionTrackId(response))
    }

    @Test
    fun `extracts only opening VTT captions`() {
        val captions =
            """
            WEBVTT

            00:00:00.000 --> 00:00:05.000
            <c>Vlog 3-710</c>

            00:00:31.000 --> 00:00:35.000
            Later dialogue
            """.trimIndent()

        assertEquals("Vlog 3-710", CaptionNumberVerifier().openingTranscript(captions, 30))
    }
}
