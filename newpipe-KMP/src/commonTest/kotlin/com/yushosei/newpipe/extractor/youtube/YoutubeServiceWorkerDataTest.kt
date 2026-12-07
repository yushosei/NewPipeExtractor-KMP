package com.yushosei.newpipe.extractor.youtube

import com.yushosei.newpipe.extractor.NewPipe
import com.yushosei.newpipe.extractor.downloader.Downloader
import com.yushosei.newpipe.extractor.downloader.Request
import com.yushosei.newpipe.extractor.downloader.Response
import com.yushosei.newpipe.extractor.exceptions.ParsingException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class YoutubeServiceWorkerDataTest {
    @Test
    fun validatesHardcodedVersionWhenBothDynamicSourcesFail() = runBlocking {
        YoutubeParsingHelper.resetClientVersion()
        val requestedUrls = mutableListOf<String>()
        NewPipe.init(object : Downloader() {
            override suspend fun execute(request: Request): Response {
                val url = request.url()
                requestedUrls += url
                return Response(
                    responseCode = 200,
                    responseMessage = "OK",
                    responseBody = if (url.contains("/guide?")) "{}".padEnd(5001) else "Unavailable",
                    latestUrl = url
                )
            }
        })
        try {
            assertEquals(ClientsConstants.WEB_HARDCODED_CLIENT_VERSION, YoutubeParsingHelper.getClientVersion())
            assertEquals(3, requestedUrls.size)
            assertTrue(requestedUrls[0].endsWith("/sw.js_data"))
            assertTrue(requestedUrls[1].contains("/results?"))
            assertTrue(requestedUrls[2].contains("/guide?"))
        } finally {
            YoutubeParsingHelper.resetClientVersion()
        }
    }

    @Test
    fun extractsClientVersionWithAndWithoutXssiPrefix() {
        val clientFields = List(16) { "null" }.joinToString(",") + ",\"2.20261201.00.00\""
        val data = "[[null,null,[[[$clientFields]]]]]"

        for (prefix in listOf("", ")]}'\n")) {
            assertEquals(
                "2.20261201.00.00",
                YoutubeParsingHelper.extractClientVersionFromServiceWorkerData(prefix + data)
            )
        }
    }

    @Test
    fun rejectsMissingVersionAndInvalidJson() {
        for (response in listOf("[]", "[[null,null,[[[]]]]]", "<html>Unavailable</html>")) {
            assertFailsWith<ParsingException> {
                YoutubeParsingHelper.extractClientVersionFromServiceWorkerData(response)
            }
        }
    }
}
