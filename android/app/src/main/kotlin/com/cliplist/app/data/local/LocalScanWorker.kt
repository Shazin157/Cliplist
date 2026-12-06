package com.cliplist.app.data.local

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cliplist.app.data.ClipListRepository
import java.io.File

class LocalScanWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val sourceId = inputData.getLong(KEY_SOURCE_ID, -1L)
        if (sourceId <= 0L) return Result.failure()

        val repo = ClipListRepository.get(applicationContext)
        val db = repo.cacheDb
        val existing = db.getSourceDetail(sourceId) ?: return Result.success()

        db.setSourceStatus(sourceId, "processing", "")

        return try {
            val fetcher = OnDeviceContentFetcher(applicationContext)
            val ocr = OnDeviceOcr()
            val mediaFiles = db.getMediaFiles(sourceId)

            val content = fetcher.fetchForSource(
                sourceId = sourceId,
                url = existing.url,
                platform = existing.platform,
                contentType = existing.contentType,
                userNotes = existing.userNotes,
                existingMediaFiles = mediaFiles,
            )

            if (content.error.isNotBlank()) {
                db.setSourceStatus(sourceId, "failed", content.error)
                return Result.success()
            }

            val allImages = content.imageFiles.toMutableList()
            var thumbRel = content.thumbnailRelPath
            val workDir = fetcher.mediaDirForSource(sourceId)
            var spokenTranscript = content.transcript

            content.videoFile?.let { vidFile ->
                if (!vidFile.name.endsWith(".m4a", ignoreCase = true)) {
                    val sampledFrames = ocr.sampleVideoFrames(vidFile, File(workDir, "frames"), maxFrames = 6)
                    allImages.addAll(sampledFrames)
                    if (thumbRel.isBlank() && sampledFrames.isNotEmpty()) {
                        val mediaRoot = File(applicationContext.filesDir, "media")
                        thumbRel = sampledFrames.first().relativeTo(mediaRoot).path.replace("\\", "/")
                    }
                }
                if (spokenTranscript.isBlank()) {
                    val voiceTier = repo.settingsStore.getSelectedVoiceTier()
                    if (voiceTier != com.cliplist.app.data.VoiceModelTier.OFF) {
                        spokenTranscript = OnDeviceTranscriber().transcribeVideo(
                            videoFile = vidFile,
                            tier = voiceTier,
                            modelManager = repo.modelManager,
                            languageHint = repo.settingsStore.getVoiceLanguageHint(),
                        )
                    }
                }
                runCatching { vidFile.delete() }
            }

            if (thumbRel.isBlank() && content.remoteThumbnailUrl.isNotBlank()) {
                thumbRel = content.remoteThumbnailUrl
            }

            val enrichedContent = content.copy(transcript = spokenTranscript)
            val ocrText = ocr.recognizeTextAcrossImages(allImages)
            val brain = LocalBrainResolver.resolve(applicationContext, repo.settingsStore, repo.modelManager)
            val extractor = OnDeviceAiExtractor()
            val result = extractor.extract(
                content = enrichedContent,
                ocrText = ocrText,
                userNotes = existing.userNotes,
                sourceUrl = existing.url,
                brainProvider = brain,
            )

            val mergedTranscript = listOf(
                spokenTranscript,
                ocrText.takeIf { it.isNotBlank() }?.let { "[On-Screen OCR]\n$it" }.orEmpty(),
            )
                .filter { it.isNotBlank() }
                .joinToString("\n\n")

            db.saveExtractionResult(
                localId = sourceId,
                contentType = content.contentType,
                title = result.title,
                creator = content.creator,
                summary = result.summary,
                category = result.category,
                isList = result.isList,
                tags = result.tags,
                links = result.links,
                items = result.items,
                thumbnailPath = thumbRel,
                rawCaption = content.description,
                rawTranscript = mergedTranscript,
                aiProvider = result.providerLabel,
            )
            Result.success()
        } catch (exc: Exception) {
            db.setSourceStatus(sourceId, "failed", exc.message ?: "Scan failed")
            Result.success()
        }
    }

    companion object {
        private const val KEY_SOURCE_ID = "source_id"
        private const val QUEUE_WORK_NAME = "cliplist_local_scan_queue"

        fun enqueue(context: Context, sourceId: Long) {
            val data = Data.Builder().putLong(KEY_SOURCE_ID, sourceId).build()
            val req = OneTimeWorkRequestBuilder<LocalScanWorker>()
                .setInputData(data)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(QUEUE_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }
}
