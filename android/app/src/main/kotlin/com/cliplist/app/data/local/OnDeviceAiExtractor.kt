package com.cliplist.app.data.local

import com.cliplist.app.data.ExtractedLink
import com.cliplist.app.data.IdeaItemDraft
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

data class ExtractionOutcome(
    val title: String,
    val summary: String,
    val category: String,
    val isList: Boolean,
    val tags: List<String>,
    val links: List<ExtractedLink>,
    val items: List<IdeaItemDraft>,
    val providerLabel: String,
)

interface LocalBrainProvider {
    val label: String
    val lastError: String? get() = null
    suspend fun generateStructuredJson(prompt: String): String?
    suspend fun generateReply(systemPrompt: String, userPrompt: String): String? = null
    fun generateReplyStream(systemPrompt: String, userPrompt: String): Flow<String>? = null
}

class OnDeviceAiExtractor {
    private val categories = listOf(
        "Places & Travel",
        "Food & Recipes",
        "Tools & Apps",
        "Books & Media",
        "Business & Content",
        "Fitness & Health",
        "Shopping",
        "How-To & Tips",
        "Other",
    )

    private val urlRegex = Regex(
        """(https?://[^\s<>"')\]]+|(?:[a-z0-9-]+\.)+(?:com|org|net|io|ai|dev|app|co|sh|me|gov|edu|uk)(?:/[^\s<>"')\]]*)?)""",
        RegexOption.IGNORE_CASE,
    )

    private val listLineRegex = Regex("""^\s*(?:(\d{1,2})[.)\-:]\s+|[-*•▸✅👉]\s+)(.+)$""")
    private val hashtagRegex = Regex("""#([A-Za-z0-9_]{2,32})""")

    suspend fun extract(
        content: ExtractedContent,
        ocrText: String,
        userNotes: String,
        sourceUrl: String,
        brainProvider: LocalBrainProvider? = null,
    ): ExtractionOutcome {
        val rawTexts = listOf(content.title, content.description, content.transcript, ocrText, userNotes)
        val extractedLinks = extractDeterministicLinks(rawTexts, sourceUrl)

        var fallbackNote: String? = null
        if (brainProvider != null) {
            val prompt = buildCompactExtractionPrompt(content, ocrText, userNotes)
            val rawJson = runCatching { brainProvider.generateStructuredJson(prompt) }.getOrNull()
            if (!rawJson.isNullOrBlank()) {
                parseLlmJson(
                    rawJson = rawJson,
                    fallbackTitle = content.title,
                    deterministicLinks = extractedLinks,
                    providerLabel = brainProvider.label,
                )?.let { return it }
                fallbackNote = "invalid JSON from ${brainProvider.label}"
            } else {
                fallbackNote = brainProvider.lastError
            }
        }

        val ruleOutcome = extractWithSmartRules(
            content = content,
            ocrText = ocrText,
            userNotes = userNotes,
            links = extractedLinks,
        )
        return if (!fallbackNote.isNullOrBlank()) {
            ruleOutcome.copy(providerLabel = "${ruleOutcome.providerLabel} (fallback: ${fallbackNote.take(40)})")
        } else {
            ruleOutcome
        }
    }

