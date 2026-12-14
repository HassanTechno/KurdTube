package com.techno.kurdtube.backend.download

import com.techno.kurdtube.backend.utils.LOG
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.net.URLConnection
import java.net.URLDecoder

/** The player API did not hand out a usable stream. */
class YoutubeResolutionException(
    message: String,
) : IOException(message)

/** An audio stream of a video, ready to be downloaded. */
data class YoutubeAudioStream(
    val videoId: String,
    val title: String,
    val downloadUrl: String,
    val mimeType: String,
    val contentLength: Long,
)

/** One entry of a YouTube playlist. */
data class YoutubePlaylistVideo(
    val videoId: String,
    val title: String,
)

/** A resolved YouTube playlist; [videos] contains every page of the playlist. */
data class YoutubePlaylistInfo(
    val playlistId: String,
    val title: String,
    val videos: List<YoutubePlaylistVideo>,
)

/** The part of a playlist response that a single request returns. */
internal data class ParsedPlaylistPage(
    val title: String?,
    val videos: List<YoutubePlaylistVideo>,
    val continuation: String?,
)

/**
 * Resolves the download link of a video with the InnerTube player API.
 *
 * The web player of YouTube switched to SABR: it fetches the media in opaque chunks from
 * `/videoplayback` without `mime`/`itag`/`range`, so the old trick of sniffing the request
 * of the WebView no longer produces a file. The player API of the mobile clients still
 * answers with plain signed URLs, so the link is requested here instead.
 *
 * Several clients are tried, because YouTube sometimes blocks a single client for a
 * network without being signed in.
 */
object YoutubeApi {
    private const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val BROWSE_URL = "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 15_000

    /** Continues pages until this limit, so a broken response cannot loop forever. */
    private const val MAX_PLAYLIST_PAGES = 50
    private const val MAX_PLAYLIST_VIDEOS = 1000

    /** Only the beginning of the watch page is read; the visitor id is in the first script. */
    private const val VISITOR_PAGE_CHARS = 300_000

    private val visitorDataPattern = Regex("\"visitorData\":\"([^\"]+)\"")

    /** One visitor id per app run is enough, YouTube does not expire it quickly. */
    @Volatile
    private var cachedVisitorData: String? = null

    private data class Client(
        val name: String,
        val version: String,
        val clientId: String,
        val userAgent: String,
        val contextValues: Map<String, Any>,
        /** YouTube only hands out full-length URLs when the visitor id is known. */
        val needsVisitorData: Boolean = false,
    )

    /**
     * The clients are tried in this order. VISIONOS first: since YouTube's SABR rollout the
     * mobile clients hand out prefetch URLs that stop after roughly one megabyte, while the
     * visionOS client still returns a URL that serves the whole file. This is the same
     * client that yt-dlp uses by default.
     */
    private val clients =
        listOf(
            Client(
                name = "VISIONOS",
                version = "1.02",
                clientId = "101",
                userAgent =
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
                        "(KHTML, like Gecko) Version/26.0 Safari/605.1.15",
                contextValues =
                    mapOf(
                        "deviceMake" to "Apple",
                        "deviceModel" to "RealityDevice17,1",
                        "osName" to "visionOS",
                        "osVersion" to "26.5.23O471",
                        "timeZone" to "UTC",
                        "utcOffsetMinutes" to 0,
                    ),
                needsVisitorData = true,
            ),
            Client(
                name = "ANDROID",
                version = "20.05.46",
                clientId = "3",
                userAgent = "com.google.android.youtube/20.05.46 (Linux; U; Android 13) gzip",
                contextValues =
                    mapOf(
                        "androidSdkVersion" to 33,
                        "osName" to "Android",
                        "osVersion" to "13",
                    ),
            ),
            Client(
                name = "IOS",
                version = "20.10.4",
                clientId = "5",
                userAgent =
                    "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)",
                contextValues =
                    mapOf(
                        "deviceModel" to "iPhone16,2",
                        "osName" to "iPhone",
                        "osVersion" to "18.1.0.22B83",
                    ),
            ),
        )

    private val videoIdPattern = Regex("[A-Za-z0-9_-]{11}")
    private val playlistIdPattern = Regex("[A-Za-z0-9_-]{10,}")

