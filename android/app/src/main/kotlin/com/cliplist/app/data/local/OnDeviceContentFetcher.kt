package com.cliplist.app.data.local

import android.content.Context
import android.net.Uri
import android.text.Html
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

data class ExtractedContent(
    val platform: String,
    val contentType: String,
    val title: String = "",
    val creator: String = "",
    val description: String = "",
    val transcript: String = "",
    val thumbnailRelPath: String = "",
    val remoteThumbnailUrl: String = "",
    val imageFiles: List<File> = emptyList(),
    val videoFile: File? = null,
    val error: String = "",
)

class OnDeviceContentFetcher(context: Context) {
    private val appContext = context.applicationContext
    private val mediaRoot = File(appContext.filesDir, "media").apply { mkdirs() }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val browserUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val embedUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
    private val previewUa = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"

    fun mediaDirForSource(sourceId: Long): File =
        File(mediaRoot, "source_$sourceId").apply { mkdirs() }

    fun fetchThumbnailOnly(sourceId: Long, url: String, platform: String): String {
        val workDir = mediaDirForSource(sourceId)
        val result = when (platform.lowercase()) {
            "youtube" -> {
                val vid = extractYoutubeVideoId(url)
                if (vid.isBlank()) ExtractedContent(platform = platform, contentType = "video")
                else {
                    val dest = File(workDir, "thumb.jpg")
                    val remote = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                    val rel = if (downloadBinary(remote, dest, 5L * 1024 * 1024, requireImage = true)) relPath(dest) else remote
                    ExtractedContent(platform = platform, contentType = "video", thumbnailRelPath = rel, remoteThumbnailUrl = remote)
                }
            }
            "instagram" -> fetchInstagram(url, workDir, downloadVideo = false)
            else -> fetchGenericWeb(url, workDir, "")
        }
        return result.thumbnailRelPath.ifBlank { result.remoteThumbnailUrl }
    }

    fun fetchForSource(
        sourceId: Long,
        url: String,
        platform: String,
        contentType: String,
        userNotes: String,
        existingMediaFiles: List<String>,
    ): ExtractedContent {
        val workDir = mediaDirForSource(sourceId)

        if (contentType == "screenshot" || existingMediaFiles.isNotEmpty()) {
            val files = existingMediaFiles.map { File(mediaRoot, it) }.filter { it.isFile }
            return ExtractedContent(
                platform = platform,
                contentType = "screenshot",
                title = "Shared Screenshots",
                description = userNotes,
                thumbnailRelPath = existingMediaFiles.firstOrNull().orEmpty(),
                imageFiles = files,
            )
        }

        return when (platform) {
            "youtube" -> fetchYouTube(url, workDir)
            "instagram" -> fetchInstagram(url, workDir)
            else -> fetchGenericWeb(url, workDir, userNotes)
        }
    }

