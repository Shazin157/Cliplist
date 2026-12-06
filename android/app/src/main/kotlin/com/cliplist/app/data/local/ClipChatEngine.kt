package com.cliplist.app.data.local

import com.cliplist.app.data.SourceDetail
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

data class ChatSourceCitation(
    val localId: Long,
    val title: String,
    val platform: String,
    val contentType: String,
    val category: String,
    val url: String,
)

data class ChatTurn(
    val isUser: Boolean,
    val text: String,
)

data class ClipChatAnswer(
    val reply: String,
    val citedSources: List<ChatSourceCitation>,
    val usedBrainLabel: String,
    val isFallbackMode: Boolean,
)

/**
 * Grounded on-device RAG engine that selects relevant saved videos/Reels/Shorts
 * from [SourceDetail] records and answers user questions using the active onboard LLM,
 * falling back gracefully to deterministic search summarization if no SLM is active.
 */
class ClipChatEngine {

    private val stopWords = setOf(
        "the", "and", "for", "with", "that", "this", "from", "have", "what", "which",
        "where", "when", "who", "how", "about", "into", "your", "are", "was", "were",
        "did", "does", "can", "could", "would", "should", "all", "any", "list", "show",
        "tell", "give", "find", "saved", "save", "clip", "clips", "video", "videos",
        "please", "me", "my", "you", "they", "them", "our", "in", "on", "to", "of", "a", "an", "is",
    )

    suspend fun answerQuestion(
        query: String,
        allClips: List<SourceDetail>,
        recentTurns: List<ChatTurn>,
        brainProvider: LocalBrainProvider?,
    ): ClipChatAnswer {
        val cleanQuery = query.trim()
        if (allClips.isEmpty()) {
            return ClipChatAnswer(
                reply = "You have not saved any Reels, Shorts, or links yet. Share a video into ClipList first, then ask me anything about your saved library.",
                citedSources = emptyList(),
                usedBrainLabel = friendlyBrainName(brainProvider?.label),
                isFallbackMode = brainProvider == null,
            )
        }

        val relevant = selectRelevantClips(cleanQuery, allClips, maxClips = 3)
        val citations = relevant.map { it.toCitation() }

        if (brainProvider != null) {
            val systemPrompt =
                "You are ClipList AI. Answer concisely in 2-5 bullet points using ONLY the saved clips below. Cite clip titles and saved links directly. Never invent facts."
            val userPrompt = buildPromptWithContext(cleanQuery, allClips, relevant, recentTurns)
            val llmReply = runCatching { brainProvider.generateReply(systemPrompt, userPrompt) }.getOrNull()?.trim()
            if (!llmReply.isNullOrBlank()) {
                return ClipChatAnswer(
                    reply = llmReply,
                    citedSources = citations,
                    usedBrainLabel = friendlyBrainName(brainProvider.label),
                    isFallbackMode = false,
                )
            }
        }

        val fallbackReply = buildDeterministicAnswer(cleanQuery, allClips, relevant, brainProvider?.lastError)
        return ClipChatAnswer(
            reply = fallbackReply,
            citedSources = citations,
            usedBrainLabel = "Smart Search",
            isFallbackMode = true,
        )
    }

    /**
     * Streams live partial answers when the active [LocalBrainProvider] supports token streaming,
     * falling back cleanly to one-shot generation or deterministic Smart Search.
     */
    fun streamAnswer(
        query: String,
        allClips: List<SourceDetail>,
        recentTurns: List<ChatTurn>,
        brainProvider: LocalBrainProvider?,
    ): Flow<ClipChatAnswer> = flow {
        val cleanQuery = query.trim()
        if (allClips.isEmpty()) {
            emit(
                ClipChatAnswer(
                    reply = "You have not saved any Reels, Shorts, or links yet. Share a video into ClipList first, then ask me anything about your saved library.",
                    citedSources = emptyList(),
                    usedBrainLabel = friendlyBrainName(brainProvider?.label),
                    isFallbackMode = brainProvider == null,
                ),
            )
            return@flow
        }

        val relevant = selectRelevantClips(cleanQuery, allClips, maxClips = 3)
        val citations = relevant.map { it.toCitation() }
        val systemPrompt =
            "You are ClipList AI. Answer concisely in 2-5 bullet points using ONLY the saved clips below. Cite clip titles and saved links directly. Never invent facts."
        val userPrompt = buildPromptWithContext(cleanQuery, allClips, relevant, recentTurns)

        val stream = brainProvider?.generateReplyStream(systemPrompt, userPrompt)
        if (stream != null) {
            var emittedAny = false
            val friendly = friendlyBrainName(brainProvider.label)
            runCatching {
                stream.collect { partial ->
                    if (partial.isNotBlank()) {
                        emittedAny = true
                        emit(
                            ClipChatAnswer(
                                reply = partial,
                                citedSources = citations,
                                usedBrainLabel = friendly,
                                isFallbackMode = false,
                            ),
                        )
                    }
                }
            }
            if (emittedAny) return@flow
        }

        emit(answerQuestion(cleanQuery, allClips, recentTurns, brainProvider))
    }