    /**
     * Reads the video id out of a watch/share link, `null` for every other page
     * (home, search, channel, ...).
     */
    fun extractVideoId(videoUrl: String): String? {
        val uri =
            try {
                URI(videoUrl)
            } catch (error: Exception) {
                return null
            }

        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val path = uri.path.orEmpty()

        val id =
            when {
                host == "youtu.be" -> {
                    path.trim('/').substringBefore('/')
                }

                host == "youtube.com" || host.endsWith(".youtube.com") -> {
                    when {
                        path.trimEnd('/') == "/watch" -> parseQuery(uri.rawQuery)["v"]
                        path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/')
                        path.startsWith("/live/") -> path.removePrefix("/live/").substringBefore('/')
                        path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore('/')
                        else -> null
                    }
                }

                else -> {
                    null
                }
            }

        return id?.takeIf { videoIdPattern.matches(it) }
    }

    /**
     * Reads the playlist id out of a playlist page. Only the dedicated playlist page is
     * reported: a watch link with `list=` should keep offering the single video.
     */
    fun extractPlaylistId(url: String): String? {
        val uri =
            try {
                URI(url)
            } catch (_: Exception) {
                return null
            }

        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val isYoutube = host == "youtube.com" || host.endsWith(".youtube.com")
        if (!isYoutube) return null
        if (uri.path.orEmpty().trimEnd('/') != "/playlist") return null

        return parseQuery(uri.rawQuery)["list"]
            ?.takeIf { playlistIdPattern.matches(it) }
    }

    private val urlPattern = Regex("""https?://[^\s]+""")

