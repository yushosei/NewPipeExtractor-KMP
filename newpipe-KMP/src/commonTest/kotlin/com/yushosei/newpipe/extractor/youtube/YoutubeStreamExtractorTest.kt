package com.yushosei.newpipe.extractor.youtube

import com.yushosei.newpipe.extractor.NewPipe
import com.yushosei.newpipe.extractor.ServiceList
import com.yushosei.newpipe.extractor.downloader.Downloader
import com.yushosei.newpipe.extractor.downloader.Request
import com.yushosei.newpipe.extractor.downloader.Response
import com.yushosei.newpipe.extractor.exceptions.ExtractionException
import com.yushosei.newpipe.extractor.exceptions.PrivateContentException
import com.yushosei.newpipe.extractor.stream.StreamType
import com.yushosei.newpipe.extractor.youtube.extractors.YoutubeStreamExtractor
import com.yushosei.newpipe.extractor.youtube.linkHandler.YoutubeStreamLinkHandlerFactory
import com.yushosei.newpipe.nanojson.JsonParser
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class YoutubeStreamExtractorTest {
    @AfterTest
    fun resetClientVersion() = YoutubeParsingHelper.resetClientVersion()

    @Test
    fun extractsStreamsFromVisionOsWhenOptionalWebMetadataFails() = runBlocking {
        YoutubeParsingHelper.resetClientVersion()
        val downloader = FakeYoutubeDownloader()
        NewPipe.init(downloader)
        val extractor = createExtractor()

        extractor.fetchPage()

        assertEquals("Fixture video", extractor.name)
        assertEquals(StreamType.VIDEO_STREAM, extractor.streamType)
        assertEquals(214L, extractor.length)
        assertEquals(HLS_URL, extractor.hlsUrl)
        assertEquals("140", extractor.audioStreams().single().id)
        assertEquals("18", extractor.videoStreams().single().id)
        assertEquals("137", extractor.videoOnlyStreams().single().id)
        assertTrue(extractor.audioStreams().single().content.contains("&cpn="))
        assertEquals(listOf("VISIONOS", "WEB"), downloader.playerClients)
    }

    @Test
    fun rejectsAPlayerResponseForAnotherVideo() = runBlocking {
        NewPipe.init(FakeYoutubeDownloader(PLAYER_RESPONSE.replace(VIDEO_ID, "wrongVideoId")))

        val error = assertFailsWith<ExtractionException> { createExtractor().fetchPage() }

        assertEquals("VISIONOS player response is not valid", error.message)
    }

    @Test
    fun preservesPrivateVideoErrorWhenLoginReasonIsGeneric() = runBlocking<Unit> {
        NewPipe.init(FakeYoutubeDownloader("""
            {"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to continue",
              "messages":["This video is private"]}}
        """.trimIndent()))

        assertFailsWith<PrivateContentException> { createExtractor().fetchPage() }
    }

    private fun createExtractor() = YoutubeStreamExtractor(
        ServiceList.YouTube,
        YoutubeStreamLinkHandlerFactory.instance.fromUrl("https://www.youtube.com/watch?v=$VIDEO_ID")
    )

    private class FakeYoutubeDownloader(
        private val visionResponse: String = PLAYER_RESPONSE
    ) : Downloader() {
        val playerClients = mutableListOf<String>()

        override suspend fun execute(request: Request): Response {
            val url = request.url()
            val body = when {
                url == "https://www.youtube.com/sw.js_data" -> {
                    val fields = List(16) { "null" }.joinToString(",") + ",\"2.20261201.00.00\""
                    ")]}'\n[[null,null,[[[$fields]]]]]"
                }
                url.contains("/visitor_id?") ->
                    """{"responseContext":{"visitorData":"fixture-visitor-data"}}"""
                url.contains("/player?") -> {
                    val client = JsonParser.`object`().from(request.dataToSend()!!.decodeToString())
                        .getObject("context").getObject("client").getString("clientName")!!
                    playerClients += client
                    when (client) {
                        "VISIONOS" -> visionResponse
                        "WEB" -> throw ExtractionException("Optional WEB metadata is unavailable")
                        else -> error("Unexpected legacy YouTube client: $client")
                    }
                }
                url.contains("/next?") -> """{"contents":{},"responseContext":{"visitorData":"fixture"}}"""
                else -> error("Unexpected request: ${request.httpMethod()} $url")
            }
            return Response(
                responseCode = 200,
                responseMessage = "OK",
                responseHeaders = mapOf("Content-Type" to listOf("application/json")),
                responseBody = body.padEnd(80, ' '),
                latestUrl = url
            )
        }
    }

    private companion object {
        const val VIDEO_ID = "jNQXAC9IVRw"
        const val HLS_URL = "https://media.example/master.m3u8?expire=123&token=fixture"
        val PLAYER_RESPONSE = """
            {
              "playabilityStatus":{"status":"OK"},
              "videoDetails":{"videoId":"$VIDEO_ID","title":"Fixture video","author":"Fixture uploader"},
              "streamingData":{
                "hlsManifestUrl":"$HLS_URL",
                "formats":[{
                  "itag":18,"url":"https://media.example/progressive.mp4?itag=18",
                  "mimeType":"video/mp4","width":640,"height":360,"fps":30
                }],
                "adaptiveFormats":[
                  {"itag":140,"url":"https://media.example/audio.m4a?itag=140",
                   "mimeType":"audio/mp4","audioSampleRate":"44100","approxDurationMs":"213886"},
                  {"itag":137,"url":"https://media.example/video.mp4?itag=137",
                   "mimeType":"video/mp4","width":1920,"height":1080,"fps":30}
                ]
              }
            }
        """.trimIndent()
    }
}
