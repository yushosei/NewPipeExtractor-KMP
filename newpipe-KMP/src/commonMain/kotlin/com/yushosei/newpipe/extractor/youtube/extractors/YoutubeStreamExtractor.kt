/*
 * Created by Christian Schabesberger on 06.08.15.
 *
 * Copyright (C) 2019 Christian Schabesberger <chris.schabesberger@mailbox.org>
 * YoutubeStreamExtractor.java is part of NewPipe Extractor.
 *
 * NewPipe Extractor is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * NewPipe Extractor is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with NewPipe Extractor. If not, see <https://www.gnu.org/licenses/>.
 */
package com.yushosei.newpipe.extractor.youtube.extractors

import com.yushosei.newpipe.extractor.Image
import com.yushosei.newpipe.extractor.MetaInfo
import com.yushosei.newpipe.extractor.StreamingService
import com.yushosei.newpipe.extractor.downloader.Downloader
import com.yushosei.newpipe.extractor.exceptions.AgeRestrictedContentException
import com.yushosei.newpipe.extractor.exceptions.ContentNotAvailableException
import com.yushosei.newpipe.extractor.exceptions.ExtractionException
import com.yushosei.newpipe.extractor.exceptions.GeographicRestrictionException
import com.yushosei.newpipe.extractor.exceptions.PaidContentException
import com.yushosei.newpipe.extractor.exceptions.ParsingException
import com.yushosei.newpipe.extractor.exceptions.PrivateContentException
import com.yushosei.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException
import com.yushosei.newpipe.extractor.linkhandler.LinkHandler
import com.yushosei.newpipe.extractor.locale.Locale
import com.yushosei.newpipe.extractor.localization.ContentCountry
import com.yushosei.newpipe.extractor.localization.Localization
import com.yushosei.newpipe.extractor.stream.AudioStream
import com.yushosei.newpipe.extractor.stream.DeliveryMethod
import com.yushosei.newpipe.extractor.stream.Stream
import com.yushosei.newpipe.extractor.stream.StreamExtractor
import com.yushosei.newpipe.extractor.stream.StreamType
import com.yushosei.newpipe.extractor.stream.VideoStream
import com.yushosei.newpipe.extractor.utils.JsonUtils
import com.yushosei.newpipe.extractor.utils.LocaleCompat
import com.yushosei.newpipe.extractor.utils.Parser
import com.yushosei.newpipe.extractor.utils.Utils
import com.yushosei.newpipe.extractor.youtube.ItagItem
import com.yushosei.newpipe.extractor.youtube.ItagItem.ItagType
import com.yushosei.newpipe.extractor.youtube.PoTokenProvider
import com.yushosei.newpipe.extractor.youtube.YoutubeJavaScriptPlayerManager.deobfuscateSignature
import com.yushosei.newpipe.extractor.youtube.YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated
import com.yushosei.newpipe.extractor.youtube.YoutubeMetaInfoHelper
import com.yushosei.newpipe.extractor.youtube.YoutubeParsingHelper
import com.yushosei.newpipe.extractor.youtube.YoutubeParsingHelper.extractAudioTrackType
import com.yushosei.newpipe.extractor.youtube.YoutubeParsingHelper.generateContentPlaybackNonce
import com.yushosei.newpipe.extractor.youtube.YoutubeParsingHelper.getImagesFromThumbnailsArray
import com.yushosei.newpipe.extractor.youtube.YoutubeParsingHelper.getJsonPostResponse
import com.yushosei.newpipe.extractor.youtube.YoutubeParsingHelper.getTextFromObject
import com.yushosei.newpipe.extractor.youtube.YoutubeParsingHelper.prepareDesktopJsonBuilder
import com.yushosei.newpipe.extractor.youtube.YoutubeStreamHelper
import com.yushosei.newpipe.nanojson.JsonObject
import com.yushosei.newpipe.nanojson.JsonWriter
import io.ktor.utils.io.charsets.Charsets
import io.ktor.utils.io.core.toByteArray
import kotlin.math.roundToInt

