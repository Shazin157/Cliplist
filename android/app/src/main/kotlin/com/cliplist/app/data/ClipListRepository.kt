package com.cliplist.app.data

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.cliplist.app.data.local.LocalScanWorker
import com.cliplist.app.data.local.ModelDownloadManager
import com.cliplist.app.data.local.UrlNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

sealed interface ShareSubmitOutcome {
    data class Sent(val response: ShareResponse, val routeLabel: String) : ShareSubmitOutcome
}

private data class ResolvedBackend(
    val baseUrl: String,
    val apiKey: String,
    val label: String,
)

class ClipListRepository private constructor(context: Context) {
    private val appContext = context.applicationContext
    val settingsStore = SettingsStore(appContext)
    val modelManager = ModelDownloadManager(appContext)
    val cacheDb = LocalCacheDb(appContext)
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
    val api = ClipListApi(httpClient)
    val imageLoader = CoilHelper.getImageLoader(appContext, httpClient, settingsStore)
    val dbRevision: StateFlow<Long> = cacheDb.revision
    private val detailMemoryCache = ConcurrentHashMap<Long, SourceDetail>()
    private val mediaRoot = File(appContext.filesDir, "media").apply { mkdirs() }

    fun peekCachedDetail(localId: Long): SourceDetail? = detailMemoryCache[localId]

    fun evictCachedDetail(localId: Long) {
        detailMemoryCache.remove(localId)
    }