    private fun extractWithSmartRules(
        content: ExtractedContent,
        ocrText: String,
        userNotes: String,
        links: List<ExtractedLink>,
    ): ExtractionOutcome {
        val combined = listOf(content.title, content.description, ocrText, content.transcript, userNotes)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")

        val category = inferCategory(combined)
        val tags = extractTags(combined, category, content.platform)

        // Parse structured lines from caption first, then OCR, then transcript sentences
        val rawLines = mutableListOf<String>()
        listOf(content.description, ocrText, userNotes).forEach { block ->
            block.lines().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isNotBlank()) rawLines += trimmed
            }
        }

        val items = mutableListOf<IdeaItemDraft>()
        val seenTitles = mutableSetOf<String>()

        fun addItem(rawTitle: String, rawDetails: String = "", itemType: String = "idea", groupName: String = "") {
            val cleanedTitle = rawTitle.trim().trimEnd('.', ':', '-').take(160)
            if (cleanedTitle.length < 3) return
            val key = cleanedTitle.lowercase()
            if (key in seenTitles) return
            if (cleanedTitle.startsWith("http", ignoreCase = true) || cleanedTitle.startsWith("#")) return
            seenTitles += key
            items += IdeaItemDraft(
                title = cleanedTitle,
                details = rawDetails.trim().take(500),
                itemType = itemType,
                groupName = groupName.take(80),
            )
        }

        val itemType = when (category) {
            "Places & Travel" -> "place"
            "Tools & Apps" -> "tool"
            "Food & Recipes" -> "recipe"
            "Books & Media" -> "book"
            "Shopping" -> "product"
            "How-To & Tips" -> "tip"
            else -> "idea"
        }

        var currentGroup = ""
        for (line in rawLines) {
            val cleaned = line.replace(hashtagRegex, "").trim()
            if (cleaned.length < 4) continue

            // Header line like "Day 1:" or "Tools:"
            if (cleaned.endsWith(":") && cleaned.length in 4..45 && !cleaned.contains("http")) {
                currentGroup = cleaned.trimEnd(':').trim()
                continue
            }

            val mList = listLineRegex.find(cleaned)
            if (mList != null) {
                val body = mList.groupValues[2].trim()
                splitTitleAndDetails(body).let { (t, d) -> addItem(t, d, itemType, currentGroup) }
                continue
            }

            // Colon / dash key-value lines common in cheat sheets & OCR slides
            if ((cleaned.contains(" — ") || cleaned.contains(" - ") || cleaned.contains(": ")) &&
                cleaned.length <= 150 &&
                !cleaned.lowercase().startsWith("http")
            ) {
                splitTitleAndDetails(cleaned).let { (t, d) -> addItem(t, d, itemType, currentGroup) }
            }
        }

        // If no bullet/structured lines matched, extract key lines from OCR or summary sentences
        if (items.isEmpty()) {
            val fallbackLines = ocrText.lines()
                .map { it.trim() }
                .filter { it.length in 5..120 && !it.startsWith("@") }
                .take(10)
            if (fallbackLines.isNotEmpty()) {
                fallbackLines.forEach { splitTitleAndDetails(it).let { (t, d) -> addItem(t, d, itemType) } }
            } else {
                val sentences = (content.description.ifBlank { content.transcript })
                    .replace(hashtagRegex, "")
                    .split(Regex("""(?<=[.!?])\s+|\n+"""))
                    .map { it.trim() }
                    .filter { it.length in 10..140 && !it.lowercase().contains("follow") && !it.lowercase().contains("subscribe") }
                    .take(6)
                sentences.forEach { splitTitleAndDetails(it).let { (t, d) -> addItem(t, d, itemType) } }
            }
        }

        val cleanTitle = pickCleanTitle(content.title, content.description, ocrText, content.creator)
        val summary = buildSummary(cleanTitle, content.description, content.transcript, ocrText, items)

        return ExtractionOutcome(
            title = cleanTitle,
            summary = summary,
            category = category,
            isList = items.size > 1,
            tags = tags,
            links = links,
            items = items.take(40),
            providerLabel = if (ocrText.isNotBlank()) "phone:ocr+parser" else "phone:parser",
        )
    }

    private fun buildCompactExtractionPrompt(
        content: ExtractedContent,
        ocrText: String,
        userNotes: String,
    ): String {
        return buildString {
            appendLine("Extract clean JSON from this saved clip.")
            appendLine("Categories: ${categories.joinToString(", ")}")
            appendLine("""Schema: {"title":"...","summary":"1-2 sentences","category":"...","is_list":true,"tags":["..."],"links":[{"label":"...","url":"https://..."}],"items":[{"title":"...","details":"...","item_type":"idea","group_name":""}]}""")
            if (content.title.isNotBlank()) appendLine("Title: ${content.title.take(180)}")
            if (content.creator.isNotBlank()) appendLine("Creator: ${content.creator.take(80)}")
            if (content.description.isNotBlank()) appendLine("Caption:\n${content.description.take(1100)}")
            if (content.transcript.isNotBlank()) appendLine("Transcript:\n${content.transcript.take(1200)}")
            if (ocrText.isNotBlank()) appendLine("On-Screen Text:\n${ocrText.take(1000)}")
            if (userNotes.isNotBlank()) appendLine("User Notes: ${userNotes.take(300)}")
            appendLine("Return ONLY valid JSON.")
        }
    }

    private val leniencyJson = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun parseLlmJson(
        rawJson: String,
        fallbackTitle: String,
        deterministicLinks: List<ExtractedLink>,
        providerLabel: String,
    ): ExtractionOutcome? {
        val withoutThink = rawJson
            .replace(Regex("""<think>.*?</think>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "")
            .trim()
        val cleaned = withoutThink
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val jsonSlice = cleaned.substring(start, end + 1)

        return runCatching {
            val obj = leniencyJson.parseToJsonElement(jsonSlice) as? JsonObject ?: return null
            val title = obj.str("title").ifBlank { fallbackTitle.ifBlank { "Saved Idea" } }
            val summary = obj.str("summary")
            val rawCat = obj.str("category").ifBlank { "Other" }
            val category = categories.firstOrNull { it.equals(rawCat, ignoreCase = true) } ?: "Other"
            val isList = (obj["is_list"] as? JsonPrimitive)?.booleanOrNull ?: true

            val tags = mutableListOf<String>()
            (obj["tags"] as? JsonArray)?.forEach { el ->
                val t = (el as? JsonPrimitive)?.contentOrNull?.trim()?.trimStart('#')?.lowercase().orEmpty()
                if (t.isNotBlank() && t !in tags) tags += t
            }

            val items = mutableListOf<IdeaItemDraft>()
            val seen = mutableSetOf<String>()
            (obj["items"] as? JsonArray)?.forEach { el ->
                val it = el as? JsonObject ?: return@forEach
                val t = it.str("title")
                if (t.isNotBlank() && seen.add(t.lowercase())) {
                    items += IdeaItemDraft(
                        title = t.take(200),
                        details = it.str("details").take(500),
                        itemType = it.str("item_type").ifBlank { "idea" },
                        groupName = it.str("group_name").take(80),
                        url = it.str("url"),
                    )
                }
            }

            val mergedLinks = linkedMapOf<String, ExtractedLink>()
            (obj["links"] as? JsonArray)?.forEach { el ->
                val lo = el as? JsonObject ?: return@forEach
                var u = lo.str("url")
                if (u.isBlank()) return@forEach
                if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
                mergedLinks.putIfAbsent(u, ExtractedLink(lo.str("label").ifBlank { u }, u))
            }
            deterministicLinks.forEach { mergedLinks.putIfAbsent(it.url, it) }

            ExtractionOutcome(
                title = title,
                summary = summary,
                category = category,
                isList = isList,
                tags = tags.take(8),
                links = mergedLinks.values.toList(),
                items = items.take(50),
                providerLabel = providerLabel,
            )
        }.getOrNull()
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun extractDeterministicLinks(texts: List<String>, sourceUrl: String): List<ExtractedLink> {
        val normSource = sourceUrl.trim().trimEnd('/').lowercase()
        val seen = linkedMapOf<String, ExtractedLink>()
        for (text in texts) {
            urlRegex.findAll(text).forEach { m ->
                var raw = m.value.trimEnd('.', ',', ';', ')', ']')
                if (raw.lowercase().startsWith("instagram.com/p/") || raw.lowercase().startsWith("youtube.com/")) {
                    raw = "https://$raw"
                } else if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
                    raw = "https://$raw"
                }
                val clean = raw.trimEnd('/')
                if (clean.lowercase() == normSource) return@forEach
                if (clean.contains("i.ytimg.com") || clean.contains("fbcdn.net")) return@forEach
                val label = clean.removePrefix("https://").removePrefix("http://").removePrefix("www.").take(60)
                seen.putIfAbsent(clean, ExtractedLink(label = label, url = clean))
            }
        }
        return seen.values.toList()
    }

    private fun splitTitleAndDetails(line: String): Pair<String, String> {
        for (sep in listOf(" — ", " – ", " - ", ": ")) {
            val idx = line.indexOf(sep)
            if (idx in 2..65) {
                val left = line.substring(0, idx).trim()
                val right = line.substring(idx + sep.length).trim()
                if (right.isNotBlank()) return left to right
            }
        }
        return line to ""
    }

    private fun inferCategory(text: String): String {
        val lower = text.lowercase()
        val rules = listOf(
            "Tools & Apps" to listOf("ai", "app", "tool", "github", "docker", "git", "code", "api", "linux", "cursor", "ollama", "claude", "website", "extension"),
            "Places & Travel" to listOf("tokyo", "kyoto", "cafe", "hotel", "travel", "trip", "flight", "itinerary", "city", "visit", "spot", "temple", "beach"),
            "Food & Recipes" to listOf("recipe", "ramen", "cook", "bake", "pasta", "chicken", "sauce", "tbsp", "grams", "restaurant", "coffee", "matcha", "food"),
            "Fitness & Health" to listOf("workout", "gym", "protein", "sets", "reps", "exercise", "stretch", "sleep", "cardio", "muscle"),
            "Books & Media" to listOf("book", "read", "movie", "film", "podcast", "documentary", "album", "novel", "author"),
            "Business & Content" to listOf("startup", "marketing", "saas", "revenue", "linkedin", "content", "hooks", "newsletter", "business"),
            "Shopping" to listOf("buy", "amazon", "price", "deal", "sneakers", "desk setup", "gear", "review", "unboxing"),
            "How-To & Tips" to listOf("how to", "step", "guide", "roadmap", "tips", "cheat sheet", "checklist", "tutorial", "level"),
        )
        var bestCat = "Other"
        var bestScore = 0
        for ((cat, kws) in rules) {
            val score = kws.count { lower.contains(it) }
            if (score > bestScore) {
                bestScore = score
                bestCat = cat
            }
        }
        return bestCat
    }

    private fun extractTags(text: String, category: String, platform: String): List<String> {
        val tags = linkedSetOf<String>()
        hashtagRegex.findAll(text).forEach { m ->
            val tag = m.groupValues[1].lowercase()
            if (tag.length >= 2 && tags.size < 5) tags += tag
        }
        if (tags.size < 3) {
            tags += category.split("&").first().trim().lowercase()
        }
        if (platform != "manual" && tags.size < 4) {
            tags += platform
        }
        return tags.toList().take(6)
    }

    private fun pickCleanTitle(title: String, desc: String, ocr: String, creator: String): String {
        val t = title.trim()
        if (t.isNotBlank() && !t.endsWith("on Instagram", ignoreCase = true) && !t.startsWith("http")) {
            return t.take(120)
        }
        val firstDesc = desc.lineSequence()
            .map { it.replace(hashtagRegex, "").trim() }
            .firstOrNull { it.length >= 6 && !it.lowercase().startsWith("follow") && !it.startsWith("http") }
        if (!firstDesc.isNullOrBlank()) return firstDesc.take(100)
        val firstOcr = ocr.lineSequence().map { it.trim() }.firstOrNull { it.length >= 5 }
        if (!firstOcr.isNullOrBlank()) return firstOcr.take(100)
        return if (creator.isNotBlank()) "Saved from @$creator" else t.ifBlank { "Saved Idea" }
    }

    private fun buildSummary(
        title: String,
        desc: String,
        transcript: String,
        ocr: String,
        items: List<IdeaItemDraft>,
    ): String {
        val base = desc.ifBlank { transcript }.ifBlank { ocr }
            .replace(hashtagRegex, "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (base.length >= 24) {
            val clipped = base.take(220)
            return if (base.length > 220) "$clipped..." else clipped
        }
        if (items.isNotEmpty()) {
            return "$title — ${items.size} key point(s) saved offline on your phone."
        }
        return title
    }
}
