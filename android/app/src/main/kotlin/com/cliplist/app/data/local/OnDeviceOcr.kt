package com.cliplist.app.data.local

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OnDeviceOcr {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /**
     * Samples up to [maxFrames] evenly spaced frames from [videoFile] using MediaMetadataRetriever.
     */
    fun sampleVideoFrames(
        videoFile: File,
        framesDir: File,
        maxFrames: Int = 6,
    ): List<File> {
        if (!videoFile.isFile) return emptyList()
        framesDir.mkdirs()
        val retriever = MediaMetadataRetriever()
        val out = mutableListOf<File>()
        try {
            retriever.setDataSource(videoFile.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val stepCount = maxFrames.coerceAtLeast(1)
            val timestampsUs = if (durationMs <= 1500L) {
                listOf(0L)
            } else {
                (0 until stepCount).map { idx ->
                    val frac = (idx + 0.5) / stepCount.toDouble()
                    (durationMs * 1000.0 * frac).toLong()
                }
            }

            timestampsUs.forEachIndexed { idx, timeUs ->
                val bmp = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: if (idx == 0) retriever.frameAtTime else null
                if (bmp != null) {
                    val scaled = downscaleIfNeeded(bmp, 1280)
                    val dest = File(framesDir, "frame_%02d.jpg".format(idx))
                    FileOutputStream(dest).use { fos ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                    }
                    if (scaled !== bmp) scaled.recycle()
                    bmp.recycle()
                    out += dest
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { retriever.release() }
        }
        return out
    }

    /**
     * Extracts clean, deduplicated on-screen text across [imageFiles] using ML Kit Text Recognition.
     */
    suspend fun recognizeTextAcrossImages(imageFiles: List<File>): String {
        if (imageFiles.isEmpty()) return ""
        val seenLines = linkedSetOf<String>()
        for (file in imageFiles.take(10)) {
            if (!file.isFile) continue
            val bmp = decodeSampledBitmap(file, 1280) ?: continue
            try {
                val input = InputImage.fromBitmap(bmp, 0)
                val visionText = recognizer.process(input).awaitTask()
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val cleaned = line.text.trim().replace(Regex("""\s+"""), " ")
                        if (cleaned.length >= 2) {
                            seenLines += cleaned
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                bmp.recycle()
            }
        }
        return seenLines.joinToString("\n")
    }

    private fun decodeSampledBitmap(file: File, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (w / sample > maxDim * 2 || h / sample > maxDim * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        return downscaleIfNeeded(bmp, maxDim)
    }

    private fun downscaleIfNeeded(bmp: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(bmp.width, bmp.height)
        if (maxSide <= maxDim) return bmp
        val ratio = maxDim.toFloat() / maxSide.toFloat()
        val nw = (bmp.width * ratio).toInt().coerceAtLeast(1)
        val nh = (bmp.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, nw, nh, true)
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { exc ->
            if (cont.isActive) cont.resumeWithException(exc)
        }
        addOnCanceledListener {
            cont.cancel()
        }
    }
}