internal class YoutubeStreamExtractor(service: StreamingService, linkHandler: LinkHandler) :
    StreamExtractor(service, linkHandler) {
    private var playerResponse: JsonObject? = null
    private var nextResponse: JsonObject? = null

    private var visionOsStreamingData: JsonObject? = null

    private var videoPrimaryInfoRenderer: JsonObject? = null
        /*//////////////////////////////////////////////////////////////////////////
            // newpipe.timeago.raw.Utils
            ////////////////////////////////////////////////////////////////////////// */
        get() {
            if (field != null) {
                return field
            }

            field = getVideoInfoRenderer("videoPrimaryInfoRenderer")
            return field
        }
    private var videoSecondaryInfoRenderer: JsonObject? = null
    private var playerMicroFormatRenderer: JsonObject? = null
    private var playerCaptionsTracklistRenderer: JsonObject? = null
    override var streamType: StreamType = StreamType.NONE

    // We need to store the contentPlaybackNonces because we need to append them to videoplayback
    // URLs (with the cpn parameter).
    private var visionOsCpn: String? = null

    override val name: String?
        get() {
            assertPageFetched()
            var title: String?

            // Try to get the video's original title, which is untranslated
            title = playerResponse!!.getObject("videoDetails").getString("title")

            if (Utils.isNullOrEmpty(title)) {
                title = getTextFromObject(videoPrimaryInfoRenderer!!.getObject("title"))

                if (Utils.isNullOrEmpty(title)) {
                    throw ParsingException("Could not get name")
                }
            }

            return title
        }

    override val thumbnails: List<Image>
        get() {
            assertPageFetched()
            try {
                return getImagesFromThumbnailsArray(
                    playerResponse!!.getObject("videoDetails")
                        .getObject("thumbnail")
                        .getArray("thumbnails")
                )
            } catch (e: Exception) {
                throw ParsingException("Could not get thumbnails")
            }
        }

    override val ageLimit: Int
        get() {
            val ageRestricted = getVideoSecondaryInfoRenderer()
                .getObject("metadataRowContainer")
                .getObject("metadataRowContainerRenderer")
                .getArray("rows")
                .filterIsInstance<JsonObject>() // Only JsonObjects
                .flatMap { metadataRow ->
                    metadataRow
                        .getObject("metadataRowRenderer")
                        .getArray("contents")
                        .filterIsInstance<JsonObject>()
                }
                .flatMap { content ->
                    content
                        .getArray("runs")
                        .filterIsInstance<JsonObject>()
                }
                .map { run -> run.getString("text", "") }
                .any { rowText -> rowText!!.contains("Age-restricted") }

            return if (ageRestricted) 18 else 0
        }

    override val length: Long
        get() {
            assertPageFetched()

            try {
                val duration = playerResponse!!
                    .getObject("videoDetails")
                    .getString("lengthSeconds")
                return duration!!.toLong()
            } catch (e: Exception) {
                val fallbackStreamingData = listOfNotNull(
                    visionOsStreamingData
                )
                return getDurationFromFirstAdaptiveFormat(fallbackStreamingData).toLong()
            }
        }

    private fun getDurationFromFirstAdaptiveFormat(streamingDatas: List<JsonObject>): Int {
        for (streamingData in streamingDatas) {
            val adaptiveFormats = streamingData.getArray(ADAPTIVE_FORMATS)
            if (adaptiveFormats.isEmpty()) continue

            val durationMs = adaptiveFormats.getObject(0)
                .getString("approxDurationMs")

            try {
                val seconds = durationMs!!.toLong() / 1000f
                return seconds.roundToInt()
            } catch (ignored: NumberFormatException) {
                // ignore and continue loop
            }
        }

        throw ParsingException("Could not get duration")
    }

    /**
     * Attempts to parse (and return) the offset to start playing the video from.
     *
     * @return the offset (in seconds), or 0 if no timestamp is found.
     */

    override val timeStamp: Long
        get() {
            val timestamp =
                getTimestampSeconds("((#|&|\\?)t=\\d*h?\\d*m?\\d+s?)")

            if (timestamp == -2L) {
                // Regex for timestamp was not found
                return 0
            }
            return timestamp
        }

    override val uploaderName: String
        get() {
            assertPageFetched()

            // Don't use the name in the videoSecondaryRenderer object to get real name of the uploader
            // The difference between the real name of the channel and the displayed name is especially
            // visible for music channels and autogenerated channels.
            val uploaderName = playerResponse!!.getObject("videoDetails").getString("author")
            if (Utils.isNullOrEmpty(uploaderName)) {
                throw ParsingException("Could not get uploader name")
            }

            return uploaderName!!
        }

    override val dashMpdUrl: String
        get() {
            assertPageFetched()
            return ""
        }

    override val hlsUrl: String
        get() {
            assertPageFetched()
            return visionOsStreamingData?.getString("hlsManifestUrl", "").orEmpty()
        }

    override suspend fun audioStreams(): List<AudioStream> {
        assertPageFetched()
        return getItags(
            ADAPTIVE_FORMATS,
            ItagType.AUDIO,
            audioStreamBuilderHelper,
            "audio"
        )
    }

    override suspend fun videoStreams(): List<VideoStream> {
        assertPageFetched()
        return getItags(
            FORMATS,
            ItagType.VIDEO,
            videoStreamBuilderHelper(areStreamsVideoOnly = false),
            "video"
        )
    }

    override suspend fun videoOnlyStreams(): List<VideoStream> {
        assertPageFetched()
        return getItags(
            ADAPTIVE_FORMATS,
            ItagType.VIDEO_ONLY,
            videoStreamBuilderHelper(areStreamsVideoOnly = true),
            "video-only"
        )
    }

    private fun setStreamType() {
        streamType =
            if (playerResponse!!.getObject(PLAYABILITY_STATUS)
                    .has("liveStreamability")
            ) {
                StreamType.LIVE_STREAM
            } else if (playerResponse!!.getObject("videoDetails")
                    .getBoolean("isPostLiveDvr", false)
            ) {
                StreamType.POST_LIVE_STREAM
            } else {
                StreamType.VIDEO_STREAM
            }
    }

    override val errorMessage: String?
        get() {
            return try {
                getTextFromObject(
                    playerResponse!!.getObject(PLAYABILITY_STATUS)
                        .getObject("errorScreen").getObject("playerErrorMessageRenderer")
                        .getObject("reason")
                )
            } catch (e: NullPointerException) {
                null // No error message
            }
        }

    override suspend fun onFetchPage(downloader: Downloader) {
        val videoId = id ?: throw ParsingException("Video ID is null")

        val localization = extractorLocalization
        val contentCountry = extractorContentCountry

        fetchVisionOsClient(localization, contentCountry, videoId)
        setStreamType()

        fetchWebClientMetadata(localization, contentCountry, videoId)

        val nextBody = JsonWriter.string(
            prepareDesktopJsonBuilder(localization, contentCountry)
                .value(YoutubeParsingHelper.VIDEO_ID, videoId)
                .value(YoutubeParsingHelper.CONTENT_CHECK_OK, true)
                .value(YoutubeParsingHelper.RACY_CHECK_OK, true)
                .done()
        )
            .toByteArray(Charsets.UTF_8)
        nextResponse = getJsonPostResponse(NEXT, nextBody, localization)
    }

    private suspend fun fetchVisionOsClient(
        localization: Localization,
        contentCountry: ContentCountry,
        videoId: String
    ) {
        visionOsCpn = generateContentPlaybackNonce()
        val response = YoutubeStreamHelper.getVisionOsPlayerResponse(
            contentCountry, localization, videoId, visionOsCpn
        )
        checkPlayabilityStatus(response.getObject(PLAYABILITY_STATUS))
        if (isPlayerResponseNotValid(response, videoId)) {
            throw ExtractionException("VISIONOS player response is not valid")
        }
        playerResponse = response
        visionOsStreamingData = response.getObject(STREAMING_DATA)
        playerCaptionsTracklistRenderer = response.getObject(CAPTIONS)
            .getObject(PLAYER_CAPTIONS_TRACKLIST_RENDERER)
    }

    private suspend fun fetchWebClientMetadata(
        localization: Localization,
        contentCountry: ContentCountry,
        videoId: String
    ) {
        try {
            val webPlayerResponse = YoutubeStreamHelper.getWebMetadataPlayerResponse(
                localization, contentCountry, videoId
            )

            if (!isPlayerResponseNotValid(webPlayerResponse, videoId)) {
                playerMicroFormatRenderer = webPlayerResponse.getObject("microformat")
                    .getObject("playerMicroformatRenderer")
            }
        } catch (_: Exception) {
            // Metadata from WEB client is optional for stream extraction.
        }

        if (playerMicroFormatRenderer == null) {
            playerMicroFormatRenderer = JsonObject()
        }
    }

    private fun getVideoSecondaryInfoRenderer(): JsonObject {
        if (videoSecondaryInfoRenderer != null) {
            return videoSecondaryInfoRenderer!!
        }

        videoSecondaryInfoRenderer = getVideoInfoRenderer("videoSecondaryInfoRenderer")
        return videoSecondaryInfoRenderer!!
    }

    private fun getVideoInfoRenderer(videoRendererName: String): JsonObject {
        return nextResponse!!.getObject("contents")
            .getObject("twoColumnWatchNextResults")
            .getObject("results")
            .getObject("results")
            .getArray("contents")
            .filterIsInstance<JsonObject>()
            .firstOrNull { it.has(videoRendererName) }
            ?.getObject(videoRendererName)
            ?: JsonObject()
    }

    private suspend fun <T : Stream> getItags(
        streamingDataKey: String,
        itagTypeWanted: ItagType,
        streamBuilderHelper: (ItagInfo?) -> T,
        streamTypeExceptionMessage: String
    ): List<T> {
        try {
            val videoId = id ?: throw ParsingException("Video ID is null")
            val streamList = mutableListOf<T>()

            getStreamsFromStreamingDataKey(
                videoId,
                visionOsStreamingData,
                streamingDataKey,
                itagTypeWanted,
                visionOsCpn,
                null
            ).map(streamBuilderHelper)
                .forEach { stream ->
                    if (!Stream.containSimilarStream(stream, streamList)) {
                        streamList.add(stream)
                    }
                }

            return streamList
        } catch (e: Exception) {
            throw ParsingException("Could not get $streamTypeExceptionMessage streams", e)
        }
    }

    private val audioStreamBuilderHelper: (ItagInfo?) -> AudioStream = { itagInfo ->
        val itagItem = itagInfo!!.itagItem

        val builder = AudioStream.Builder()
            .setId(itagItem.id.toString())
            .setContent(itagInfo.content, itagInfo.isUrl)
            .setMediaFormat(itagItem.mediaFormat)
            .setAverageBitrate(itagItem.averageBitrate)
            .setAudioTrackId(itagItem.audioTrackId)
            .setAudioTrackName(itagItem.audioTrackName)
            .setAudioLocale(itagItem.audioLocale)
            .setAudioTrackType(itagItem.audioTrackType)
            .setItagItem(itagItem)

        if (
            streamType == StreamType.LIVE_STREAM ||
            streamType == StreamType.POST_LIVE_STREAM ||
            !itagInfo.isUrl
        ) {
            builder.setDeliveryMethod(DeliveryMethod.DASH)
        }

        builder.build()
    }

    private fun videoStreamBuilderHelper(
        areStreamsVideoOnly: Boolean
    ): (ItagInfo?) -> VideoStream = { itagInfo ->
        val resolvedItagInfo = requireNotNull(itagInfo)
        val itagItem = resolvedItagInfo.itagItem
        val builder = VideoStream.Builder()
            .setId(itagItem.id.toString())
            .setContent(resolvedItagInfo.content, resolvedItagInfo.isUrl)
            .setMediaFormat(itagItem.mediaFormat)
            .setIsVideoOnly(areStreamsVideoOnly)
            .setItagItem(itagItem)
            .setResolution(itagItem.resolutionString ?: VideoStream.RESOLUTION_UNKNOWN)

        if (streamType != StreamType.VIDEO_STREAM || !resolvedItagInfo.isUrl) {
            builder.setDeliveryMethod(DeliveryMethod.DASH)
        }

        builder.build()
    }

    /**
     * Get the stream builder helper which will be used to build [VideoStream]s in
     * [.getItags]
     *
     *
     *
     * The `StreamBuilderHelper` will set the following attributes in the
     * [VideoStream]s built:
     *
     *  * the [ItagItem]'s id of the stream as its id;
     *  * [ItagInfo.getContent] and [ItagInfo.getIsUrl] as its content and
     * as the value of `isUrl`;
     *  * the media format returned by the [ItagItem] as its media format;
     *  * whether it is video-only with the `areStreamsVideoOnly` parameter
     *  * the [ItagItem];
     *  * the resolution, by trying to use, in this order:
     *
     *  1. the height returned by the [ItagItem] + `p` + the frame rate if
     * it is more than 30;
     *  1. the default resolution string from the [ItagItem];
     *  1. an empty string.
     *
     *
     *  * the [DASH delivery method][DeliveryMethod.DASH], for OTF streams, live streams
     * and ended streams.
     *
     *
     *
     *
     * Note that the [ItagItem] comes from an [ItagInfo] instance.
     *
     *
     * @param areStreamsVideoOnly whether the stream builder helper will set the video
     * streams as video-only streams
     * @return a stream builder helper to build [VideoStream]s
     */
    private suspend fun getStreamsFromStreamingDataKey(
        videoId: String,
        streamingData: JsonObject?,
        streamingDataKey: String,
        itagTypeWanted: ItagType,
        contentPlaybackNonce: String?,
        poToken: String?
    ): List<ItagInfo> {
        if (streamingData == null || !streamingData.has(streamingDataKey)) {
            return emptyList()
        }

        return streamingData.getArray(streamingDataKey)
            .filterIsInstance<JsonObject>()
            .mapNotNull { formatData ->
                try {
                    val itagItem = ItagItem.getItag(formatData.getInt("itag"))
                    if (itagItem.itagType == itagTypeWanted) {
                        buildAndAddItagInfoToList(
                            videoId, formatData, itagItem,
                            itagItem.itagType, contentPlaybackNonce, poToken
                        )
                    } else {
                        null
                    }
                } catch (_: ExtractionException) {
                    null
                }
            }
    }

    private suspend fun buildAndAddItagInfoToList(
        videoId: String,
        formatData: JsonObject,
        itagItem: ItagItem,
        itagType: ItagType,
        contentPlaybackNonce: String?,
        poToken: String?
    ): ItagInfo {
        var streamUrl: String?
        if (formatData.has("url")) {
            streamUrl = formatData.getString("url")
        } else {
            // This url has an obfuscated signature
            val cipherString = formatData.getString(
                CIPHER,
                formatData.getString(SIGNATURE_CIPHER)
            )
            val cipher = Parser.compatParseMap(cipherString.toString())
            val signature = deobfuscateSignature(
                videoId,
                cipher["s"] ?: ""
            )
            streamUrl = cipher["url"] + "&" + cipher["sp"] + "=" + signature
        }

        // Decode the n parameter if it is present
        // If it cannot be decoded, the stream cannot be used as streaming URLs return HTTP 403
        // responses if it has not the right value
        // Exceptions thrown by
        // YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated are so
        // propagated to the parent which ignores streams in this case
        streamUrl = getUrlWithThrottlingParameterDeobfuscated(
            videoId, streamUrl!!
        )

        // Add the content playback nonce to the stream URL
        streamUrl += "&${YoutubeParsingHelper.CPN}=$contentPlaybackNonce"

        // Add the poToken, if there is one
        if (poToken != null) {
            streamUrl += "&pot=$poToken"
        }

        val initRange = formatData.getObject("initRange")
        val indexRange = formatData.getObject("indexRange")
        val mimeType = formatData.getString("mimeType", "")
        val codec = if (mimeType.contains("codecs"))
            mimeType.split("\"".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()[1]
        else
            ""

        itagItem.bitrate = formatData.getInt("bitrate")
        itagItem.width = formatData.getInt("width")
        itagItem.height = formatData.getInt("height")
        itagItem.initStart = initRange.getString("start", "-1").toInt()
        itagItem.initEnd = initRange.getString("end", "-1").toInt()
        itagItem.indexStart = indexRange.getString("start", "-1").toInt()
        itagItem.indexEnd = indexRange.getString("end", "-1").toInt()
        itagItem.quality = formatData.getString("quality")
        itagItem.codec = codec

        if (streamType == StreamType.LIVE_STREAM || streamType == StreamType.POST_LIVE_STREAM) {
            itagItem.targetDurationSec = formatData.getInt("targetDurationSec")
        }

        if (itagType == ItagType.VIDEO || itagType == ItagType.VIDEO_ONLY) {
            itagItem.fps = formatData.getInt("fps")
        } else if (itagType == ItagType.AUDIO) {
            // YouTube return the audio sample rate as a string
            itagItem.sampleRate = formatData.getString("audioSampleRate")!!.toInt()
            itagItem.audioChannels = formatData.getInt(
                "audioChannels",  // Most audio streams have two audio channels, so use this value if the real
                // count cannot be extracted
                // Doing this prevents an exception when generating the
                // AudioChannelConfiguration element of DASH manifests of audio streams in
                // YoutubeDashManifestCreatorUtils
                2
            )

            val audioTrackId = formatData.getObject("audioTrack")
                .getString("id")
            if (!Utils.isNullOrEmpty(audioTrackId)) {
                itagItem.audioTrackId = audioTrackId
                val audioTrackIdLastLocaleCharacter = audioTrackId!!.indexOf(".")
                if (audioTrackIdLastLocaleCharacter != -1) {
                    // Audio tracks IDs are in the form LANGUAGE_CODE.TRACK_NUMBER
                    LocaleCompat.forLanguageTag(
                        audioTrackId.substring(0, audioTrackIdLastLocaleCharacter)
                    )?.let {
                        itagItem.audioLocale = it
                    }
                }
                itagItem.audioTrackType = extractAudioTrackType(streamUrl)
            }

            itagItem.audioTrackName = formatData.getObject("audioTrack")
                .getString("displayName")
        }

        // YouTube return the content length and the approximate duration as strings
        itagItem.contentLength = formatData.getString(
            "contentLength",
            ItagItem.CONTENT_LENGTH_UNKNOWN.toString()
        ).toLong()
        itagItem.approxDurationMs = formatData.getString(
            "approxDurationMs",
            ItagItem.APPROX_DURATION_MS_UNKNOWN.toString()
        ).toLong()

        val itagInfo = ItagInfo(streamUrl, itagItem)

        if (streamType == StreamType.VIDEO_STREAM) {
            itagInfo.isUrl = !formatData.getString("type", "")
                .equals("FORMAT_STREAM_TYPE_OTF", ignoreCase = true)
        } else {
            // We are currently not able to generate DASH manifests for running
            // livestreams, so because of the requirements of StreamInfo
            // objects, return these streams as DASH URL streams (even if they
            // are not playable).
            // Ended livestreams are returned as non URL streams
            itagInfo.isUrl = streamType != StreamType.POST_LIVE_STREAM
        }

        return itagInfo
    }

    /**
     * {@inheritDoc}
     * Should return a list of Frameset object that contains preview of stream frames
     *
     *
     * **Warning:** When using this method be aware
     * that the YouTube API very rarely returns framesets,
     * that are slightly too small e.g. framesPerPageX = 5, frameWidth = 160, but the url contains
     * a storyboard that is only 795 pixels wide (5*160 &gt; 795). You will need to handle this
     * "manually" to avoid errors.
     *
     * @see [
     * TeamNewPipe/NewPipe.11596](https://github.com/TeamNewPipe/NewPipe/pull/11596)
     */

    override val category: String
        get() {
            return playerMicroFormatRenderer!!.getString("category", "")
        }

    override val languageInfo: Locale?
        get() = null

    override val tags: List<String>
        get() = JsonUtils.getStringListFromJsonArray(
            playerResponse!!.getObject("videoDetails")
                .getArray("keywords")
        )

    override val metaInfo: List<MetaInfo>
        get() = YoutubeMetaInfoHelper.getMetaInfo(
            nextResponse!!
                .getObject("contents")
                .getObject("twoColumnWatchNextResults")
                .getObject("results")
                .getObject("results")
                .getArray("contents")
        )

    companion object {

        private const val FORMATS = "formats"
        private const val ADAPTIVE_FORMATS = "adaptiveFormats"
        private const val STREAMING_DATA = "streamingData"
        private const val NEXT = "next"
        private const val SIGNATURE_CIPHER = "signatureCipher"
        private const val CIPHER = "cipher"
        private const val PLAYER_CAPTIONS_TRACKLIST_RENDERER = "playerCaptionsTracklistRenderer"
        private const val CAPTIONS = "captions"
        private const val PLAYABILITY_STATUS = "playabilityStatus"

        private fun checkPlayabilityStatus(playabilityStatus: JsonObject) {
            val status = playabilityStatus.getString("status")
            if (status == null || status.equals("ok", ignoreCase = true)) {
                return
            }

            val reason = playabilityStatus.getString("reason")

            if (status.equals("login_required", ignoreCase = true)) {
                val privateMessage = playabilityStatus.getArray("messages")
                    .filterIsInstance<String>()
                    .any { it.contains("private", ignoreCase = true) }
                if (privateMessage || reason?.contains("private", ignoreCase = true) == true) {
                    throw PrivateContentException("This video is private")
                }
                if (reason?.contains("age") == true) {
                    throw AgeRestrictedContentException(
                        "This age-restricted video cannot be watched anonymously"
                    )
                }
            }

            if ((status.equals("unplayable", ignoreCase = true) || status.equals(
                    "error",
                    ignoreCase = true
                ))
                && reason != null
            ) {
                if (reason.contains("Music Premium")) {
                    throw YoutubeMusicPremiumContentException()
                }

                if (reason.contains("payment")) {
                    throw PaidContentException("This video is a paid video")
                }

                if (reason.contains("members-only")) {
                    throw PaidContentException(
                        "This video is only available"
                                + " for members of the channel of this video"
                    )
                }

                if (reason.contains("unavailable")) {
                    val detailedErrorMessage = getTextFromObject(
                        playabilityStatus
                            .getObject("errorScreen")
                            .getObject("playerErrorMessageRenderer")
                            .getObject("subreason")
                    )
                    if (detailedErrorMessage != null && detailedErrorMessage.contains("country")) {
                        throw GeographicRestrictionException(
                            "This video is not available in client's country."
                        )
                    } else {
                        throw ContentNotAvailableException(detailedErrorMessage ?: reason)
                    }
                }

                if (reason.contains("age-restricted")) {
                    throw AgeRestrictedContentException(
                        "This age-restricted video cannot be watched anonymously"
                    )
                }
            }

            throw ContentNotAvailableException("Got error: \"$reason\"")
        }

        /**
         * Checks whether a player response is invalid.
         *
         *
         *
         * If YouTube detects that requests come from a third party client, they may replace the real
         * player response by another one of a video saying that this content is not available on this
         * app and to watch it on the latest version of YouTube. This behavior has been observed on the
         * `ANDROID` client, see
         * [
 * https://github.com/TeamNewPipe/NewPipe/issues/8713](https://github.com/TeamNewPipe/NewPipe/issues/8713).
         *
         *
         *
         *
         * YouTube may also sometimes for currently unknown reasons rate-limit an IP, and replace the
         * real one by a player response with a video that says that the requested video is
         * unavailable. This behaviour has been observed in Piped on the InnerTube clients used by the
         * extractor (`ANDROID` and `WEB` clients) which should apply for all clients, see
         * [
 * https://github.com/TeamPiped/Piped/issues/2487](https://github.com/TeamPiped/Piped/issues/2487).
         *
         *
         *
         *
         * We can detect this by checking whether the video ID of the player response returned is the
         * same as the one requested by the extractor.
         *
         *
         * @param playerResponse a player response from any client
         * @param videoId        the video ID of the content requested
         * @return whether the video ID of the player response is not equal to the one requested
         */
        private fun isPlayerResponseNotValid(
            playerResponse: JsonObject,
            videoId: String
        ): Boolean {
            return videoId != playerResponse.getObject("videoDetails")
                .getString("videoId")
        }

        /** Retained for source compatibility; the visionOS client does not use poTokens. */
        @Deprecated("The visionOS client does not use poTokens")
        @Suppress("UNUSED_PARAMETER")
        fun setPoTokenProvider(poTokenProvider: PoTokenProvider?) = Unit

        /** Retained for source compatibility; HLS is now fetched with the visionOS client. */
        @Deprecated("The legacy IOS client is no longer supported")
        @Suppress("UNUSED_PARAMETER")
        fun setFetchIosClient(fetchIosClient: Boolean) = Unit
    }
}
