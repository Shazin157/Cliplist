package com.cliplist.app.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ExtractedLink(
    val label: String = "",
    val url: String,
)

@Serializable
data class IdeaItem(
    val id: Long,
    @SerialName("source_id") val sourceId: Long,
    val title: String,
    val details: String = "",
    @SerialName("item_type") val itemType: String = "idea",
    @SerialName("group_name") val groupName: String = "",
    val url: String = "",
    val position: Int = 0,
    @SerialName("is_checked") val isChecked: Boolean = false,
    @SerialName("user_notes") val userNotes: String = "",
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class SourceSummary(
    val id: Long,
    val url: String,
    @SerialName("normalized_url") val normalizedUrl: String,
    val platform: String,
    @SerialName("content_type") val contentType: String = "unknown",
    val title: String = "",
    val creator: String = "",
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    val summary: String = "",
    val category: String = "Other",
    @SerialName("is_list") val isList: Boolean = true,
    val status: String = "queued",
    @SerialName("error_message") val errorMessage: String = "",
    @SerialName("ai_provider") val aiProvider: String = "",
    @SerialName("item_count") val itemCount: Int = 0,
    @SerialName("checked_count") val checkedCount: Int = 0,
    val tags: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    val localId: Long = id,
    val backendOrigin: String = "phone",
)

@Serializable
data class SourceDetail(
    val id: Long,
    val url: String,
    @SerialName("normalized_url") val normalizedUrl: String,
    val platform: String,
    @SerialName("content_type") val contentType: String = "unknown",
    val title: String = "",
    val creator: String = "",
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    val summary: String = "",
    val category: String = "Other",
    @SerialName("is_list") val isList: Boolean = true,
    val status: String = "queued",
    @SerialName("error_message") val errorMessage: String = "",
    @SerialName("ai_provider") val aiProvider: String = "",
    @SerialName("item_count") val itemCount: Int = 0,
    @SerialName("checked_count") val checkedCount: Int = 0,
    val tags: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("raw_caption") val rawCaption: String = "",
    @SerialName("raw_transcript") val rawTranscript: String = "",
    @SerialName("user_notes") val userNotes: String = "",
    val links: List<ExtractedLink> = emptyList(),
    val items: List<IdeaItem> = emptyList(),
    val localId: Long = id,
    val backendOrigin: String = "phone",
)

@Serializable
data class ShareResponse(
    val source: SourceSummary,
    val deduplicated: Boolean = false,
    val message: String = "",
)

enum class LocalBrainTier(
    val key: String,
    val displayName: String,
    val badge: String,
    val minRamGb: Int,
    val sizeLabel: String,
    val description: String,
    val downloadUrl: String = "",
    val fileName: String = "",
    val expectedBytes: Long = 0L,
) {
    AUTO(
        key = "auto",
        displayName = "Auto (Best Available)",
        badge = "Auto AI",
        minRamGb = 2,
        sizeLabel = "Uses downloaded or Nano",
        description = "Uses Gemini Nano (if flagship AICore) or your downloaded offline model, falling back to Instant Parser.",
    ),
    GEMINI_NANO(
        key = "gemini_nano",
        displayName = "Gemini Nano (Built-In)",
        badge = "Gemini Nano",
        minRamGb = 8,
        sizeLabel = "0 MB (System AICore)",
        description = "Flagship NPU built-in AI on supported devices (Pixel 8+/9, Galaxy S24+/S25).",
    ),
    QWEN3_SMART(
        key = "qwen3_1_7b",
        displayName = "Smart Brain (Qwen 3 1.7B)",
        badge = "Qwen3 1.7B",
        minRamGb = 4,
        sizeLabel = "~932 MB",
        description = "Fast, balanced offline extraction for 4-6 GB+ RAM Android phones.",
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        expectedBytes = 977_184_032L,
    ),
    GEMMA4_ULTRA(
        key = "gemma4_e2b",
        displayName = "Pro Brain (Gemma 4 E2B)",
        badge = "Gemma4 E2B",
        minRamGb = 8,
        sizeLabel = "~2.41 GB",
        description = "Strongest offline synthesis for messy transcripts & Reels (8 GB+ RAM phones).",
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
        fileName = "gemma-4-E2B-it.litertlm",
        expectedBytes = 2_588_147_712L,
    ),
    INSTANT_PARSER(
        key = "instant",
        displayName = "Instant Parser + ML Kit OCR",
        badge = "Instant OCR",
        minRamGb = 2,
        sizeLabel = "0 MB (Built-In)",
        description = "Zero extra downloads. Uses on-device ML Kit OCR + smart list/link parsing (< 1 sec).",
    );

    companion object {
        fun fromKey(key: String?): LocalBrainTier = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

enum class VoiceModelTier(
    val key: String,
    val displayName: String,
    val sizeLabel: String,
    val description: String,
    val folderName: String = "",
    val encoderUrl: String = "",
    val decoderUrl: String = "",
    val tokensUrl: String = "",
    val encoderFile: String = "",
    val decoderFile: String = "",
    val tokensFile: String = "",
) {
    OFF(
        key = "off",
        displayName = "Off (Captions + OCR Only)",
        sizeLabel = "0 MB",
        description = "Fastest & lightest. Uses video captions and ML Kit screen text OCR.",
    ),
    ENGLISH_TINY(
        key = "whisper_tiny_en",
        displayName = "English Speech (Whisper Tiny.en)",
        sizeLabel = "~99 MB",
        description = "Transcribes English spoken Reels/Shorts when no captions exist.",
        folderName = "whisper-tiny-en",
        encoderUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny.en/resolve/main/tiny.en-encoder.int8.onnx",
        decoderUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny.en/resolve/main/tiny.en-decoder.int8.onnx",
        tokensUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny.en/resolve/main/tiny.en-tokens.txt",
        encoderFile = "tiny.en-encoder.int8.onnx",
        decoderFile = "tiny.en-decoder.int8.onnx",
        tokensFile = "tiny.en-tokens.txt",
    ),
    MULTILINGUAL_BASE(
        key = "whisper_base_multi",
        displayName = "Multilingual Speech (Whisper Base)",
        sizeLabel = "~153 MB",
        description = "Auto-detects & transcribes 90+ languages (Hindi, Spanish, Arabic, etc.) locally.",
        folderName = "whisper-base-multi",
        encoderUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-encoder.int8.onnx",
        decoderUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-decoder.int8.onnx",
        tokensUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-tokens.txt",
        encoderFile = "base-encoder.int8.onnx",
        decoderFile = "base-decoder.int8.onnx",
        tokensFile = "base-tokens.txt",
    );

    companion object {
        fun fromKey(key: String?): VoiceModelTier = entries.firstOrNull { it.key == key } ?: OFF
    }
}

enum class ProcessingMode(
    val key: String,
    val displayName: String,
    val badge: String,
    val description: String,
) {
    PHONE_ONLY(
        key = "phone_only",
        displayName = "Phone Only (100% Offline AI)",
        badge = "Phone AI",
        description = "Runs completely on your phone using ML Kit OCR, Whisper, and local Qwen/Gemma/Nano.",
    ),
    AUTO_HYBRID(
        key = "auto_hybrid",
        displayName = "Auto: Laptop → Cloud → Phone",
        badge = "Auto Mode",
        description = "Tries your Laptop Wi-Fi server first, then Cloud server, and falls back to Phone AI if offline.",
    ),
    LAPTOP(
        key = "laptop",
        displayName = "Laptop Server (Home Wi-Fi)",
        badge = "Laptop",
        description = "Sends links & screenshots to your PC running the Python backend (Ollama + Whisper + yt-dlp).",
    ),
    CLOUD(
        key = "cloud",
        displayName = "Cloud Server (HTTPS + API Key)",
        badge = "Cloud",
        description = "Works on mobile data anywhere via your deployed Render/Cloud server (Gemini Flash).",
    );

    companion object {
        fun fromKey(key: String?): ProcessingMode = entries.firstOrNull { it.key == key } ?: PHONE_ONLY
    }
}

enum class ThemeMode(
    val key: String,
    val label: String,
) {
    SYSTEM("system", "Auto"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromKey(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

@Serializable
data class HealthResponse(
    val status: String = "ok",
    @SerialName("auth_required") val authRequired: Boolean = false,
    val authenticated: Boolean = true,
    @SerialName("cloud_mode") val cloudMode: Boolean = false,
    @SerialName("active_ai_mode") val activeAiMode: String = "hybrid",
    @SerialName("gemini_configured") val geminiConfigured: Boolean = false,
    @SerialName("ollama_reachable") val ollamaReachable: Boolean = false,
    @SerialName("ollama_models") val ollamaModels: List<String> = emptyList(),
    @SerialName("total_sources") val totalSources: Int = 0,
    @SerialName("total_items") val totalItems: Int = 0,
)

@Serializable
data class SyncResponse(
    val sources: List<SourceDetail> = emptyList(),
    @SerialName("server_time") val serverTime: String = "",
)
