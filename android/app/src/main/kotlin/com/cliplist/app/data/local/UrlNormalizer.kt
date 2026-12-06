package com.cliplist.app.data.local

import android.net.Uri

object UrlNormalizer {
    private val URL_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val STRIP_PARAMS = setOf(
        "igsh", "igshid", "si", "feature",
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "fbclid", "gclid", "pp", "ab_channel",
    )

    fun extractFirstUrl(text: String): String {
        val m = URL_REGEX.find(text.trim()) ?: return text.trim()
        return m.value.trimEnd('.', ',', ')', ';', ']')
    }

    fun detectPlatform(url: String): String {
        val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        return when {
            host.contains("youtube.com") || host.contains("youtu.be") || host.contains("youtube-nocookie.com") -> "youtube"
            host.contains("instagram.com") || host.contains("instagr.am") -> "instagram"
            else -> "manual"
        }
    }

    fun normalizeUrl(rawUrl: String): Pair<String, String> {
        var cleaned = extractFirstUrl(rawUrl)
        var uri = runCatching { Uri.parse(cleaned) }.getOrNull()
        if (uri == null || uri.scheme.isNullOrBlank()) {
            cleaned = "https://$cleaned"
            uri = runCatching { Uri.parse(cleaned) }.getOrNull()
        }
        if (uri == null) return cleaned to "manual"

        var host = uri.host.orEmpty().lowercase()
        if (host.startsWith("www.")) host = host.removePrefix("www.")
        if (host.startsWith("m.")) host = host.removePrefix("m.")

        val platform = detectPlatform(cleaned)
        val path = (uri.path ?: "/").trimEnd('/').ifEmpty { "/" }

        if (host == "youtu.be" && path.length > 1) {
            val vid = path.trimStart('/').split("/").firstOrNull().orEmpty()
            if (vid.isNotBlank()) return "https://www.youtube.com/watch?v=$vid" to "youtube"
        }

        if (platform == "youtube") {
            if (path.startsWith("/shorts/")) {
                val parts = path.split("/").filter { it.isNotBlank() }
                if (parts.size >= 2) {
                    return "https://www.youtube.com/shorts/${parts[1]}" to "youtube"
                }
            }
            val queryPairs = uri.queryParameterNames
                .filter { it.lowercase() !in STRIP_PARAMS }
                .filter { path != "/watch" || it == "v" || it == "list" }
                .mapNotNull { key -> uri.getQueryParameter(key)?.let { key to it } }

            val rebuilt = Uri.Builder()
                .scheme("https")
                .authority("www.youtube.com")
                .path(path)
                .apply {
                    queryPairs.forEach { (k, v) -> appendQueryParameter(k, v) }
                }
                .build()
                .toString()
            return rebuilt to "youtube"
        }

        if (platform == "instagram") {
            val parts = path.split("/").filter { it.isNotBlank() }
            if (parts.size >= 2 && parts[0] in setOf("reel", "reels", "p", "tv")) {
                val kind = if (parts[0] == "reels") "reel" else parts[0]
                return "https://www.instagram.com/$kind/${parts[1]}/" to "instagram"
            }
            val queryPairs = uri.queryParameterNames
                .filter { it.lowercase() !in STRIP_PARAMS }
                .mapNotNull { key -> uri.getQueryParameter(key)?.let { key to it } }
            val rebuilt = Uri.Builder()
                .scheme("https")
                .authority("www.instagram.com")
                .path("$path/")
                .apply {
                    queryPairs.forEach { (k, v) -> appendQueryParameter(k, v) }
                }
                .build()
                .toString()
            return rebuilt to "instagram"
        }

        val queryPairs = uri.queryParameterNames
            .filter { it.lowercase() !in STRIP_PARAMS }
            .mapNotNull { key -> uri.getQueryParameter(key)?.let { key to it } }
        val rebuilt = Uri.Builder()
            .scheme(uri.scheme?.lowercase() ?: "https")
            .authority(uri.encodedAuthority?.lowercase() ?: host)
            .path(path)
            .apply {
                queryPairs.forEach { (k, v) -> appendQueryParameter(k, v) }
            }
            .build()
            .toString()
        return rebuilt to platform
    }
}