    /**
     * Reads the first YouTube link out of shared text. The YouTube app shares the title
     * and the link together, so the whole text cannot be used as a URL.
     */
    fun extractYoutubeUrl(text: String): String? =
        urlPattern
            .findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ')', ']', '}', '"', '\'', '،', '؛', '…') }
            .firstOrNull { extractVideoId(it) != null }

    /**
     * Reads the first YouTube playlist page out of shared text. A watch link that also
     * carries `list=` is not reported here; only a dedicated playlist share is imported.
     */
    fun extractPlaylistUrl(text: String): String? =
        urlPattern
            .findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ')', ']', '}', '"', '\'', '،', '؛', '…') }
            .firstOrNull { extractPlaylistId(it) != null }

    /**
     * Blocking: asks every client and keeps the best audio stream, so the user gets the
     * highest quality stream that the network currently serves.
     *
     * @param proxy optional proxy for the whole request; googlevideo binds the returned
     * URLs to the IP that asked for them, so the download has to reuse this proxy.
     * @throws YoutubeResolutionException when no client returned an audio stream.
     */
    fun resolveAudio(
        videoId: String,
        proxy: Proxy? = null,
    ): YoutubeAudioStream {
        var lastError: Exception? = null

        // the visionOS client serves the whole file, the mobile clients only a prefetch
        for (client in clients.filter { it.needsVisitorData }) {
            try {
                return resolveWith(client, videoId, proxy)
            } catch (error: Exception) {
                LOG("YoutubeApi ${client.name} failed: ${error.message}")
                lastError = error
            }
        }

        var bestStream: YoutubeAudioStream? = null

        for (client in clients.filterNot { it.needsVisitorData }) {
            try {
                val stream = resolveWith(client, videoId, proxy)

                if (bestStream == null) {
                    bestStream = stream
                } else if (isBetter(stream, bestStream)) {
                    bestStream = stream
                }
            } catch (error: Exception) {
                LOG("YoutubeApi ${client.name} failed: ${error.message}")
                lastError = error
            }
        }

        return bestStream
            ?: throw YoutubeResolutionException(
                "no client returned an audio stream (${lastError?.message})",
            )
    }

    /**
     * Blocking: resolves every video of a playlist, including the continuation pages, so a
     * full playlist can be downloaded instead of only the first 20 entries.
     *
     * @throws YoutubeResolutionException when no client returned the playlist.
     */
    fun resolvePlaylist(
        playlistId: String,
        proxy: Proxy? = null,
    ): YoutubePlaylistInfo {
        var lastError: Exception? = null

        // ANDROID returns the classic playlistVideoRenderer list, which is the most stable
        // shape. VISIONOS is a working fallback, WEB is kept last because it may only
        // return the new lockup renderer.
        for (client in playlistClients) {
            try {
                return resolvePlaylistWith(client, playlistId, proxy)
            } catch (error: Exception) {
                LOG("YoutubeApi playlist ${client.name} failed: ${error.message}")
                lastError = error
            }
        }

        throw YoutubeResolutionException(
            "no client returned the playlist (${lastError?.message})",
        )
    }

    private fun resolvePlaylistWith(
        client: Client,
        playlistId: String,
        proxy: Proxy?,
    ): YoutubePlaylistInfo {
        val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
        val firstPage = parsePlaylistPage(requestBrowse(client, browseId, null, proxy))

        val title = firstPage.title?.takeIf { it.isNotBlank() } ?: playlistId
        val videos = firstPage.videos.toMutableList()
        val seenContinuations = mutableSetOf<String>()
        var continuation = firstPage.continuation
        var pages = 0

        while (continuation != null && pages < MAX_PLAYLIST_PAGES &&
            videos.size < MAX_PLAYLIST_VIDEOS
        ) {
            if (!seenContinuations.add(continuation)) break

            val page =
                parsePlaylistPage(
                    requestBrowse(client, browseId = null, continuation = continuation, proxy = proxy),
                )

            videos.addAll(page.videos)
            continuation = page.continuation
            pages++
        }

        if (videos.isEmpty()) {
            throw YoutubeResolutionException("the playlist has no videos")
        }

        return YoutubePlaylistInfo(
            playlistId = playlistId,
            title = title,
            videos =
                videos
                    .distinctBy { it.videoId }
                    .take(MAX_PLAYLIST_VIDEOS),
        )
    }

    /** ANDROID first; the visionOS and iOS clients are fallbacks. */
    private val playlistClients: List<Client>
        get() = listOf(clients[1], clients[0], clients[2])

    /**
     * Picks the better stream: AAC in an MP4 container first (every device can play it and
     * it fits into the music collection), then the higher bitrate.
     */
    private fun isBetter(
        stream: YoutubeAudioStream,
        other: YoutubeAudioStream,
    ): Boolean {
        val streamPreferred = stream.mimeType.startsWith("audio/mp4")
        val otherPreferred = other.mimeType.startsWith("audio/mp4")

        if (streamPreferred != otherPreferred) return streamPreferred

        return stream.contentLength > other.contentLength
    }

    private fun resolveWith(
        client: Client,
        videoId: String,
        proxy: Proxy?,
    ): YoutubeAudioStream {
        val response = request(client, videoId, proxy)
        return parsePlayerResponse(videoId, response)
    }

    private fun request(
        client: Client,
        videoId: String,
        proxy: Proxy?,
    ): String {
        val extraHeaders = mutableMapOf<String, String>()

        if (client.needsVisitorData) {
            // without it YouTube answers LOGIN_REQUIRED ("confirm you're not a bot")
            extraHeaders["X-Goog-Visitor-Id"] = getVisitorData(videoId, proxy)
            extraHeaders["Origin"] = "https://www.youtube.com"
            extraHeaders["Accept-Language"] = "en-us,en;q=0.5"
        }

        return post(
            client = client,
            url = PLAYER_URL,
            body = buildRequestBody(client, videoId),
            proxy = proxy,
            extraHeaders = extraHeaders,
        )
    }

    private fun requestBrowse(
        client: Client,
        browseId: String?,
        continuation: String?,
        proxy: Proxy?,
    ): String {
        val body =
            JSONObject()
                .apply {
                    put("context", JSONObject().put("client", buildClientContext(client)))
                    if (continuation != null) {
                        put("continuation", continuation)
                    } else {
                        put("browseId", browseId)
                    }
                }.toString()

        return post(client, BROWSE_URL, body, proxy)
    }

    private fun post(
        client: Client,
        url: String,
        body: String,
        proxy: Proxy?,
        extraHeaders: Map<String, String> = emptyMap(),
    ): String {
        val connection =
            (openConnection(URL(url), proxy) as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", client.userAgent)
                setRequestProperty("X-YouTube-Client-Name", client.clientId)
                setRequestProperty("X-YouTube-Client-Version", client.version)

                extraHeaders.forEach { (name, value) ->
                    setRequestProperty(name, value)
                }
            }

        try {
            connection.outputStream.use { output ->
                output.write(body.toByteArray(Charsets.UTF_8))
            }

            val responseCode = connection.responseCode
            val stream =
                if (responseCode in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }

            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

            if (responseCode !in 200..299) {
                throw YoutubeResolutionException(
                    "YouTube request failed (HTTP $responseCode)",
                )
            }

            return text
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Reads the visitor data out of the watch page. YouTube expects it together with the
     * visionOS player request; without it the request is answered with LOGIN_REQUIRED.
     *
     * The cached id is reused through any proxy: it belongs to the YouTube session, not to
     * the exit IP.
     */
    private fun getVisitorData(
        videoId: String,
        proxy: Proxy?,
    ): String {
        cachedVisitorData?.let { return it }

        val userAgent = clients.first { it.needsVisitorData }.userAgent
        val connection =
            (
                openConnection(
                    URL("https://www.youtube.com/watch?v=$videoId"),
                    proxy,
                ) as HttpURLConnection
            ).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept-Language", "en-us,en;q=0.5")
            }

        try {
            val page =
                connection.inputStream.bufferedReader().use { reader ->
                    val buffer = CharArray(VISITOR_PAGE_CHARS)
                    var count = 0

                    while (count < buffer.size) {
                        val read = reader.read(buffer, count, buffer.size - count)
                        if (read <= 0) break
                        count += read
                    }

                    String(buffer, 0, count)
                }

            val encoded =
                visitorDataPattern.find(page)?.groupValues?.get(1)
                    ?: throw YoutubeResolutionException("the watch page has no visitor data")

            return URLDecoder.decode(encoded, "UTF-8").also { cachedVisitorData = it }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * `URL.openConnection(proxy)` rejects a null proxy, so the direct path keeps using the
     * plain overload.
     */
    private fun openConnection(
        url: URL,
        proxy: Proxy?,
    ): URLConnection = if (proxy == null) url.openConnection() else url.openConnection(proxy)

    private fun buildClientContext(client: Client): JSONObject =
        JSONObject().apply {
            put("clientName", client.name)
            put("clientVersion", client.version)
            put("hl", "en")
            put("gl", "US")
            put("userAgent", client.userAgent)

            client.contextValues.forEach { (key, value) -> put(key, value) }
        }

    private fun buildRequestBody(
        client: Client,
        videoId: String,
    ): String =
        JSONObject()
            .apply {
                put("context", JSONObject().put("client", buildClientContext(client)))
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }.toString()

    /**
     * Reads the title, the videos and the next continuation page out of a browse response.
     * Kept free of network code so both renderer shapes can be unit tested.
     */
    internal fun parsePlaylistPage(response: String): ParsedPlaylistPage {
        val json = JSONObject(response)

        return ParsedPlaylistPage(
            title = findPlaylistTitle(json),
            videos = findPlaylistVideos(json),
            continuation = findPlaylistContinuation(json),
        )
    }

    private fun findPlaylistTitle(root: JSONObject): String? {
        root
            .optJSONObject("metadata")
            ?.optJSONObject("playlistMetadataRenderer")
            ?.optString("title")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        findFirstObject(root, "playlistHeaderRenderer")
            ?.optJSONObject("title")
            ?.let(::readText)
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        findFirstObject(root, "playlistSidebarPrimaryInfoRenderer")
            ?.optJSONObject("title")
            ?.let(::readText)
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        findFirstObject(root, "pageHeaderRenderer")
            ?.optString("pageTitle")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        findFirstObject(root, "pageHeaderViewModel")
            ?.optJSONObject("title")
            ?.optJSONObject("dynamicTextViewModel")
            ?.optJSONObject("text")
            ?.optString("content")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        return null
    }

    private fun findPlaylistVideos(root: JSONObject): List<YoutubePlaylistVideo> {
        val videos = linkedMapOf<String, YoutubePlaylistVideo>()

        visitObjects(root) { objectValue ->
            objectValue.optJSONObject("playlistVideoRenderer")?.let { renderer ->
                val videoId = renderer.optString("videoId")
                if (videoIdPattern.matches(videoId)) {
                    val title =
                        readText(renderer.optJSONObject("title"))
                            ?.takeIf { it.isNotBlank() }
                            ?: videoId
                    videos.putIfAbsent(videoId, YoutubePlaylistVideo(videoId, title))
                }
            }

            objectValue.optJSONObject("lockupViewModel")?.let { renderer ->
                if (renderer.optString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") {
                    val videoId = renderer.optString("contentId")
                    if (videoIdPattern.matches(videoId)) {
                        val title =
                            renderer
                                .optJSONObject("metadata")
                                ?.optJSONObject("lockupMetadataViewModel")
                                ?.optJSONObject("title")
                                ?.optString("content")
                                ?.takeIf { it.isNotBlank() }
                                ?: videoId
                        videos.putIfAbsent(videoId, YoutubePlaylistVideo(videoId, title))
                    }
                }
            }
        }

        return videos.values.toList()
    }

    private fun findPlaylistContinuation(root: JSONObject): String? {
        val list =
            findFirstObject(root, "playlistVideoListRenderer")
                ?: findFirstObject(root, "playlistVideoListContinuation")

        list
            ?.optJSONArray("continuations")
            ?.optJSONObject(0)
            ?.optJSONObject("nextContinuationData")
            ?.optString("continuation")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        list
            ?.optJSONArray("contents")
            ?.let { contents ->
                for (index in 0 until contents.length()) {
                    contents
                        .optJSONObject(index)
                        ?.optJSONObject("continuationItemRenderer")
                        ?.optJSONObject("continuationEndpoint")
                        ?.optJSONObject("continuationCommand")
                        ?.optString("token")
                        ?.takeIf { it.isNotBlank() }
                        ?.let { return it }
                }
            }

        var token: String? = null
        visitObjects(root) { objectValue ->
            if (token == null) {
                token =
                    objectValue
                        .optJSONObject("nextContinuationData")
                        ?.optString("continuation")
                        ?.takeIf { it.isNotBlank() }
            }
        }

        return token
    }

    private fun readText(value: JSONObject?): String? {
        if (value == null) return null

        value
            .optString("simpleText")
            .takeIf { it.isNotBlank() }
            ?.let { return it }

        val runs = value.optJSONArray("runs") ?: return null
        return (0 until runs.length())
            .mapNotNull { runs.optJSONObject(it)?.optString("text") }
            .joinToString("")
            .takeIf { it.isNotBlank() }
    }

    private fun findFirstObject(
        root: JSONObject,
        key: String,
    ): JSONObject? {
        var found: JSONObject? = null

        visitObjects(root) { objectValue ->
            if (found == null) {
                found = objectValue.optJSONObject(key)
            }
        }

        return found
    }

    private fun visitObjects(
        root: JSONObject,
        visitor: (JSONObject) -> Unit,
    ) {
        visitor(root)

        for (key in root.keys()) {
            when (val value = root.opt(key)) {
                is JSONObject -> {
                    visitObjects(value, visitor)
                }

                is org.json.JSONArray -> {
                    for (index in 0 until value.length()) {
                        (value.opt(index) as? JSONObject)?.let {
                            visitObjects(it, visitor)
                        }
                    }
                }
            }
        }
    }

    /**
     * Picks the audio stream out of a player response. Kept free of network code so the
     * format selection can be unit tested.
     *
     * AAC in an MP4 container is preferred: it is decodable on every device and the file
     * can be stored in the music collection without a transcoding step.
     */
    internal fun parsePlayerResponse(
        videoId: String,
        response: String,
    ): YoutubeAudioStream {
        val json = JSONObject(response)

        val playabilityStatus = json.optJSONObject("playabilityStatus")
        val status = playabilityStatus?.optString("status").orEmpty()

        if (status != "OK") {
            val reason = playabilityStatus?.optString("reason").orEmpty()
            throw YoutubeResolutionException(
                if (status.isBlank()) {
                    "the player response has no status"
                } else {
                    "the video is not playable ($status${if (reason.isBlank()) "" else ": $reason"})"
                },
            )
        }

        val title =
            json
                .optJSONObject("videoDetails")
                ?.optString("title")
                ?.takeIf { it.isNotBlank() }
                ?: videoId

        val formats =
            json
                .optJSONObject("streamingData")
                ?.optJSONArray("adaptiveFormats")
                ?: throw YoutubeResolutionException("the player response has no streaming data")

        val audioFormats =
            (0 until formats.length())
                .mapNotNull { formats.optJSONObject(it) }
                .filter { format ->
                    format.optString("mimeType").startsWith("audio/") &&
                        format.optString("url").isNotBlank()
                }

        if (audioFormats.isEmpty()) {
            throw YoutubeResolutionException("the player response has no audio stream")
        }

        val best =
            audioFormats
                .sortedWith(
                    compareByDescending<JSONObject> { isPreferred(it.optString("mimeType")) }
                        .thenByDescending { it.optLong("bitrate") },
                ).first()

        return YoutubeAudioStream(
            videoId = videoId,
            title = title,
            downloadUrl = best.optString("url"),
            mimeType = best.optString("mimeType").substringBefore(';').trim(),
            contentLength = best.optLong("contentLength", -1L),
        )
    }

    /** MP4/AAC first, then WebM/Opus, so the file fits into the music collection. */
    private fun isPreferred(mimeType: String): Boolean {
        if (!mimeType.startsWith("audio/mp4")) return false

        // ec-3 (Dolby) is not decodable on most devices
        val codecs = mimeType.substringAfter("codecs=", "")
        return codecs.contains("mp4a")
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()

        return rawQuery
            .split('&')
            .filter { it.isNotEmpty() }
            .associate { pair ->
                val name = decode(pair.substringBefore('='))
                val value = decode(pair.substringAfter('=', ""))
                name to value
            }
    }

    private fun decode(value: String): String =
        try {
            URLDecoder.decode(value, "UTF-8")
        } catch (error: Exception) {
            value
        }
}