    private fun fetchYouTube(url: String, workDir: File): ExtractedContent {
        val lower = url.lowercase()
        val parsed = runCatching { Uri.parse(url) }.getOrNull()
        val pathLower = parsed?.path.orEmpty().lowercase()
        val isCommunityPost = pathLower.contains("/post/") ||
            pathLower.endsWith("/posts") ||
            (parsed?.getQueryParameter("lb") != null && (pathLower.contains("/community") || lower.contains("youtube.com")))

        if (isCommunityPost) {
            return fetchYouTubeCommunityPost(url, workDir)
        }

        val isShort = lower.contains("/shorts/")
        val cType = if (isShort) "short" else "video"
        val videoId = extractYoutubeVideoId(url)
        if (videoId.isBlank()) {
            return fetchGenericWeb(url, workDir, "")
        }

        var title = ""
        var creator = ""
        var description = ""
        var transcript = ""
        var videoFile: File? = null
        var thumbRel = ""

        val thumbCandidates = linkedSetOf<String>()

        val watchUrl = "https://www.youtube.com/watch?v=$videoId"
        val htmlText = httpGetText(watchUrl, browserUa).orEmpty()
        val playerRoot = fetchYoutubePlayerViaInnertube(videoId)
            ?: extractBalancedJsonObject(htmlText, "ytInitialPlayerResponse")?.let {
                runCatching { JSONObject(it) }.getOrNull()
            }

        if (playerRoot != null) {
            runCatching {
                val details = playerRoot.optJSONObject("videoDetails")
                if (details != null) {
                    title = details.optString("title", "").trim()
                    creator = details.optString("author", "").trim()
                    description = details.optString("shortDescription", "").trim()
                    val thumbsArr = details.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                    if (thumbsArr != null) {
                        val urls = mutableListOf<String>()
                        for (i in 0 until thumbsArr.length()) {
                            var u = thumbsArr.optJSONObject(i)?.optString("url", "").orEmpty().trim()
                            if (u.startsWith("//")) u = "https:$u"
                            if (u.startsWith("http")) urls += u
                        }
                        // Prefer higher-resolution thumbnails listed at the end first
                        urls.asReversed().forEach { thumbCandidates += it }
                    }
                }
                transcript = fetchCaptionsFromPlayerJson(playerRoot)
                val shouldDownloadMedia = (isShort || transcript.isBlank())
                if (shouldDownloadMedia) {
                    val streamUrl = pickBestProgressiveMp4Url(playerRoot)
                    if (!streamUrl.isNullOrBlank()) {
                        val dest = File(workDir, "video.mp4")
                        if (downloadBinary(streamUrl, dest, maxBytes = 25L * 1024 * 1024)) {
                            videoFile = dest
                        }
                    }
                    if (videoFile == null && transcript.isBlank()) {
                        val audioUrl = pickBestAudioStreamUrl(playerRoot)
                        if (!audioUrl.isNullOrBlank()) {
                            val dest = File(workDir, "audio.m4a")
                            if (downloadBinary(audioUrl, dest, maxBytes = 18L * 1024 * 1024)) {
                                videoFile = dest
                            }
                        }
                    }
                }
            }
        }

        // oEmbed fallback for title, creator, and thumbnail_url
        if (title.isBlank() || thumbCandidates.isEmpty()) {
            val oembedUrl = "https://www.youtube.com/oembed?url=${Uri.encode(watchUrl)}&format=json"
            httpGetText(oembedUrl, browserUa)?.let { body ->
                runCatching {
                    val obj = JSONObject(body)
                    if (title.isBlank()) title = obj.optString("title", "").trim()
                    creator = creator.ifBlank { obj.optString("author_name", "").trim() }
                    obj.optString("thumbnail_url", "").trim().takeIf { it.startsWith("http") }?.let {
                        thumbCandidates += it
                    }
                }
            }
        }

        if (description.isBlank() && htmlText.isNotBlank()) {
            description = extractMetaTag(htmlText, "og:description").ifBlank { extractMetaTag(htmlText, "description") }
        }
        if (title.isBlank() && htmlText.isNotBlank()) {
            title = extractMetaTag(htmlText, "og:title")
        }
        if (htmlText.isNotBlank()) {
            extractMetaTag(htmlText, "og:image").trim().takeIf { it.startsWith("http") }?.let {
                thumbCandidates += it
            }
        }

        if (isShort) {
            thumbCandidates += "https://i.ytimg.com/vi/$videoId/oar2.jpg"
        }
        thumbCandidates += "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        thumbCandidates += "https://i.ytimg.com/vi/$videoId/sddefault.jpg"
        thumbCandidates += "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

        val thumbDest = File(workDir, "thumb.jpg")
        for (candidate in thumbCandidates) {
            if (downloadBinary(candidate, thumbDest, maxBytes = 5L * 1024 * 1024, requireImage = true)) {
                thumbRel = relPath(thumbDest)
                break
            }
        }
        val remoteThumb = thumbCandidates.firstOrNull().orEmpty()

        if (title.isBlank() && description.isBlank() && transcript.isBlank() && videoFile == null) {
            return ExtractedContent(
                platform = "youtube",
                contentType = cType,
                error = "Could not fetch YouTube video details. Check internet connection or share screenshots instead.",
            )
        }

        val images = if (thumbRel.isNotBlank()) listOf(File(mediaRoot, thumbRel)) else emptyList()
        return ExtractedContent(
            platform = "youtube",
            contentType = cType,
            title = title,
            creator = creator,
            description = description,
            transcript = transcript,
            thumbnailRelPath = thumbRel,
            remoteThumbnailUrl = remoteThumb,
            imageFiles = images,
            videoFile = videoFile,
        )
    }