    fun selectRelevantClips(
        query: String,
        allClips: List<SourceDetail>,
        maxClips: Int = 5,
    ): List<SourceDetail> {
        if (allClips.isEmpty()) return emptyList()
        val ready = allClips.filter { it.status == "completed" || it.title.isNotBlank() || it.summary.isNotBlank() }
            .ifEmpty { allClips }

        val qLower = query.lowercase()
        val keywords = tokenizeQuery(qLower)
        val wantsOverview = keywords.isEmpty() ||
            qLower.contains("summarize") ||
            qLower.contains("overview") ||
            qLower.contains("everything") ||
            qLower.contains("what did i save") ||
            qLower.contains("all my") ||
            qLower.contains("recent")

        val scored = ready.mapIndexed { idx, clip ->
            val score = scoreClip(clip, qLower, keywords, recencyBoost = (ready.size - idx) * 0.25)
            clip to score
        }

        val matched = scored
            .filter { it.second > 1.0 }
            .sortedByDescending { it.second }
            .map { it.first }

        if (matched.isNotEmpty() && !wantsOverview) {
            return matched.take(maxClips)
        }

        // Broad overview or blended top matches + diverse recent clips
        val chosen = linkedSetOf<SourceDetail>()
        matched.take(maxClips).forEach { chosen += it }
        if (chosen.size < maxClips) {
            // Ensure category diversity first so broad questions see across folders
            val byCategory = ready.groupBy { it.category }
            for ((_, group) in byCategory) {
                if (chosen.size >= maxClips) break
                chosen += group.first()
            }
        }
        for (clip in ready) {
            if (chosen.size >= maxClips) break
            chosen += clip
        }
        return chosen.toList()
    }

    fun buildPromptWithContext(
        query: String,
        allClips: List<SourceDetail>,
        selectedClips: List<SourceDetail>,
        recentTurns: List<ChatTurn>,
    ): String {
        val sb = StringBuilder()
        val catCounts = allClips.groupingBy { it.category.ifBlank { "Other" } }.eachCount()
        val catSummary = catCounts.entries
            .sortedByDescending { it.value }
            .take(5)
            .joinToString(", ") { "${it.key}: ${it.value}" }
        sb.appendLine("LIBRARY: ${allClips.size} saved ($catSummary)")
        sb.appendLine("MATCHED CLIPS:")

        var contextBudget = 1100
        selectedClips.forEachIndexed { idx, clip ->
            val block = formatClipBlock(idx + 1, clip)
            if (contextBudget > 160 || idx == 0) {
                val trimmed = block.take(contextBudget.coerceAtLeast(260))
                sb.appendLine(trimmed)
                sb.appendLine()
                contextBudget -= trimmed.length
            }
        }

        val history = recentTurns.takeLast(2)
        if (history.isNotEmpty()) {
            sb.appendLine("CHAT:")
            history.forEach { turn ->
                val who = if (turn.isUser) "U" else "A"
                sb.appendLine("$who: ${turn.text.take(140)}")
            }
        }

        sb.appendLine("Q: $query")
        sb.append("A:")
        return sb.toString()
    }