    fun getDeviceRamGb(): Int {
        return runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            ((info.totalMem / (1024.0 * 1024.0 * 1024.0)) + 0.4).toInt().coerceAtLeast(2)
        }.getOrDefault(4)
    }

    fun resolveThumbnailUrl(source: SourceSummary): String =
        resolveLocalOrRemoteThumb(
            raw = source.thumbnailUrl,
            origin = source.backendOrigin,
            sourceUrl = source.url.ifBlank { source.normalizedUrl },
            platform = source.platform,
        )

    fun resolveThumbnailUrl(detail: SourceDetail): String =
        resolveLocalOrRemoteThumb(
            raw = detail.thumbnailUrl,
            origin = detail.backendOrigin,
            sourceUrl = detail.url.ifBlank { detail.normalizedUrl },
            platform = detail.platform,
        )

    private fun resolveLocalOrRemoteThumb(
        raw: String,
        origin: String,
        sourceUrl: String = "",
        platform: String = "",
    ): String {
        if (raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("file://")) {
            return raw
        }
        if (raw.isNotBlank()) {
            if (origin.startsWith("http://", ignoreCase = true) || origin.startsWith("https://", ignoreCase = true)) {
                val cleanRaw = raw.trimStart('/').removePrefix("media/")
                return "${origin.trimEnd('/')}/media/$cleanRaw"
            }
            val f = File(mediaRoot, raw)
            if (f.isFile) return Uri.fromFile(f).toString()
        }
        return youtubeThumbFallback(sourceUrl, platform)
    }

    private fun youtubeThumbFallback(url: String, platform: String): String {
        if (!platform.equals("youtube", ignoreCase = true) &&
            !url.contains("youtube.com", ignoreCase = true) &&
            !url.contains("youtu.be", ignoreCase = true)
        ) {
            return ""
        }
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return ""
        val path = uri.path.orEmpty()
        if (path.contains("/post/", ignoreCase = true)) return ""
        val host = uri.host.orEmpty().lowercase()
        val videoId = when {
            host.contains("youtu.be") -> path.trimStart('/').split("/").firstOrNull().orEmpty()
            else -> {
                val parts = path.split("/").filter { it.isNotBlank() }
                val idx = parts.indexOfFirst { it.equals("shorts", true) || it.equals("live", true) }
                if (idx >= 0 && idx + 1 < parts.size) parts[idx + 1] else uri.getQueryParameter("v").orEmpty()
            }
        }
        return if (videoId.isNotBlank()) "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" else ""
    }

    private fun resolveBackendForWrite(): ResolvedBackend? {
        val mode = settingsStore.getProcessingMode()
        val laptopUrl = settingsStore.getLaptopUrl()
        val laptopKey = settingsStore.getLaptopApiKey()
        val cloudUrl = settingsStore.getCloudUrl()
        val cloudKey = settingsStore.getCloudApiKey()

        return when (mode) {
            ProcessingMode.PHONE_ONLY -> null
            ProcessingMode.LAPTOP -> {
                if (laptopUrl.isBlank()) throw IOException("Enter your Laptop Server URL in Settings first.")
                ResolvedBackend(laptopUrl, laptopKey, "Laptop Server")
            }
            ProcessingMode.CLOUD -> {
                if (cloudUrl.isBlank()) throw IOException("Enter your Cloud Server URL in Settings first.")
                ResolvedBackend(cloudUrl, cloudKey, "Cloud Server")
            }
            ProcessingMode.AUTO_HYBRID -> {
                if (laptopUrl.isNotBlank()) {
                    val ok = runCatching { api.health(laptopUrl, laptopKey, fastProbe = true) }
                        .getOrNull()?.let { it.authenticated || !it.authRequired } == true
                    if (ok) return ResolvedBackend(laptopUrl, laptopKey, "Laptop Server")
                }
                if (cloudUrl.isNotBlank()) {
                    val ok = runCatching { api.health(cloudUrl, cloudKey, fastProbe = true) }
                        .getOrNull()?.let { it.authenticated || !it.authRequired } == true
                    if (ok) return ResolvedBackend(cloudUrl, cloudKey, "Cloud Server")
                }
                null
            }
        }
    }

    private fun apiKeyForOrigin(origin: String): String {
        val clean = origin.trim().trimEnd('/')
        if (clean.isBlank() || clean == "phone") return ""
        val laptopUrl = settingsStore.getLaptopUrl()
        val cloudUrl = settingsStore.getCloudUrl()
        return when {
            laptopUrl.isNotBlank() && clean.equals(laptopUrl, ignoreCase = true) -> settingsStore.getLaptopApiKey()
            cloudUrl.isNotBlank() && clean.equals(cloudUrl, ignoreCase = true) -> settingsStore.getCloudApiKey()
            else -> settingsStore.getCloudApiKey().ifBlank { settingsStore.getLaptopApiKey() }
        }
    }

    suspend fun testConnection(url: String, apiKey: String): HealthResponse = withContext(Dispatchers.IO) {
        val normalized = SettingsStore.normalizeBaseUrl(url)
        if (normalized.isBlank()) throw IOException("Enter a server URL first.")
        val res = api.health(normalized, apiKey.trim(), fastProbe = false)
        if (res.authRequired && !res.authenticated) {
            throw IOException("Invalid or missing API token.")
        }
        res
    }

    suspend fun syncWithBackend(): Pair<Int, String> = withContext(Dispatchers.IO) {
        val backend = resolveBackendForWrite()
            ?: return@withContext 0 to "Phone-only mode (no remote server active)"
        val syncOut = api.sync(backend.baseUrl, backend.apiKey)
        val count = cacheDb.syncRemoteDetails(syncOut.sources, backend.baseUrl)
        detailMemoryCache.clear()
        count to backend.label
    }

    fun getOfflineSources(q: String = "", category: String = "", platform: String = ""): List<SourceSummary> {
        val list = cacheDb.querySources(q = q, category = category, platform = platform)
        list.take(12).forEach { s ->
            if (!detailMemoryCache.containsKey(s.localId)) {
                cacheDb.getSourceDetail(s.localId)?.let { detailMemoryCache[s.localId] = it }
            }
        }
        return list
    }

    fun getOfflineSourceDetail(localId: Long): SourceDetail? {
        val d = cacheDb.getSourceDetail(localId)
        if (d != null) detailMemoryCache[localId] = d
        return d
    }

    suspend fun refreshRemoteSourceDetail(localId: Long): SourceDetail? = withContext(Dispatchers.IO) {
        val local = cacheDb.getSourceDetail(localId) ?: return@withContext null
        val origin = local.backendOrigin
        if (!origin.startsWith("http", ignoreCase = true) || local.id <= 0L) return@withContext local
        val remote = runCatching { api.getSource(origin, apiKeyForOrigin(origin), local.id) }.getOrNull()
            ?: return@withContext local
        val saved = cacheDb.upsertRemoteDetail(remote, origin)
        detailMemoryCache[localId] = saved
        saved
    }

    suspend fun submitUrlOrQueueOffline(url: String, notes: String = ""): ShareSubmitOutcome = withContext(Dispatchers.IO) {
        val extracted = UrlNormalizer.extractFirstUrl(url)
        if (!extracted.startsWith("http://", ignoreCase = true) && !extracted.startsWith("https://", ignoreCase = true)) {
            throw IOException("Please share a valid http/https link.")
        }

        val remote = resolveBackendForWrite()
        if (remote != null) {
            val resp = api.shareUrl(remote.baseUrl, remote.apiKey, extracted, notes.trim())
            val fullDetail = runCatching { api.getSource(remote.baseUrl, remote.apiKey, resp.source.id) }
                .getOrDefault(resp.source.toEmptyDetail(notes.trim()))
            val saved = cacheDb.upsertRemoteDetail(fullDetail, remote.baseUrl)
            detailMemoryCache[saved.localId] = saved
            return@withContext ShareSubmitOutcome.Sent(
                response = resp.copy(source = saved.toSummary()),
                routeLabel = remote.label,
            )
        }

        val (normalized, platform) = UrlNormalizer.normalizeUrl(extracted)
        val (summary, deduplicated) = cacheDb.createOrRequeueLocalSource(
            url = extracted,
            normalizedUrl = normalized,
            platform = platform,
            userNotes = notes.trim(),
        )
        detailMemoryCache.remove(summary.localId)
        if (!deduplicated) {
            LocalScanWorker.enqueue(appContext, summary.localId)
        }
        val msg = if (deduplicated) "Already saved in your library" else "Scanning on your phone..."
        ShareSubmitOutcome.Sent(
            response = ShareResponse(source = summary, deduplicated = deduplicated, message = msg),
            routeLabel = "On-Device AI",
        )
    }

    suspend fun uploadScreenshots(
        context: Context,
        uris: List<Uri>,
        url: String = "",
        notes: String = "",
    ): ShareResponse = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) throw IOException("Please select at least one screenshot.")
        val cleanedUrl = UrlNormalizer.extractFirstUrl(url)

        val remote = resolveBackendForWrite()
        if (remote != null) {
            val resp = api.uploadScreenshots(context, remote.baseUrl, remote.apiKey, uris, cleanedUrl, notes.trim())
            val fullDetail = runCatching { api.getSource(remote.baseUrl, remote.apiKey, resp.source.id) }
                .getOrDefault(resp.source.toEmptyDetail(notes.trim()))
            val saved = cacheDb.upsertRemoteDetail(fullDetail, remote.baseUrl)
            detailMemoryCache[saved.localId] = saved
            return@withContext resp.copy(source = saved.toSummary())
        }

        val hasHttp = cleanedUrl.startsWith("http://", ignoreCase = true) || cleanedUrl.startsWith("https://", ignoreCase = true)
        val (baseNorm, platform) = if (hasHttp) {
            UrlNormalizer.normalizeUrl(cleanedUrl)
        } else {
            "manual://screenshot/${UUID.randomUUID()}" to "manual"
        }
        val uniqueNorm = if (hasHttp) "$baseNorm#shot-${UUID.randomUUID().toString().take(8)}" else baseNorm
        val finalUrl = if (hasHttp) cleanedUrl else uniqueNorm

        val (created, _) = cacheDb.createOrRequeueLocalSource(
            url = finalUrl,
            normalizedUrl = uniqueNorm,
            platform = platform,
            contentType = "screenshot",
            userNotes = notes.trim(),
            title = "Shared Screenshots",
        )

        val sourceDir = File(mediaRoot, "source_${created.localId}").apply { mkdirs() }
        val savedRel = mutableListOf<String>()
        uris.take(10).forEachIndexed { idx, uri ->
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@forEachIndexed
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return@forEachIndexed
            val dest = File(sourceDir, "shot_%02d.jpg".format(idx))
            FileOutputStream(dest).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            }
            bmp.recycle()
            savedRel += dest.relativeTo(mediaRoot).path.replace("\\", "/")
        }

        if (savedRel.isEmpty()) {
            cacheDb.deleteLocalSource(created.localId)
            throw IOException("Selected images could not be decoded.")
        }

        val (updated, _) = cacheDb.createOrRequeueLocalSource(
            url = finalUrl,
            normalizedUrl = uniqueNorm,
            platform = platform,
            contentType = "screenshot",
            userNotes = notes.trim(),
            mediaFiles = savedRel,
            thumbnailPath = savedRel.first(),
            title = "Shared Screenshots",
        )
        detailMemoryCache.remove(updated.localId)
        LocalScanWorker.enqueue(appContext, updated.localId)
        ShareResponse(source = updated, deduplicated = false, message = "Scanning screenshots on phone...")
    }

    suspend fun rescanSource(detail: SourceDetail, forcePhone: Boolean = false) = withContext(Dispatchers.IO) {
        if (!forcePhone) {
            val remote = resolveBackendForWrite()
            val origin = detail.backendOrigin
            if (remote != null && origin.startsWith("http", ignoreCase = true) && detail.id > 0L) {
                api.rescanSource(origin, apiKeyForOrigin(origin), detail.id)
                cacheDb.setSourceStatus(detail.localId, "queued", "")
                detailMemoryCache.remove(detail.localId)
                return@withContext
            }
        }
        cacheDb.markQueuedForRescan(detail.localId)
        detailMemoryCache.remove(detail.localId)
        LocalScanWorker.enqueue(appContext, detail.localId)
    }

    suspend fun rescanAllSources(): Int = withContext(Dispatchers.IO) {
        val all = cacheDb.querySources()
        all.forEach { s ->
            cacheDb.markQueuedForRescan(s.localId)
            detailMemoryCache.remove(s.localId)
            LocalScanWorker.enqueue(appContext, s.localId)
        }
        all.size
    }

    suspend fun addItem(sourceId: Long, title: String, details: String, url: String) = withContext(Dispatchers.IO) {
        val detail = cacheDb.getSourceDetail(sourceId)
        if (detail != null && detail.backendOrigin.startsWith("http", ignoreCase = true) && detail.id > 0L) {
            runCatching {
                api.addItem(detail.backendOrigin, apiKeyForOrigin(detail.backendOrigin), detail.id, title, details, url)
            }
        }
        cacheDb.addLocalItem(sourceId, title = title, details = details, url = url)
        detailMemoryCache.remove(sourceId)
    }

    suspend fun patchItem(
        sourceId: Long,
        itemId: Long,
        title: String?,
        details: String?,
        userNotes: String?,
        isChecked: Boolean? = null,
    ) = withContext(Dispatchers.IO) {
        val detail = cacheDb.getSourceDetail(sourceId)
        val remoteItemId = cacheDb.getRemoteItemId(itemId)
        if (detail != null && detail.backendOrigin.startsWith("http", ignoreCase = true) && remoteItemId > 0L) {
            runCatching {
                api.patchItem(
                    detail.backendOrigin,
                    apiKeyForOrigin(detail.backendOrigin),
                    remoteItemId,
                    title,
                    details,
                    userNotes,
                    isChecked,
                )
            }
        }
        cacheDb.patchLocalItem(itemId, title = title, details = details, userNotes = userNotes, isChecked = isChecked)
        detailMemoryCache.remove(sourceId)
    }

    suspend fun deleteItem(sourceId: Long, itemId: Long) = withContext(Dispatchers.IO) {
        val detail = cacheDb.getSourceDetail(sourceId)
        val remoteItemId = cacheDb.getRemoteItemId(itemId)
        if (detail != null && detail.backendOrigin.startsWith("http", ignoreCase = true) && remoteItemId > 0L) {
            runCatching {
                api.deleteItem(detail.backendOrigin, apiKeyForOrigin(detail.backendOrigin), remoteItemId)
            }
        }
        cacheDb.deleteLocalItem(itemId)
        detailMemoryCache.remove(sourceId)
    }

    suspend fun deleteSource(sourceId: Long) = withContext(Dispatchers.IO) {
        val detail = cacheDb.getSourceDetail(sourceId)
        if (detail != null && detail.backendOrigin.startsWith("http", ignoreCase = true) && detail.id > 0L) {
            runCatching {
                api.deleteSource(detail.backendOrigin, apiKeyForOrigin(detail.backendOrigin), detail.id)
            }
        }
        cacheDb.deleteLocalSource(sourceId)
        detailMemoryCache.remove(sourceId)
    }

    private val backfilledThumbIds = java.util.Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())

    fun getAllDetailsForChat(limit: Int = 80): List<SourceDetail> =
        cacheDb.getAllDetailsForChat(limit)

    suspend fun backfillMissingThumbnails(sources: List<SourceSummary>) = withContext(Dispatchers.IO) {
        val candidates = sources.filter { s ->
            s.status == "completed" &&
                s.thumbnailUrl.isBlank() &&
                !s.backendOrigin.startsWith("http", ignoreCase = true) &&
                s.url.startsWith("http", ignoreCase = true) &&
                backfilledThumbIds.add(s.localId)
        }
        if (candidates.isEmpty()) return@withContext
        val fetcher = com.cliplist.app.data.local.OnDeviceContentFetcher(appContext)
        for (src in candidates.take(4)) {
            val thumb = runCatching {
                fetcher.fetchThumbnailOnly(src.localId, src.url, src.platform)
            }.getOrDefault("")
            if (thumb.isNotBlank()) {
                cacheDb.updateSourceThumbnail(src.localId, thumb)
                detailMemoryCache.remove(src.localId)
            }
        }
    }

    fun getMediaStorageMb(): Float {
        val total = mediaRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return total / (1024f * 1024f)
    }

    companion object {
        @Volatile
        private var instance: ClipListRepository? = null

        fun get(context: Context): ClipListRepository {
            return instance ?: synchronized(this) {
                instance ?: ClipListRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}

private fun SourceSummary.toEmptyDetail(notes: String): SourceDetail = SourceDetail(
    id = id,
    localId = localId,
    backendOrigin = backendOrigin,
    url = url,
    normalizedUrl = normalizedUrl,
    platform = platform,
    contentType = contentType,
    title = title,
    creator = creator,
    thumbnailUrl = thumbnailUrl,
    summary = summary,
    category = category,
    isList = isList,
    status = status,
    errorMessage = errorMessage,
    aiProvider = aiProvider,
    itemCount = itemCount,
    checkedCount = checkedCount,
    tags = tags,
    createdAt = createdAt,
    updatedAt = updatedAt,
    userNotes = notes,
)