    private fun fetchYouTubeCommunityPost(url: String, workDir: File): ExtractedContent {
        val resp = httpGetWithCode(url, browserUa)
        if (resp.first == 404 || resp.second.contains("<title>404 Not Found</title>")) {
            return ExtractedContent(
                platform = "youtube",
                contentType = "post",
                error = "YouTube Community Post is unavailable (deleted, private, or members-only). Share screenshots of it instead.",
            )
        }
        val htmlBody = resp.second
        var creator = ""
        var description = ""
        val imageUrls = linkedSetOf<String>()

        val initJsonStr = extractBalancedJsonObject(htmlBody, "ytInitialData")
        if (initJsonStr != null) {
            runCatching {
                val initObj = JSONObject(initJsonStr)
                val postObj = findFirstObjectByKey(initObj, "backstagePostRenderer")
                    ?: findFirstObjectByKey(initObj, "sharedPostRenderer")
                if (postObj != null) {
                    creator = extractRunsText(postObj.optJSONObject("authorText")?.optJSONArray("runs"))
                    description = extractRunsText(postObj.optJSONObject("contentText")?.optJSONArray("runs"))
                    val att = postObj.optJSONObject("backstageAttachment")
                    if (att != null) {
                        val imgs = mutableListOf<JSONObject>()
                        collectObjectsByKey(att, "backstageImageRenderer", imgs)
                        imgs.forEach { im ->
                            val thumbs = im.optJSONObject("image")?.optJSONArray("thumbnails")
                            if (thumbs != null && thumbs.length() > 0) {
                                var u = thumbs.getJSONObject(thumbs.length() - 1).optString("url", "").trim()
                                if (u.startsWith("//")) u = "https:$u"
                                if (u.isNotBlank()) imageUrls += u
                            }
                        }
                        val polls = mutableListOf<JSONObject>()
                        collectObjectsByKey(att, "pollRenderer", polls)
                        polls.firstOrNull()?.optJSONArray("choices")?.let { choicesArr ->
                            val opts = mutableListOf<String>()
                            for (i in 0 until choicesArr.length()) {
                                val text = extractRunsText(choicesArr.getJSONObject(i).optJSONObject("text")?.optJSONArray("runs"))
                                if (text.isNotBlank()) opts += text
                            }
                            if (opts.isNotEmpty()) {
                                description = (description + "\n\nPoll Options:\n- " + opts.joinToString("\n- ")).trim()
                            }
                        }
                    }
                }
            }
        }

        if (description.isBlank()) {
            description = extractMetaTag(htmlBody, "og:description").ifBlank { extractMetaTag(htmlBody, "description") }
        }
        if (imageUrls.isEmpty()) {
            extractMetaTag(htmlBody, "og:image").takeIf { it.isNotBlank() }?.let { imageUrls += it }
        }

        val savedImages = mutableListOf<File>()
        var thumbRel = ""
        imageUrls.take(8).forEachIndexed { idx, imgUrl ->
            val dest = File(workDir, "yt_post_%02d.jpg".format(idx))
            if (downloadBinary(imgUrl, dest, maxBytes = 10L * 1024 * 1024)) {
                savedImages += dest
                if (thumbRel.isBlank()) thumbRel = relPath(dest)
            }
        }

        if (description.isBlank() && savedImages.isEmpty()) {
            return ExtractedContent(
                platform = "youtube",
                contentType = "post",
                error = "Could not extract YouTube Community Post content. Share screenshots instead.",
            )
        }

        val firstLine = description.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(120)
        return ExtractedContent(
            platform = "youtube",
            contentType = "post",
            title = firstLine.ifBlank { if (creator.isNotBlank()) "$creator on YouTube" else "YouTube Community Post" },
            creator = creator,
            description = description,
            thumbnailRelPath = thumbRel,
            imageFiles = savedImages,
        )
    }

