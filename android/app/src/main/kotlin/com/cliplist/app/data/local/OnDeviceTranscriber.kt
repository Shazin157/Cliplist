package com.cliplist.app.data.local

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.cliplist.app.data.VoiceModelTier
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File
import java.nio.ByteOrder
import kotlin.math.min

class OnDeviceTranscriber {
    /**
     * Decodes [videoFile]'s audio track to 16 kHz mono float samples using MediaExtractor + MediaCodec,
     * then transcribes it locally with Sherpa-ONNX Whisper (English or Multilingual auto-detect).
     */
    fun transcribeVideo(
        videoFile: File,
        tier: VoiceModelTier,
        modelManager: ModelDownloadManager,
        languageHint: String = "auto",
    ): String {
        if (!videoFile.isFile || tier == VoiceModelTier.OFF) return ""
        if (!modelManager.isVoiceDownloaded(tier)) return ""
        val modelDir = modelManager.voiceDirFor(tier) ?: return ""

        val samples16k = decodeAudioTo16kMono(videoFile, maxSeconds = 180)
        if (samples16k.isEmpty()) return ""

        val encoderPath = File(modelDir, tier.encoderFile).absolutePath
        val decoderPath = File(modelDir, tier.decoderFile).absolutePath
        val tokensPath = File(modelDir, tier.tokensFile).absolutePath

        val whisperLang = when {
            tier == VoiceModelTier.ENGLISH_TINY -> "en"
            languageHint.isBlank() || languageHint.equals("auto", ignoreCase = true) -> ""
            else -> languageHint.lowercase()
        }

        val whisperCfg = OfflineWhisperModelConfig(
            encoder = encoderPath,
            decoder = decoderPath,
            language = whisperLang,
            task = "transcribe",
            tailPaddings = -1,
        )
        val modelCfg = OfflineModelConfig(
            whisper = whisperCfg,
            tokens = tokensPath,
            numThreads = 4,
            debug = false,
            provider = "cpu",
            modelType = "whisper",
        )
        val recCfg = OfflineRecognizerConfig(modelConfig = modelCfg)

        val recognizer = OfflineRecognizer(null, recCfg)
        return try {
            val chunkSize = 28 * 16000
            val parts = mutableListOf<String>()
            var offset = 0
            while (offset < samples16k.size) {
                val end = min(offset + chunkSize, samples16k.size)
                val slice = samples16k.copyOfRange(offset, end)
                val stream = recognizer.createStream()
                try {
                    stream.acceptWaveform(slice, 16000)
                    recognizer.decode(stream)
                    val text = recognizer.getResult(stream).text.trim()
                    if (text.isNotBlank()) parts += text
                } finally {
                    runCatching { stream.release() }
                }
                offset = end
            }
            parts.joinToString(" ").trim()
        } catch (_: Exception) {
            ""
        } finally {
            runCatching { recognizer.release() }
        }
    }

    private fun decodeAudioTo16kMono(videoFile: File, maxSeconds: Int): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(videoFile.absolutePath)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return FloatArray(0)

            extractor.selectTrack(audioTrackIndex)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            var sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            var channelCount = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val monoAccumulator = FloatListBuilder(initialCapacity = 16000 * 15)
            val maxSrcSamples = sampleRate * maxSeconds
            var collectedSrcSamples = 0

            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false

            while (!sawOutputEos && collectedSrcSamples < maxSrcSamples) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val readBytes = extractor.readSampleData(inBuf, 0)
                            if (readBytes < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                val pts = extractor.sampleTime
                                codec.queueInputBuffer(inIdx, 0, readBytes, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val numShorts = shortBuf.remaining()
                            val shorts = ShortArray(numShorts)
                            shortBuf.get(shorts)

                            var i = 0
                            while (i + channelCount <= numShorts && collectedSrcSamples < maxSrcSamples) {
                                var sum = 0f
                                for (c in 0 until channelCount) {
                                    sum += shorts[i + c].toFloat() / 32768f
                                }
                                monoAccumulator.add(sum / channelCount)
                                collectedSrcSamples++
                                i += channelCount
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                }
            }

            val monoSrc = monoAccumulator.toArray()
            if (monoSrc.isEmpty()) return FloatArray(0)
            return resampleLinear(monoSrc, sampleRate, 16000)
        } catch (_: Exception) {
            return FloatArray(0)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun resampleLinear(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (srcRate <= 0 || srcRate == dstRate) return input
        val outLen = ((input.size.toLong() * dstRate) / srcRate).toInt().coerceAtLeast(1)
        val out = FloatArray(outLen)
        val ratio = (input.size - 1).toDouble() / outLen.coerceAtLeast(1)
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt()
            val frac = (pos - idx).toFloat()
            val a = input[idx]
            val b = input[min(idx + 1, input.size - 1)]
            out[i] = a + (b - a) * frac
        }
        return out
    }

    private class FloatListBuilder(initialCapacity: Int) {
        private var data = FloatArray(initialCapacity)
        private var size = 0

        fun add(v: Float) {
            if (size >= data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = v
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }
}