    private fun formatClipBlock(index: Int, clip: SourceDetail): String {
        val title = clip.title.ifBlank { clip.url.ifBlank { "Saved Clip #${clip.localId}" } }
        val kind = buildString {
            append(clip.platform.ifBlank { "link" })
            if (clip.contentType.isNotBlank()) append("/${clip.contentType}")
            if (clip.category.isNotBlank()) append(", ${clip.category}")
        }
        val sb = StringBuilder()
        sb.append("[Clip #$index] $title ($kind)")
        if (clip.creator.isNotBlank()) sb.append(" by ${clip.creator}")
        sb.appendLine()
        if (clip.summary.isNotBlank()) {
            sb.appendLine("Summary: ${clip.summary.trim().take(280)}")
        }
        if (clip.items.isNotEmpty()) {
            val itemText = clip.items.take(8).joinToString("; ") { item ->
                if (item.details.isNotBlank()) "${item.title} (${item.details.take(80)})" else item.title
            }
            sb.appendLine("Key Points: ${itemText.take(420)}")
        }
        if (clip.links.isNotEmpty()) {
            val linkText = clip.links.take(5).joinToString(", ") {
                if (it.label.isNotBlank()) "${it.label}: ${it.url}" else it.url
            }
            sb.appendLine("Links: ${linkText.take(260)}")
        }
        if (clip.userNotes.isNotBlank()) {
            sb.appendLine("Notes: ${clip.userNotes.trim().take(160)}")
        }
        val speechOrCap = clip.rawTranscript.ifBlank { clip.rawCaption }.trim()
        if (speechOrCap.isNotBlank()) {
            sb.appendLine("Excerpt: ${speechOrCap.replace(Regex("""\s+"""), " ").take(260)}")
        }
        return sb.toString().trim()
    }

    private fun scoreClip(
        clip: SourceDetail,
        qLower: String,
        keywords: List<String>,
        recencyBoost: Double,
    ): Double {
        var score = recencyBoost.coerceAtMost(3.0)
        val title = clip.title.lowercase()
        val summary = clip.summary.lowercase()
        val category = clip.category.lowercase()
        val platform = clip.platform.lowercase()
        val type = clip.contentType.lowercase()
        val creator = clip.creator.lowercase()
        val tags = clip.tags.joinToString(" ").lowercase()
        val items = clip.items.joinToString(" ") { "${it.title} ${it.details} ${it.groupName} ${it.url}" }.lowercase()
        val links = clip.links.joinToString(" ") { "${it.label} ${it.url}" }.lowercase()
        val notes = clip.userNotes.lowercase()
        val transcript = "${clip.rawCaption} ${clip.rawTranscript}".lowercase()

        if (qLower.contains("reel") && (type == "reel" || platform == "instagram")) score += 4.0
        if (qLower.contains("short") && (type == "short" || platform == "youtube")) score += 4.0
        if ((qLower.contains("link") || qLower.contains("website") || qLower.contains("url")) && clip.links.isNotEmpty()) {
            score += 4.5
        }

        if (qLower.length >= 4 && (title.contains(qLower) || summary.contains(qLower) || items.contains(qLower))) {
            score += 8.0
        }

        for (kw in keywords) {
            if (title.contains(kw)) score += 6.0
            if (category.contains(kw)) score += 4.5
            if (tags.contains(kw)) score += 4.5
            if (items.contains(kw)) score += 4.0
            if (summary.contains(kw)) score += 3.5
            if (links.contains(kw)) score += 3.0
            if (notes.contains(kw)) score += 3.0
            if (creator.contains(kw) || platform.contains(kw)) score += 2.5
            if (transcript.contains(kw)) score += 2.0
        }
        return score
    }

    private fun tokenizeQuery(qLower: String): List<String> =
        Regex("""[a-z0-9]{2,}""")
            .findAll(qLower)
            .map { it.value }
            .filterNot { it in stopWords }
            .distinct()
            .toList()

    private fun buildDeterministicAnswer(
        query: String,
        allClips: List<SourceDetail>,
        relevant: List<SourceDetail>,
        llmError: String?,
    ): String {
        val sb = StringBuilder()
        val qLower = query.lowercase()
        if (qLower.contains("link") || qLower.contains("website") || qLower.contains("url")) {
            val allLinks = allClips.flatMap { clip ->
                clip.links.map { link -> "${link.label.ifBlank { link.url }} — ${link.url} (from ${clip.title.ifBlank { "Clip #${clip.localId}" }})" }
            }.distinct()
            if (allLinks.isNotEmpty()) {
                sb.appendLine("Here are the links saved across your ${allClips.size} clips:")
                allLinks.take(12).forEach { sb.appendLine("• $it") }
            } else {
                sb.appendLine("No external links were extracted in those clips yet.")
            }
        } else {
            sb.appendLine("Found ${relevant.size} matching clip(s) out of ${allClips.size} saved:")
            relevant.forEach { clip ->
                val title = clip.title.ifBlank { "Saved Clip #${clip.localId}" }
                sb.appendLine()
                sb.appendLine("• $title (${clip.category.ifBlank { clip.platform }})")
                if (clip.summary.isNotBlank()) {
                    sb.appendLine("  ${clip.summary.take(180)}")
                }
                clip.items.take(4).forEach { item ->
                    val line = if (item.details.isNotBlank()) "${item.title}: ${item.details.take(80)}" else item.title
                    sb.appendLine("  - $line")
                }
            }
        }
        sb.appendLine()
        val reason = if (!llmError.isNullOrBlank()) {
            "On-device LLM fallback ($llmError). You can check Offline AI models in Settings."
        } else {
            "Tip: Select Qwen 3 (1.7B) or Gemma 4 (E2B) in Settings for full conversational answers."
        }
        sb.append(reason)
        return sb.toString().trim()
    }

    private fun SourceDetail.toCitation(): ChatSourceCitation = ChatSourceCitation(
        localId = localId,
        title = title.ifBlank { url.ifBlank { "Clip #$localId" } },
        platform = platform,
        contentType = contentType,
        category = category,
        url = url,
    )

    companion object {
        fun friendlyBrainName(rawLabel: String?): String {
            val lower = rawLabel.orEmpty().lowercase()
            return when {
                lower.contains("gemma4") -> "Gemma 4 E2B"
                lower.contains("qwen3") -> "Qwen 3 1.7B"
                lower.contains("gemini-nano") -> "Gemini Nano"
                rawLabel.isNullOrBlank() -> "Smart Search"
                else -> rawLabel
            }
        }
    }
}