    private fun fetchInstagram(url: String, workDir: File, downloadVideo: Boolean = true): ExtractedContent {
        var targetUrl = url
        val shortcodeRegex = Regex(
            """instagram\.com/(?:[^/?#]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)""",
            RegexOption.IGNORE_CASE,
        )
        var shortcode = shortcodeRegex.find(targetUrl)?.groupValues?.getOrNull(1).orEmpty()

        if (shortcode.isBlank() && targetUrl.contains("/share/", ignoreCase = true)) {
            for (ua in listOf(browserUa, embedUa)) {
                runCatching {
                    val req = Request.Builder().url(targetUrl).header("User-Agent", ua).get().build()
                    httpClient.newCall(req).execute().use { resp ->
                        val resolved = resp.request.url.toString()
                        shortcode = shortcodeRegex.find(resolved)?.groupValues?.getOrNull(1).orEmpty()
                        if (shortcode.isNotBlank()) {
                            targetUrl = resolved
                        } else {
                            val body = resp.body?.string().orEmpty()
                            val ogUrl = extractMetaTag(body, "og:url")
                            shortcode = shortcodeRegex.find(ogUrl)?.groupValues?.getOrNull(1).orEmpty()
                            if (shortcode.isNotBlank()) targetUrl = ogUrl
                        }
                    }
                }
                if (shortcode.isNotBlank()) break
            }
        }

        val isReel = targetUrl.contains("/reel/", ignoreCase = true) ||
            targetUrl.contains("/reels/", ignoreCase = true) ||
            targetUrl.contains("/share/reel", ignoreCase = true)
        var cType = if (isReel) "reel" else "post"

        var creator = ""
        var caption = ""
        var title = ""
        val imageUrls = linkedSetOf<String>()
        val videoUrls = linkedSetOf<String>()

        if (shortcode.isNotBlank()) {
            val embedCandidates = buildList {
                if (isReel) {
                    add("https://www.instagram.com/reel/$shortcode/embed/captioned/")
                    add("https://www.instagram.com/reel/$shortcode/embed/")
                }
                add("https://www.instagram.com/p/$shortcode/embed/captioned/")
                add("https://www.instagram.com/p/$shortcode/embed/")
            }
            var embedHtml = ""
            for (u in embedCandidates) {
                val text = httpGetText(u, embedUa).orEmpty()
                if (
                    text.contains("class=\"Caption\"") ||
                    text.contains("EmbeddedMediaImage") ||
                    text.contains("display_url") ||
                    text.contains("video_url") ||
                    text.contains("thumbnail_src") ||
                    text.contains("thumbnail_url") ||
                    text.contains("poster=") ||
                    text.contains("cdninstagram") ||
                    text.contains("fbcdn.net")
                ) {
                    embedHtml = text
                    break
                }
            }

            if (embedHtml.isNotBlank()) {
                Regex("""class=["'][^"']*UsernameText[^"']*["'][^>]*>([^<]+)<""").find(embedHtml)?.let {
                    creator = decodeHtml(it.groupValues[1]).trim().trimStart('@')
                }
                Regex("""<div[^>]+class=["'][^"']*Caption["'][^>]*>(.*?)</div>""", setOf(RegexOption.DOT_MATCHES_ALL))
                    .find(embedHtml)?.let { m ->
                        var capHtml = m.groupValues[1].replace(
                            Regex("""<a[^>]+class=["'][^"']*CaptionUsername[^"']*["'][^>]*>.*?</a>""", setOf(RegexOption.DOT_MATCHES_ALL)),
                            "",
                        )
                        capHtml = capHtml.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
                        val stripped = decodeHtml(capHtml.replace(Regex("""<[^>]+>"""), " "))
                        caption = stripped.lines()
                            .map { it.replace(Regex("""[ \t]+"""), " ").trim() }
                            .filter { it.isNotBlank() }
                            .joinToString("\n")
                    }

                val norm = embedHtml
                    .replace("\\\\/", "/")
                    .replace("\\/", "/")
                    .replace("\\\\u002F", "/", ignoreCase = true)
                    .replace("\\u002F", "/", ignoreCase = true)
                    .replace("\\\\u0026", "&", ignoreCase = true)
                    .replace("\\u0026", "&", ignoreCase = true)
                    .replace("\\\"", "\"")
                    .replace("&amp;", "&")

                Regex(""""video_url"\s*:\s*"(https?://[^"]+)"""").findAll(norm).forEach {
                    videoUrls += decodeHtml(it.groupValues[1])
                }
                Regex(""""(?:display_url|thumbnail_src|thumbnail_url)"\s*:\s*"(https?://[^"]+)"""").findAll(norm).forEach {
                    imageUrls += decodeHtml(it.groupValues[1])
                }
                Regex("""<video[^>]+poster=["']([^"']+)["']""", RegexOption.IGNORE_CASE).findAll(embedHtml).forEach {
                    decodeHtml(it.groupValues[1]).takeIf { u -> u.startsWith("http") }?.let { u -> imageUrls += u }
                }
                if (imageUrls.isEmpty()) {
                    Regex("""<img[^>]+class=["'][^"']*EmbeddedMediaImage[^"']*["'][^>]+src=["']([^"']+)["']""")
                        .findAll(embedHtml)
                        .forEach { imageUrls += decodeHtml(it.groupValues[1]) }
                }
                if (imageUrls.isEmpty()) {
                    Regex("""<img[^>]+src=["'](https?://[^"']*(?:cdninstagram|fbcdn)[^"']+)["']""", RegexOption.IGNORE_CASE)
                        .findAll(embedHtml)
                        .map { decodeHtml(it.groupValues[1]) }
                        .filterNot { it.contains("s150x150") || it.contains("profile_pic") }
                        .forEach { imageUrls += it }
                }
            }
        }

        // OpenGraph fallback (try both preview crawler UA and Chrome UA across /reel/ and /p/)
        if (caption.isBlank() || imageUrls.isEmpty()) {
            val ogUrls = buildList {
                if (shortcode.isNotBlank()) {
                    if (isReel) add("https://www.instagram.com/reel/$shortcode/")
                    add("https://www.instagram.com/p/$shortcode/")
                } else {
                    add(targetUrl)
                }
            }
            for (ogTarget in ogUrls) {
                if (caption.isNotBlank() && imageUrls.isNotEmpty()) break
                for (ua in listOf(previewUa, browserUa)) {
                    val ogHtml = httpGetText(ogTarget, ua).orEmpty()
                    if (ogHtml.isBlank()) continue
                    if (title.isBlank()) title = extractMetaTag(ogHtml, "og:title")
                    if (caption.isBlank()) {
                        var ogDesc = extractMetaTag(ogHtml, "og:description")
                        val mCreator = Regex(
                            """^[\d,.KMB]+\s+likes?,\s+[\d,.KMB]+\s+comments?\s+-\s+([^\s]+)\s+on\s+[^:]+:\s*"?(.*?)"?$""",
                            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
                        ).find(ogDesc)
                        if (mCreator != null) {
                            if (creator.isBlank()) creator = mCreator.groupValues[1].trim().trimStart('@')
                            ogDesc = mCreator.groupValues[2].trim()
                        }
                        caption = ogDesc
                    }
                    if (imageUrls.isEmpty()) {
                        val imgCandidate = extractMetaTag(ogHtml, "og:image:secure_url")
                            .ifBlank { extractMetaTag(ogHtml, "og:image") }
                            .ifBlank { extractMetaTag(ogHtml, "twitter:image") }
                        if (imgCandidate.startsWith("http")) imageUrls += imgCandidate
                    }
                    if (caption.isNotBlank() && imageUrls.isNotEmpty()) break
                }
            }
        }

        if (imageUrls.size > 1 || videoUrls.size > 1) cType = "carousel"

        val savedImages = mutableListOf<File>()
        var thumbRel = ""
        imageUrls.take(8).forEachIndexed { idx, imgUrl ->
            val dest = File(workDir, "ig_%02d.jpg".format(idx))
            val downloaded = downloadBinary(
                imgUrl,
                dest,
                maxBytes = 12L * 1024 * 1024,
                referer = "https://www.instagram.com/",
                requireImage = true,
            ) || downloadBinary(
                imgUrl,
                dest,
                maxBytes = 12L * 1024 * 1024,
                referer = null,
                requireImage = true,
            )
            if (downloaded) {
                savedImages += dest
                if (thumbRel.isBlank()) thumbRel = relPath(dest)
            }
        }

        var videoFile: File? = null
        if (downloadVideo && videoUrls.isNotEmpty() && (savedImages.size <= 1 || videoUrls.size == 1)) {
            val vidDest = File(workDir, "ig_video.mp4")
            val downloaded = downloadBinary(
                videoUrls.first(),
                vidDest,
                maxBytes = 25L * 1024 * 1024,
                referer = "https://www.instagram.com/",
            ) || downloadBinary(
                videoUrls.first(),
                vidDest,
                maxBytes = 25L * 1024 * 1024,
                referer = null,
            )
            if (downloaded) {
                videoFile = vidDest
            }
        }

        if (caption.isBlank() && title.isBlank() && savedImages.isEmpty() && videoFile == null && imageUrls.isEmpty()) {
            return ExtractedContent(
                platform = "instagram",
                contentType = cType,
                error = "Instagram could not be loaded (private post, login required, or rate limit). Tip: Share screenshots of the post/carousel into ClipList instead.",
            )
        }

        return ExtractedContent(
            platform = "instagram",
            contentType = cType,
            title = title.ifBlank { if (creator.isNotBlank()) "$creator on Instagram" else "" },
            creator = creator,
            description = caption,
            thumbnailRelPath = thumbRel,
            remoteThumbnailUrl = imageUrls.firstOrNull().orEmpty(),
            imageFiles = savedImages,
            videoFile = videoFile,
        )
    }

