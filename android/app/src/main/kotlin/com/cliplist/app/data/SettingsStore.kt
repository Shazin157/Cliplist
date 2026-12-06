package com.cliplist.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("cliplist_prefs", Context.MODE_PRIVATE)
    private val _themeModeFlow = MutableStateFlow(getThemeMode())
    val themeModeFlow: StateFlow<ThemeMode> = _themeModeFlow.asStateFlow()

    fun getProcessingMode(): ProcessingMode =
        ProcessingMode.fromKey(prefs.getString(KEY_PROCESSING_MODE, ProcessingMode.PHONE_ONLY.key))

    fun setProcessingMode(mode: ProcessingMode) {
        prefs.edit().putString(KEY_PROCESSING_MODE, mode.key).apply()
    }

    fun getLaptopUrl(): String =
        normalizeBaseUrl(prefs.getString(KEY_LAPTOP_URL, "") ?: "")

    fun setLaptopUrl(url: String) {
        prefs.edit().putString(KEY_LAPTOP_URL, normalizeBaseUrl(url)).apply()
    }

    fun getLaptopApiKey(): String =
        (prefs.getString(KEY_LAPTOP_API_KEY, "") ?: "").trim()

    fun setLaptopApiKey(key: String) {
        prefs.edit().putString(KEY_LAPTOP_API_KEY, key.trim()).apply()
    }

    fun getCloudUrl(): String =
        normalizeBaseUrl(prefs.getString(KEY_CLOUD_URL, "") ?: "")

    fun setCloudUrl(url: String) {
        prefs.edit().putString(KEY_CLOUD_URL, normalizeBaseUrl(url)).apply()
    }

    fun getCloudApiKey(): String =
        (prefs.getString(KEY_CLOUD_API_KEY, "") ?: "").trim()

    fun setCloudApiKey(key: String) {
        prefs.edit().putString(KEY_CLOUD_API_KEY, key.trim()).apply()
    }

    fun getSelectedBrainTier(): LocalBrainTier =
        LocalBrainTier.fromKey(prefs.getString(KEY_BRAIN_TIER, LocalBrainTier.AUTO.key))

    fun setSelectedBrainTier(tier: LocalBrainTier) {
        prefs.edit().putString(KEY_BRAIN_TIER, tier.key).apply()
    }

    fun getSelectedVoiceTier(): VoiceModelTier =
        VoiceModelTier.fromKey(prefs.getString(KEY_VOICE_TIER, VoiceModelTier.OFF.key))

    fun setSelectedVoiceTier(tier: VoiceModelTier) {
        prefs.edit().putString(KEY_VOICE_TIER, tier.key).apply()
    }

    fun getVoiceLanguageHint(): String =
        prefs.getString(KEY_VOICE_LANG, "auto") ?: "auto"

    fun setVoiceLanguageHint(lang: String) {
        prefs.edit().putString(KEY_VOICE_LANG, lang.trim().ifBlank { "auto" }).apply()
    }

    fun getThemeMode(): ThemeMode =
        ThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.key))

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.key).apply()
        _themeModeFlow.value = mode
    }

    fun hasDismissedModelBanner(): Boolean =
        prefs.getBoolean(KEY_DISMISSED_MODEL_BANNER, false)

    fun setDismissedModelBanner(dismissed: Boolean) {
        prefs.edit().putBoolean(KEY_DISMISSED_MODEL_BANNER, dismissed).apply()
    }

    companion object {
        private const val KEY_PROCESSING_MODE = "processing_mode"
        private const val KEY_LAPTOP_URL = "laptop_url"
        private const val KEY_LAPTOP_API_KEY = "laptop_api_key"
        private const val KEY_CLOUD_URL = "cloud_url"
        private const val KEY_CLOUD_API_KEY = "cloud_api_key"
        private const val KEY_BRAIN_TIER = "local_brain_tier"
        private const val KEY_VOICE_TIER = "local_voice_tier"
        private const val KEY_VOICE_LANG = "local_voice_lang"
        private const val KEY_THEME_MODE = "app_theme_mode"
        private const val KEY_DISMISSED_MODEL_BANNER = "dismissed_model_banner"

        fun normalizeBaseUrl(raw: String): String {
            var s = raw.trim().trimEnd('/')
            if (s.isBlank()) return ""
            if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
                s = "http://$s"
            }
            return s
        }
    }
}
