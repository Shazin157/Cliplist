package com.cliplist.app.data.local

import android.content.Context
import com.cliplist.app.data.LocalBrainTier
import com.cliplist.app.data.SettingsStore
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

class GeminiNanoBrainProvider : LocalBrainProvider {
    override val label: String = "phone:gemini-nano"
    override var lastError: String? = null
        private set

    override suspend fun generateStructuredJson(prompt: String): String? = generateText(prompt)

    override suspend fun generateReply(systemPrompt: String, userPrompt: String): String? =
        generateText("[Instructions]\n$systemPrompt\n\n$userPrompt")

    private suspend fun generateText(prompt: String): String? = withContext(Dispatchers.IO) {
        val model = runCatching { Generation.getClient() }.getOrNull() ?: return@withContext null
        try {
            if (model.checkStatus() != FeatureStatus.AVAILABLE) {
                lastError = "AICore unavailable"
                return@withContext null
            }
            withTimeoutOrNull(30_000L) {
                val resp = model.generateContent(prompt)
                resp.candidates.firstOrNull()?.text
            } ?: run {
                lastError = "Nano timeout"
                null
            }
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}"
            null
        } finally {
            runCatching { model.close() }
        }
    }
}

class LiteRtLmBrainProvider(
    private val modelFile: File,
    private val cacheDir: File,
    override val label: String,
    private val keepWarm: Boolean = false,
) : LocalBrainProvider {

    override var lastError: String? = null
        private set

    @Volatile
    private var cachedEngine: Engine? = null
    private val engineLock = Any()

    override suspend fun generateStructuredJson(prompt: String): String? = runConversation(
        systemInstruction = "Return ONLY a single valid JSON object with keys: title, summary, category, is_list, tags, links, items. Do not write explanations or markdown.",
        prompt = prompt,
        temperature = 0.2,
        timeoutMs = 120_000L,
        stripThinkTags = false,
    )

    override suspend fun generateReply(systemPrompt: String, userPrompt: String): String? = runConversation(
        systemInstruction = systemPrompt,
        prompt = userPrompt,
        temperature = 0.45,
        timeoutMs = 120_000L,
        stripThinkTags = true,
    )

    fun close() {
        synchronized(engineLock) {
            runCatching { cachedEngine?.close() }
            cachedEngine = null
        }
    }

    private fun obtainEngine(): Engine {
        synchronized(engineLock) {
            cachedEngine?.let { return it }
            cacheDir.mkdirs()
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val config = EngineConfig(
                modelPath = modelFile.absolutePath,
                backend = Backend.CPU(numOfThreads = threads),
                cacheDir = cacheDir.absolutePath,
            )
            val created = Engine(config)
            created.initialize()
            if (keepWarm) cachedEngine = created
            return created
        }
    }

    private suspend fun runConversation(
        systemInstruction: String,
        prompt: String,
        temperature: Double,
        timeoutMs: Long,
        stripThinkTags: Boolean,
    ): String? = withContext(Dispatchers.IO) {
        if (!modelFile.isFile || modelFile.length() < 10L * 1024L * 1024L) {
            lastError = "Model file missing"
            return@withContext null
        }
        var ephemeralEngine: Engine? = null
        try {
            val engine = obtainEngine().also {
                if (!keepWarm) ephemeralEngine = it
            }
            val systemInst = Contents.of(systemInstruction)
            val sampler = SamplerConfig(
                topK = 24,
                topP = 0.9,
                temperature = temperature,
            )
            val conversation = runCatching {
                engine.createConversation(
                    ConversationConfig(
                        systemInstruction = systemInst,
                        samplerConfig = sampler,
                        thinkingConfig = ThinkingConfig(
                            enableThinking = false,
                            thinkingTokenBudget = 0,
                        ),
                    ),
                )
            }.getOrElse {
                engine.createConversation(
                    ConversationConfig(
                        systemInstruction = systemInst,
                        samplerConfig = sampler,
                    ),
                )
            }
            try {
                val reply = withTimeoutOrNull(timeoutMs) {
                    val msg = conversation.sendMessage(prompt)
                    val primary = msg.contents.toString().trim()
                    val picked = if (primary.isNotBlank()) primary else msg.channels["thought"].orEmpty().trim()
                    if (stripThinkTags) {
                        picked.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
                    } else {
                        picked
                    }
                }
                if (reply.isNullOrBlank()) {
                    lastError = "Empty/timeout response"
                }
                reply
            } finally {
                runCatching { conversation.close() }
            }
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}".take(120)
            if (keepWarm) close()
            null
        } finally {
            runCatching { ephemeralEngine?.close() }
        }
    }
}

object LocalBrainResolver {
    suspend fun resolve(
        context: Context,
        settingsStore: SettingsStore,
        modelManager: ModelDownloadManager,
        keepWarm: Boolean = false,
    ): LocalBrainProvider? {
        val cacheDir = File(context.applicationContext.cacheDir, "litert_cache")
        return when (val selected = settingsStore.getSelectedBrainTier()) {
            LocalBrainTier.INSTANT_PARSER -> null
            LocalBrainTier.GEMINI_NANO -> {
                if (modelManager.refreshGeminiNanoStatus() == FeatureStatus.AVAILABLE) {
                    GeminiNanoBrainProvider()
                } else {
                    null
                }
            }
            LocalBrainTier.QWEN3_SMART,
            LocalBrainTier.GEMMA4_ULTRA,
            -> {
                val f = modelManager.modelFileFor(selected)
                if (f != null && modelManager.isBrainDownloaded(selected)) {
                    LiteRtLmBrainProvider(f, cacheDir, "phone:${selected.key}", keepWarm = keepWarm)
                } else {
                    null
                }
            }
            LocalBrainTier.AUTO -> {
                val downloadPreference = listOf(
                    LocalBrainTier.GEMMA4_ULTRA,
                    LocalBrainTier.QWEN3_SMART,
                )
                for (tier in downloadPreference) {
                    if (modelManager.isBrainDownloaded(tier)) {
                        val f = modelManager.modelFileFor(tier)
                        if (f != null) return LiteRtLmBrainProvider(f, cacheDir, "phone:${tier.key}", keepWarm = keepWarm)
                    }
                }
                if (modelManager.refreshGeminiNanoStatus() == FeatureStatus.AVAILABLE) {
                    return GeminiNanoBrainProvider()
                }
                null
            }
        }
    }
}