    private fun fetchGenericWeb(url: String, workDir: File, userNotes: String): ExtractedContent {
        val htmlBody = httpGetText(url, browserUa).orEmpty()
        if (htmlBody.isBlank()) {
            return ExtractedContent(
                platform = "manual",
                contentType = "link",
                title = url,
                description = userNotes,
            )
        }
        val title = extractMetaTag(htmlBody, "og:title")
            .ifBlank {
                Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .find(htmlBody)?.groupValues?.getOrNull(1)?.let { decodeHtml(it).trim() }.orEmpty()
            }
            .ifBlank { url }
        val desc = extractMetaTag(htmlBody, "og:description")
            .ifBlank { extractMetaTag(htmlBody, "description") }
        val ogImg = extractMetaTag(htmlBody, "og:image")
        var thumbRel = ""
        val images = mutableListOf<File>()
        if (ogImg.isNotBlank()) {
            val dest = File(workDir, "thumb.jpg")
            if (downloadBinary(ogImg, dest, maxBytes = 8L * 1024 * 1024, requireImage = true)) {
                thumbRel = relPath(dest)
                images += dest
            }
        }
        val combinedDesc = listOf(desc, userNotes).filter { it.isNotBlank() }.joinToString("\n\n")
        return ExtractedContent(
            platform = "manual",
            contentType = "link",
            title = title,
            description = combinedDesc,
            thumbnailRelPath = thumbRel,
            remoteThumbnailUrl = ogImg,
            imageFiles = images,
        )
    }

