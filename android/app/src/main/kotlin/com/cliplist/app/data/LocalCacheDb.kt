package com.cliplist.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant

class LocalCacheDb(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "cliplist_offline.db", null, 2) {

    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true }

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private fun notifyChanged() {
        _revision.value = _revision.value + 1L
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE cached_sources (
                local_id INTEGER PRIMARY KEY AUTOINCREMENT,
                remote_id INTEGER NOT NULL DEFAULT 0,
                backend_origin TEXT NOT NULL DEFAULT 'phone',
                url TEXT NOT NULL,
                normalized_url TEXT NOT NULL UNIQUE,
                platform TEXT NOT NULL,
                content_type TEXT NOT NULL DEFAULT 'unknown',
                title TEXT NOT NULL DEFAULT '',
                creator TEXT NOT NULL DEFAULT '',
                thumbnail_url TEXT NOT NULL DEFAULT '',
                summary TEXT NOT NULL DEFAULT '',
                category TEXT NOT NULL DEFAULT 'Other',
                is_list INTEGER NOT NULL DEFAULT 1,
                status TEXT NOT NULL DEFAULT 'queued',
                error_message TEXT NOT NULL DEFAULT '',
                ai_provider TEXT NOT NULL DEFAULT '',
                raw_caption TEXT NOT NULL DEFAULT '',
                raw_transcript TEXT NOT NULL DEFAULT '',
                user_notes TEXT NOT NULL DEFAULT '',
                tags_json TEXT NOT NULL DEFAULT '[]',
                links_json TEXT NOT NULL DEFAULT '[]',
                media_files_json TEXT NOT NULL DEFAULT '[]',
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE cached_items (
                local_item_id INTEGER PRIMARY KEY AUTOINCREMENT,
                local_source_id INTEGER NOT NULL REFERENCES cached_sources(local_id) ON DELETE CASCADE,
                remote_item_id INTEGER NOT NULL DEFAULT 0,
                title TEXT NOT NULL,
                details TEXT NOT NULL DEFAULT '',
                item_type TEXT NOT NULL DEFAULT 'idea',
                group_name TEXT NOT NULL DEFAULT '',
                url TEXT NOT NULL DEFAULT '',
                position INTEGER NOT NULL DEFAULT 0,
                is_checked INTEGER NOT NULL DEFAULT 0,
                user_notes TEXT NOT NULL DEFAULT '',
                created_at TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_cached_items_source ON cached_items(local_source_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE cached_sources ADD COLUMN media_files_json TEXT NOT NULL DEFAULT '[]'") }
            runCatching { db.execSQL("ALTER TABLE cached_items ADD COLUMN is_checked INTEGER NOT NULL DEFAULT 0") }
        }
    }

    fun createOrRequeueLocalSource(
        url: String,
        normalizedUrl: String,
        platform: String,
        contentType: String = "unknown",
        userNotes: String = "",
        mediaFiles: List<String> = emptyList(),
        thumbnailPath: String = "",
        title: String = "",
    ): Pair<SourceSummary, Boolean> {
        val now = Instant.now().toString()
        val db = writableDatabase
        db.beginTransaction()
        var targetId = 0L
        var deduplicated = false
        try {
            val existingId = findLocalId(db, normalizedUrl)
            if (existingId != null) {
                val detail = loadDetailSync(db, existingId)
                if (detail != null && detail.status != "failed") {
                    db.setTransactionSuccessful()
                    return detail.toSummary() to true
                }
                val cv = ContentValues().apply {
                    put("status", "queued")
                    put("error_message", "")
                    if (userNotes.isNotBlank()) put("user_notes", userNotes)
                    if (mediaFiles.isNotEmpty()) put("media_files_json", json.encodeToString(mediaFiles))
                    if (thumbnailPath.isNotBlank()) put("thumbnail_url", thumbnailPath)
                    put("updated_at", now)
                }
                db.update("cached_sources", cv, "local_id = ?", arrayOf(existingId.toString()))
                targetId = existingId
            } else {
                val cv = ContentValues().apply {
                    put("remote_id", 0L)
                    put("backend_origin", "phone")
                    put("url", url)
                    put("normalized_url", normalizedUrl)
                    put("platform", platform)
                    put("content_type", contentType)
                    put("title", title)
                    put("thumbnail_url", thumbnailPath)
                    put("status", "queued")
                    put("user_notes", userNotes)
                    put("media_files_json", json.encodeToString(mediaFiles))
                    put("created_at", now)
                    put("updated_at", now)
                }
                targetId = db.insert("cached_sources", null, cv)
                // Mirror remote_id = local_id so UI identifiers stay uniform
                val idFix = ContentValues().apply { put("remote_id", targetId) }
                db.update("cached_sources", idFix, "local_id = ?", arrayOf(targetId.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
        val summary = getSourceDetail(targetId)?.toSummary() ?: SourceSummary(
            id = targetId,
            localId = targetId,
            url = url,
            normalizedUrl = normalizedUrl,
            platform = platform,
            contentType = contentType,
            title = title,
            thumbnailUrl = thumbnailPath,
            status = "queued",
            createdAt = now,
            updatedAt = now,
        )
        return summary to deduplicated
    }

    fun markQueuedForRescan(localId: Long) {
        setSourceStatus(localId, "queued", "")
    }

    fun setSourceStatus(localId: Long, status: String, errorMessage: String = "") {
        val now = Instant.now().toString()
        val cv = ContentValues().apply {
            put("status", status)
            put("error_message", errorMessage)
            put("updated_at", now)
        }
        writableDatabase.update("cached_sources", cv, "local_id = ?", arrayOf(localId.toString()))
        notifyChanged()
    }

    fun saveExtractionResult(
        localId: Long,
        contentType: String,
        title: String,
        creator: String,
        summary: String,
        category: String,
        isList: Boolean,
        tags: List<String>,
        links: List<ExtractedLink>,
        items: List<IdeaItemDraft>,
        thumbnailPath: String,
        rawCaption: String,
        rawTranscript: String,
        aiProvider: String,
    ) {
        val now = Instant.now().toString()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("backend_origin", "phone")
                put("content_type", contentType)
                put("title", title)
                put("creator", creator)
                if (thumbnailPath.isNotBlank()) put("thumbnail_url", thumbnailPath)
                put("summary", summary)
                put("category", category)
                put("is_list", if (isList) 1 else 0)
                put("status", "completed")
                put("error_message", "")
                put("ai_provider", aiProvider)
                put("raw_caption", rawCaption)
                put("raw_transcript", rawTranscript)
                put("tags_json", json.encodeToString(tags))
                put("links_json", json.encodeToString(links))
                put("updated_at", now)
            }
            db.update("cached_sources", cv, "local_id = ?", arrayOf(localId.toString()))
            db.delete("cached_items", "local_source_id = ?", arrayOf(localId.toString()))
            for ((idx, item) in items.withIndex()) {
                val icv = ContentValues().apply {
                    put("local_source_id", localId)
                    put("remote_item_id", 0L)
                    put("title", item.title)
                    put("details", item.details)
                    put("item_type", item.itemType)
                    put("group_name", item.groupName)
                    put("url", item.url)
                    put("position", idx)
                    put("is_checked", 0)
                    put("user_notes", "")
                    put("created_at", now)
                }
                db.insert("cached_items", null, icv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    fun getMediaFiles(localId: Long): List<String> {
        readableDatabase.rawQuery(
            "SELECT media_files_json FROM cached_sources WHERE local_id = ?",
            arrayOf(localId.toString()),
        ).use { c ->
            if (!c.moveToFirst()) return emptyList()
            val raw = c.getString(0) ?: "[]"
            return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        }
    }

    fun addLocalItem(
        localSourceId: Long,
        title: String,
        details: String = "",
        itemType: String = "idea",
        groupName: String = "",
        url: String = "",
    ): IdeaItem {
        val now = Instant.now().toString()
        val db = writableDatabase
        var maxPos = -1
        db.rawQuery(
            "SELECT COALESCE(MAX(position), -1) FROM cached_items WHERE local_source_id = ?",
            arrayOf(localSourceId.toString()),
        ).use { c ->
            if (c.moveToFirst()) maxPos = c.getInt(0)
        }
        val pos = maxPos + 1
        val cv = ContentValues().apply {
            put("local_source_id", localSourceId)
            put("remote_item_id", 0L)
            put("title", title.trim())
            put("details", details.trim())
            put("item_type", itemType)
            put("group_name", groupName.trim())
            put("url", url.trim())
            put("position", pos)
            put("is_checked", 0)
            put("user_notes", "")
            put("created_at", now)
        }
        val newId = db.insert("cached_items", null, cv)
        notifyChanged()
        return IdeaItem(
            id = newId,
            sourceId = localSourceId,
            title = title.trim(),
            details = details.trim(),
            itemType = itemType,
            groupName = groupName.trim(),
            url = url.trim(),
            position = pos,
            isChecked = false,
            userNotes = "",
            createdAt = now,
        )
    }

    fun patchLocalItem(
        localItemId: Long,
        title: String? = null,
        details: String? = null,
        userNotes: String? = null,
        isChecked: Boolean? = null,
    ) {
        val cv = ContentValues()
        if (title != null) cv.put("title", title.trim())
        if (details != null) cv.put("details", details.trim())
        if (userNotes != null) cv.put("user_notes", userNotes.trim())
        if (isChecked != null) cv.put("is_checked", if (isChecked) 1 else 0)
        if (cv.size() == 0) return
        writableDatabase.update("cached_items", cv, "local_item_id = ?", arrayOf(localItemId.toString()))
        notifyChanged()
    }

    fun deleteLocalItem(localItemId: Long) {
        writableDatabase.delete("cached_items", "local_item_id = ?", arrayOf(localItemId.toString()))
        notifyChanged()
    }

    fun deleteLocalSource(localId: Long) {
        writableDatabase.delete("cached_sources", "local_id = ?", arrayOf(localId.toString()))
        runCatching {
            File(appContext.filesDir, "media/source_$localId").deleteRecursively()
        }
        notifyChanged()
    }

    fun querySources(
        q: String = "",
        category: String = "",
        platform: String = "",
    ): List<SourceSummary> {
        val db = readableDatabase
        val wheres = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (category.isNotBlank() && category != "All") {
            wheres += "s.category = ?"
            args += category
        }
        if (platform.isNotBlank() && platform != "All") {
            wheres += "s.platform = ?"
            args += platform.lowercase()
        }
        if (q.isNotBlank()) {
            val pattern = "%${q.trim()}%"
            wheres += """
                (s.title LIKE ? OR s.summary LIKE ? OR s.raw_caption LIKE ? OR s.tags_json LIKE ? OR s.links_json LIKE ?
                OR EXISTS (SELECT 1 FROM cached_items i WHERE i.local_source_id = s.local_id AND (i.title LIKE ? OR i.details LIKE ? OR i.group_name LIKE ?)))
            """.trimIndent()
            repeat(8) { args += pattern }
        }

        val whereSql = if (wheres.isNotEmpty()) "WHERE ${wheres.joinToString(" AND ")}" else ""
        val sql = """
            SELECT s.*,
                   (SELECT COUNT(*) FROM cached_items i WHERE i.local_source_id = s.local_id) AS item_count,
                   (SELECT COUNT(*) FROM cached_items i WHERE i.local_source_id = s.local_id AND i.is_checked = 1) AS checked_count
            FROM cached_sources s
            $whereSql
            ORDER BY s.created_at DESC
        """.trimIndent()

        val result = mutableListOf<SourceSummary>()
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                val localId = c.getLong(c.getColumnIndexOrThrow("local_id"))
                val remoteId = c.getLong(c.getColumnIndexOrThrow("remote_id"))
                val origin = c.getString(c.getColumnIndexOrThrow("backend_origin"))?.ifBlank { "phone" } ?: "phone"
                val tagsJson = c.getString(c.getColumnIndexOrThrow("tags_json")) ?: "[]"
                val tags = runCatching { json.decodeFromString<List<String>>(tagsJson) }.getOrDefault(emptyList())
                result += SourceSummary(
                    id = if (origin != "phone" && remoteId > 0L) remoteId else localId,
                    localId = localId,
                    backendOrigin = origin,
                    url = c.getString(c.getColumnIndexOrThrow("url")) ?: "",
                    normalizedUrl = c.getString(c.getColumnIndexOrThrow("normalized_url")) ?: "",
                    platform = c.getString(c.getColumnIndexOrThrow("platform")) ?: "manual",
                    contentType = c.getString(c.getColumnIndexOrThrow("content_type")) ?: "unknown",
                    title = c.getString(c.getColumnIndexOrThrow("title")) ?: "",
                    creator = c.getString(c.getColumnIndexOrThrow("creator")) ?: "",
                    thumbnailUrl = c.getString(c.getColumnIndexOrThrow("thumbnail_url")) ?: "",
                    summary = c.getString(c.getColumnIndexOrThrow("summary")) ?: "",
                    category = c.getString(c.getColumnIndexOrThrow("category")) ?: "Other",
                    isList = c.getInt(c.getColumnIndexOrThrow("is_list")) == 1,
                    status = c.getString(c.getColumnIndexOrThrow("status")) ?: "completed",
                    errorMessage = c.getString(c.getColumnIndexOrThrow("error_message")) ?: "",
                    aiProvider = c.getString(c.getColumnIndexOrThrow("ai_provider")) ?: "",
                    itemCount = c.getInt(c.getColumnIndexOrThrow("item_count")),
                    checkedCount = c.getInt(c.getColumnIndexOrThrow("checked_count")),
                    tags = tags,
                    createdAt = c.getString(c.getColumnIndexOrThrow("created_at")) ?: "",
                    updatedAt = c.getString(c.getColumnIndexOrThrow("updated_at")) ?: "",
                )
            }
        }
        return result
    }

    fun getSourceDetail(localId: Long): SourceDetail? = loadDetailSync(readableDatabase, localId)

    private fun loadDetailSync(db: SQLiteDatabase, localId: Long): SourceDetail? {
        var detail: SourceDetail? = null
        db.rawQuery("SELECT * FROM cached_sources WHERE local_id = ?", arrayOf(localId.toString())).use { c ->
            if (c.moveToFirst()) {
                val remoteId = c.getLong(c.getColumnIndexOrThrow("remote_id"))
                val origin = c.getString(c.getColumnIndexOrThrow("backend_origin"))?.ifBlank { "phone" } ?: "phone"
                val tagsJson = c.getString(c.getColumnIndexOrThrow("tags_json")) ?: "[]"
                val linksJson = c.getString(c.getColumnIndexOrThrow("links_json")) ?: "[]"
                val tags = runCatching { json.decodeFromString<List<String>>(tagsJson) }.getOrDefault(emptyList())
                val links = runCatching { json.decodeFromString<List<ExtractedLink>>(linksJson) }.getOrDefault(emptyList())
                val items = loadItemsForLocalSource(db, localId)
                detail = SourceDetail(
                    id = if (origin != "phone" && remoteId > 0L) remoteId else localId,
                    localId = localId,
                    backendOrigin = origin,
                    url = c.getString(c.getColumnIndexOrThrow("url")) ?: "",
                    normalizedUrl = c.getString(c.getColumnIndexOrThrow("normalized_url")) ?: "",
                    platform = c.getString(c.getColumnIndexOrThrow("platform")) ?: "manual",
                    contentType = c.getString(c.getColumnIndexOrThrow("content_type")) ?: "unknown",
                    title = c.getString(c.getColumnIndexOrThrow("title")) ?: "",
                    creator = c.getString(c.getColumnIndexOrThrow("creator")) ?: "",
                    thumbnailUrl = c.getString(c.getColumnIndexOrThrow("thumbnail_url")) ?: "",
                    summary = c.getString(c.getColumnIndexOrThrow("summary")) ?: "",
                    category = c.getString(c.getColumnIndexOrThrow("category")) ?: "Other",
                    isList = c.getInt(c.getColumnIndexOrThrow("is_list")) == 1,
                    status = c.getString(c.getColumnIndexOrThrow("status")) ?: "completed",
                    errorMessage = c.getString(c.getColumnIndexOrThrow("error_message")) ?: "",
                    aiProvider = c.getString(c.getColumnIndexOrThrow("ai_provider")) ?: "",
                    itemCount = items.size,
                    checkedCount = items.count { it.isChecked },
                    tags = tags,
                    createdAt = c.getString(c.getColumnIndexOrThrow("created_at")) ?: "",
                    updatedAt = c.getString(c.getColumnIndexOrThrow("updated_at")) ?: "",
                    rawCaption = c.getString(c.getColumnIndexOrThrow("raw_caption")) ?: "",
                    rawTranscript = c.getString(c.getColumnIndexOrThrow("raw_transcript")) ?: "",
                    userNotes = c.getString(c.getColumnIndexOrThrow("user_notes")) ?: "",
                    links = links,
                    items = items,
                )
            }
        }
        return detail
    }

    private fun loadItemsForLocalSource(db: SQLiteDatabase, localSourceId: Long): List<IdeaItem> {
        val items = mutableListOf<IdeaItem>()
        db.rawQuery(
            "SELECT * FROM cached_items WHERE local_source_id = ? ORDER BY position ASC, local_item_id ASC",
            arrayOf(localSourceId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val localItemId = c.getLong(c.getColumnIndexOrThrow("local_item_id"))
                items += IdeaItem(
                    id = localItemId,
                    sourceId = localSourceId,
                    title = c.getString(c.getColumnIndexOrThrow("title")) ?: "",
                    details = c.getString(c.getColumnIndexOrThrow("details")) ?: "",
                    itemType = c.getString(c.getColumnIndexOrThrow("item_type")) ?: "idea",
                    groupName = c.getString(c.getColumnIndexOrThrow("group_name")) ?: "",
                    url = c.getString(c.getColumnIndexOrThrow("url")) ?: "",
                    position = c.getInt(c.getColumnIndexOrThrow("position")),
                    isChecked = c.getInt(c.getColumnIndexOrThrow("is_checked")) == 1,
                    userNotes = c.getString(c.getColumnIndexOrThrow("user_notes")) ?: "",
                    createdAt = c.getString(c.getColumnIndexOrThrow("created_at")) ?: "",
                )
            }
        }
        return items
    }

    fun getRemoteItemId(localItemId: Long): Long {
        readableDatabase.rawQuery(
            "SELECT remote_item_id FROM cached_items WHERE local_item_id = ?",
            arrayOf(localItemId.toString()),
        ).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    fun upsertRemoteDetail(detail: SourceDetail, origin: String, notify: Boolean = true): SourceDetail {
        val cleanOrigin = origin.trim().trimEnd('/')
        val db = writableDatabase
        var savedLocalId = 0L
        db.beginTransaction()
        try {
            val existingId = findLocalId(db, detail.normalizedUrl)
            val cv = ContentValues().apply {
                put("remote_id", detail.id)
                put("backend_origin", cleanOrigin)
                put("url", detail.url)
                put("normalized_url", detail.normalizedUrl)
                put("platform", detail.platform)
                put("content_type", detail.contentType)
                put("title", detail.title)
                put("creator", detail.creator)
                put("thumbnail_url", detail.thumbnailUrl)
                put("summary", detail.summary)
                put("category", detail.category)
                put("is_list", if (detail.isList) 1 else 0)
                put("status", detail.status)
                put("error_message", detail.errorMessage)
                put("ai_provider", detail.aiProvider)
                put("raw_caption", detail.rawCaption)
                put("raw_transcript", detail.rawTranscript)
                put("user_notes", detail.userNotes)
                put("tags_json", json.encodeToString(detail.tags))
                put("links_json", json.encodeToString(detail.links))
                put("created_at", detail.createdAt.ifBlank { Instant.now().toString() })
                put("updated_at", detail.updatedAt.ifBlank { Instant.now().toString() })
            }
            savedLocalId = if (existingId != null) {
                db.update("cached_sources", cv, "local_id = ?", arrayOf(existingId.toString()))
                existingId
            } else {
                db.insert("cached_sources", null, cv)
            }
            db.delete("cached_items", "local_source_id = ?", arrayOf(savedLocalId.toString()))
            for ((idx, item) in detail.items.withIndex()) {
                val icv = ContentValues().apply {
                    put("local_source_id", savedLocalId)
                    put("remote_item_id", item.id)
                    put("title", item.title)
                    put("details", item.details)
                    put("item_type", item.itemType)
                    put("group_name", item.groupName)
                    put("url", item.url)
                    put("position", if (item.position >= 0) item.position else idx)
                    put("is_checked", if (item.isChecked) 1 else 0)
                    put("user_notes", item.userNotes)
                    put("created_at", item.createdAt.ifBlank { Instant.now().toString() })
                }
                db.insert("cached_items", null, icv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (notify) notifyChanged()
        return getSourceDetail(savedLocalId) ?: detail.copy(localId = savedLocalId, backendOrigin = cleanOrigin)
    }

    fun updateSourceThumbnail(localId: Long, thumbnailPath: String) {
        if (thumbnailPath.isBlank()) return
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("thumbnail_url", thumbnailPath)
            put("updated_at", Instant.now().toString())
        }
        val changed = db.update("cached_sources", cv, "local_id = ?", arrayOf(localId.toString()))
        if (changed > 0) notifyChanged()
    }

    fun getAllDetailsForChat(limit: Int = 80): List<SourceDetail> {
        val db = readableDatabase
        val ids = mutableListOf<Long>()
        db.rawQuery(
            "SELECT local_id FROM cached_sources ORDER BY local_id DESC LIMIT ?",
            arrayOf(limit.coerceIn(1, 200).toString()),
        ).use { c ->
            while (c.moveToNext()) ids += c.getLong(0)
        }
        return ids.mapNotNull { getSourceDetail(it) }
    }

    fun syncRemoteDetails(sources: List<SourceDetail>, origin: String): Int {
        sources.forEach { upsertRemoteDetail(it, origin, notify = false) }
        if (sources.isNotEmpty()) notifyChanged()
        return sources.size
    }

    private fun findLocalId(db: SQLiteDatabase, normalizedUrl: String): Long? {
        db.rawQuery(
            "SELECT local_id FROM cached_sources WHERE normalized_url = ?",
            arrayOf(normalizedUrl),
        ).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else null
        }
    }
}

data class IdeaItemDraft(
    val title: String,
    val details: String = "",
    val itemType: String = "idea",
    val groupName: String = "",
    val url: String = "",
)

fun SourceDetail.toSummary(): SourceSummary = SourceSummary(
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
)