    private fun extractYoutubeVideoId(url: String): String {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return ""
        val host = uri.host.orEmpty().lowercase()
        if (host.contains("youtu.be")) {
            return uri.path.orEmpty().trimStart('/').split("/").firstOrNull().orEmpty()
        }
        val parts = uri.path.orEmpty().split("/").filter { it.isNotBlank() }
        val shortsIdx = parts.indexOfFirst { it.equals("shorts", ignoreCase = true) || it.equals("live", ignoreCase = true) }
        if (shortsIdx >= 0 && shortsIdx + 1 < parts.size) {
            return parts[shortsIdx + 1]
        }
        return uri.getQueryParameter("v").orEmpty()
    }

    private fun fetchCaptionsFromPlayerJson(playerRoot: JSONObject): String {
        val tracks = playerRoot.optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks") ?: return ""
        if (tracks.length() == 0) return ""

        var chosenUrl = ""
        for (i in 0 until tracks.length()) {
            val tr = tracks.getJSONObject(i)
            val lang = tr.optString("languageCode", "").lowercase()
            if (lang == "en" || lang.startsWith("en-")) {
                chosenUrl = tr.optString("baseUrl", "")
                break
            }
        }
        if (chosenUrl.isBlank()) {
            chosenUrl = tracks.getJSONObject(0).optString("baseUrl", "")
        }
        if (chosenUrl.isBlank()) return ""

        val xmlText = httpGetText(chosenUrl, browserUa).orEmpty()
        if (xmlText.isBlank()) return ""
        val lines = Regex("""<(?:p|text)\b[^>]*>(.*?)</(?:p|text)>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xmlText)
            .map { m ->
                val raw = m.groupValues[1].replace(Regex("""<[^>]+>"""), " ")
                decodeHtml(raw).replace('\n', ' ').replace(Regex("""\s+"""), " ").trim()
            }
            .filter { it.isNotBlank() }
            .toList()
        return lines.joinToString(" ")
    }

    private fun fetchYoutubePlayerViaInnertube(videoId: String): JSONObject? {
        val clients = listOf(
            Triple("ANDROID_VR", "1.60.19", "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 14)"),
            Triple("ANDROID", "20.10.38", "com.google.android.youtube/20.10.38 (Linux; U; Android 14)"),
        )
        for ((name, ver, ua) in clients) {
            val payload = JSONObject().apply {
                put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject()
                            .put("clientName", name)
                            .put("clientVersion", ver)
                            .put("hl", "en")
                            .put("gl", "US"),
                    ),
                )
                put("videoId", videoId)
            }.toString()
            val obj = runCatching {
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                    .header("User-Agent", ua)
                    .header("Content-Type", "application/json")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@use null
                    JSONObject(body)
                }
            }.getOrNull()
            if (obj != null && obj.optJSONObject("videoDetails") != null) {
                return obj
            }
        }
        return null
    }

    private fun pickBestAudioStreamUrl(playerRoot: JSONObject): String? {
        val adaptive = playerRoot.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: return null
        var bestUrl: String? = null
        var smallestSize = Long.MAX_VALUE
        for (i in 0 until adaptive.length()) {
            val f = adaptive.getJSONObject(i)
            val mime = f.optString("mimeType", "").lowercase()
            val directUrl = f.optString("url", "")
            if (mime.contains("audio/mp4") && directUrl.isNotBlank()) {
                val size = f.optString("contentLength", "0").toLongOrNull() ?: 3_000_000L
                if (size < smallestSize) {
                    smallestSize = size
                    bestUrl = directUrl
                }
            }
        }
        return bestUrl
    }

    private fun pickBestProgressiveMp4Url(playerRoot: JSONObject): String? {
        val formats = playerRoot.optJSONObject("streamingData")?.optJSONArray("formats") ?: return null
        var bestUrl: String? = null
        var smallestSize = Long.MAX_VALUE
        for (i in 0 until formats.length()) {
            val f = formats.getJSONObject(i)
            val mime = f.optString("mimeType", "").lowercase()
            val directUrl = f.optString("url", "")
            if (mime.contains("video/mp4") && directUrl.isNotBlank()) {
                val size = f.optString("contentLength", "0").toLongOrNull() ?: 5_000_000L
                if (size < smallestSize) {
                    smallestSize = size
                    bestUrl = directUrl
                }
            }
        }
        return bestUrl
    }

    private fun extractBalancedJsonObject(htmlText: String, marker: String): String? {
        val idx = htmlText.indexOf(marker)
        if (idx < 0) return null
        val start = htmlText.indexOf('{', idx)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until htmlText.length) {
            val ch = htmlText[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return htmlText.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun findFirstObjectByKey(node: Any?, key: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                if (node.has(key)) return node.optJSONObject(key)
                val it = node.keys()
                while (it.hasNext()) {
                    val found = findFirstObjectByKey(node.opt(it.next()), key)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findFirstObjectByKey(node.opt(i), key)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun collectObjectsByKey(node: Any?, key: String, out: MutableList<JSONObject>) {
        when (node) {
            is JSONObject -> {
                if (node.has(key)) node.optJSONObject(key)?.let { out += it }
                val it = node.keys()
                while (it.hasNext()) {
                    collectObjectsByKey(node.opt(it.next()), key, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectObjectsByKey(node.opt(i), key, out)
                }
            }
        }
    }

    private fun extractRunsText(runs: JSONArray?): String {
        if (runs == null) return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            val r = runs.optJSONObject(i) ?: continue
            val txt = r.optString("text", "")
            val redirectUrl = r.optJSONObject("navigationEndpoint")
                ?.optJSONObject("urlEndpoint")
                ?.optString("url", "")
                .orEmpty()
            var resolved = ""
            if (redirectUrl.isNotBlank()) {
                val m = Regex("""[?&]q=([^&]+)""").find(redirectUrl)
                if (m != null) {
                    resolved = runCatching { URLDecoder.decode(m.groupValues[1], "UTF-8") }.getOrDefault("")
                }
            }
            if (resolved.isNotBlank() && (txt.contains("...") || txt.contains("…") || txt.startsWith("http"))) {
                sb.append(resolved)
            } else {
                sb.append(txt)
            }
        }
        return sb.toString().trim()
    }

    private fun extractMetaTag(htmlText: String, prop: String): String {
        val esc = Regex.escape(prop)
        val patterns = listOf(
            Regex("""<meta\b[^>]*\b(?:property|name)=["']$esc["'][^>]*\bcontent="([^"]*)"""", RegexOption.IGNORE_CASE),
            Regex("""<meta\b[^>]*\bcontent="([^"]*)"[^>]*\b(?:property|name)=["']$esc["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta\b[^>]*\b(?:property|name)=["']$esc["'][^>]*\bcontent='([^']*)'""", RegexOption.IGNORE_CASE),
        )
        for (pat in patterns) {
            val m = pat.find(htmlText)
            val valStr = m?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (valStr.isNotBlank()) return decodeHtml(valStr)
        }
        return ""
    }

    private fun httpGetText(url: String, ua: String): String? = httpGetWithCode(url, ua).takeIf { it.first == 200 }?.second

    private fun httpGetWithCode(url: String, ua: String): Pair<Int, String> {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", ua)
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        }.getOrDefault(0 to "")
    }

    private fun downloadBinary(
        url: String,
        dest: File,
        maxBytes: Long,
        referer: String? = null,
        requireImage: Boolean = false,
    ): Boolean {
        return runCatching {
            dest.parentFile?.mkdirs()
            val reqBuilder = Request.Builder().url(url).header("User-Agent", browserUa).get()
            if (!referer.isNullOrBlank()) reqBuilder.header("Referer", referer)
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val cType = resp.header("Content-Type").orEmpty().lowercase()
                if (requireImage && cType.startsWith("text/")) return false
                val len = resp.body?.contentLength() ?: -1L
                if (len > maxBytes) return false
                val stream = resp.body?.byteStream() ?: return false
                var total = 0L
                dest.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) {
                            dest.delete()
                            return false
                        }
                        out.write(buf, 0, read)
                    }
                }
                if (requireImage && total < 256L) {
                    dest.delete()
                    return false
                }
                total > 0L
            }
        }.getOrDefault(false)
    }

    private fun decodeHtml(input: String): String =
        Html.fromHtml(input, Html.FROM_HTML_MODE_LEGACY).toString()

    private fun relPath(file: File): String =
        file.relativeTo(mediaRoot).path.replace("\\", "/")
}
