package com.cliplist.app.ui.main

import com.cliplist.app.data.ExtractedLink
import com.cliplist.app.data.IdeaItem
import com.cliplist.app.data.SourceDetail
import com.cliplist.app.data.local.ClipChatEngine
import com.cliplist.app.data.local.ExtractedContent
import com.cliplist.app.data.local.LocalBrainProvider
import com.cliplist.app.data.local.OnDeviceAiExtractor
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScreenViewModelTest {
    @Test
    fun smartRuleParser_extractsListItemsAndLinks() = runTest {
        val extractor = OnDeviceAiExtractor()
        val content = ExtractedContent(
            platform = "instagram",
            contentType = "reel",
            title = "DevOps Cheat Sheet",
            creator = "devops_dev",
            description = "Check roadmap.sh/devops\n1. git init - Initialize local repo\n2. Amazon EC2 - Virtual cloud servers",
        )
        val result = extractor.extract(
            content = content,
            ocrText = "3. Docker - Containerize apps",
            userNotes = "",
            sourceUrl = "https://www.instagram.com/reel/abc123/",
            brainProvider = null,
        )
        assertEquals("Tools & Apps", result.category)
        assertTrue(result.isList)
        assertEquals(3, result.items.size)
        assertEquals("git init", result.items[0].title)
        assertEquals("Initialize local repo", result.items[0].details)
        assertTrue(result.links.any { it.url == "https://roadmap.sh/devops" })
    }

    @Test
    fun llmJsonParser_cleansFencesAndMergesLinks() = runTest {
        val extractor = OnDeviceAiExtractor()
        val fakeBrain = object : LocalBrainProvider {
            override val label: String = "phone:qwen_compact"
            override suspend fun generateStructuredJson(prompt: String): String {
                return """
                    <think>Wait let me organize {ramen} spots first.</think>
                    ```json
                    {
                      "title": "Tokyo Ramen Spots",
                      "summary": "Top ramen shops in Tokyo.",
                      "category": "Food & Recipes",
                      "is_list": true,
                      "tags": ["#tokyo", "ramen"],
                      "links": [{"label": "Maps", "url": "maps.google.com"}],
                      "items": [
                        {"title": "Fuunji", "details": "Shinjuku tsukemen", "item_type": "place", "group_name": "Shinjuku"}
                      ]
                    }
                    ```
                """.trimIndent()
            }
        }
        val content = ExtractedContent(
            platform = "youtube",
            contentType = "short",
            title = "Tokyo Ramen",
            description = "Visit maps.google.com and tabelog.com",
        )
        val result = extractor.extract(
            content = content,
            ocrText = "",
            userNotes = "",
            sourceUrl = "https://www.youtube.com/shorts/xyz",
            brainProvider = fakeBrain,
        )
        assertEquals("phone:qwen_compact", result.providerLabel)
        assertEquals("Food & Recipes", result.category)
        assertEquals("Fuunji", result.items.first().title)
        assertTrue(result.links.any { it.url == "https://maps.google.com" })
        assertTrue(result.links.any { it.url == "https://tabelog.com" })
    }

    @Test
    fun clipChatEngine_ranksRelevantClipsAndCallsOnboardLlm() = runTest {
        val clips = listOf(
            SourceDetail(
                id = 1L,
                localId = 1L,
                url = "https://youtube.com/shorts/ramen1",
                normalizedUrl = "https://youtube.com/shorts/ramen1",
                platform = "youtube",
                contentType = "short",
                title = "Tokyo Ramen Guide",
                summary = "Three must-visit ramen bowls in Shinjuku.",
                category = "Food & Recipes",
                status = "completed",
                links = listOf(ExtractedLink(label = "Maps", url = "https://maps.google.com")),
                items = listOf(IdeaItem(id = 10L, sourceId = 1L, title = "Fuunji", details = "Dipping tsukemen near Shinjuku Station")),
            ),
            SourceDetail(
                id = 2L,
                localId = 2L,
                url = "https://instagram.com/reel/aitools1",
                normalizedUrl = "https://instagram.com/reel/aitools1",
                platform = "instagram",
                contentType = "reel",
                title = "Best AI Coding Tools",
                summary = "Developer tools shared on Reels.",
                category = "Tools & Apps",
                status = "completed",
                links = listOf(ExtractedLink(label = "Cursor", url = "https://cursor.com")),
                items = listOf(IdeaItem(id = 11L, sourceId = 2L, title = "Cursor IDE", details = "AI code editor")),
            ),
        )
        var capturedPrompt = ""
        val fakeBrain = object : LocalBrainProvider {
            override val label: String = "phone:qwen3"
            override suspend fun generateStructuredJson(prompt: String): String? = null
            override suspend fun generateReply(systemPrompt: String, userPrompt: String): String {
                capturedPrompt = userPrompt
                return "You saved Best AI Coding Tools featuring Cursor IDE (https://cursor.com)."
            }
        }
        val engine = ClipChatEngine()
        val answer = engine.answerQuestion(
            query = "Which coding tools did I save on Reels?",
            allClips = clips,
            recentTurns = emptyList(),
            brainProvider = fakeBrain,
        )
        assertEquals("Qwen 3 1.7B", answer.usedBrainLabel)
        assertTrue(answer.reply.contains("Cursor IDE"))
        assertEquals(2L, answer.citedSources.first().localId)
        assertTrue(capturedPrompt.contains("Best AI Coding Tools"))
        assertTrue(!answer.isFallbackMode)
    }

    @Test
    fun clipChatEngine_fallsBackCleanlyWithoutLlmModel() = runTest {
        val clips = listOf(
            SourceDetail(
                id = 5L,
                localId = 5L,
                url = "https://instagram.com/reel/kyoto1",
                normalizedUrl = "https://instagram.com/reel/kyoto1",
                platform = "instagram",
                contentType = "reel",
                title = "Kyoto Matcha Cafes",
                summary = "Top matcha spots in Gion.",
                category = "Food & Recipes",
                status = "completed",
                items = listOf(IdeaItem(id = 12L, sourceId = 5L, title = "Tsujiri", details = "Matcha parfait in Gion")),
            ),
        )
        val engine = ClipChatEngine()
        val answer = engine.answerQuestion(
            query = "Where should I get matcha?",
            allClips = clips,
            recentTurns = emptyList(),
            brainProvider = null,
        )
        assertEquals("Smart Search", answer.usedBrainLabel)
        assertTrue(answer.isFallbackMode)
        assertTrue(answer.reply.contains("Kyoto Matcha Cafes"))
        assertEquals(5L, answer.citedSources.first().localId)
    }

    @Test
    fun clipChatEngine_streamsIncrementalLlmChunks() = runTest {
        val clips = listOf(
            SourceDetail(
                id = 9L,
                localId = 9L,
                url = "https://youtube.com/shorts/fast1",
                normalizedUrl = "https://youtube.com/shorts/fast1",
                platform = "youtube",
                contentType = "short",
                title = "Fast Local AI Tips",
                summary = "Use GPU delegate and token streaming.",
                category = "Tools & Apps",
                status = "completed",
            ),
        )
        val streamingBrain = object : LocalBrainProvider {
            override val label: String = "phone:gemma4"
            override suspend fun generateStructuredJson(prompt: String): String? = null
            override fun generateReplyStream(systemPrompt: String, userPrompt: String) =
                flowOf("Use GPU delegate ", "Use GPU delegate and token streaming.")
        }
        val chunks = ClipChatEngine().streamAnswer(
            query = "How to speed up local AI?",
            allClips = clips,
            recentTurns = emptyList(),
            brainProvider = streamingBrain,
        ).toList()

        assertEquals(2, chunks.size)
        assertEquals("Gemma 4 E2B", chunks.last().usedBrainLabel)
        assertTrue(chunks.last().reply.contains("token streaming"))
        assertEquals(9L, chunks.last().citedSources.first().localId)
    }

    @Test
    fun clipChatEngine_coversAllSavedClipsWithoutDroppingOlderOnes() = runTest {
        val clips = (1L..8L).map { idx ->
            SourceDetail(
                id = idx,
                localId = idx,
                url = "https://instagram.com/reel/clip$idx",
                normalizedUrl = "https://instagram.com/reel/clip$idx",
                platform = "instagram",
                contentType = "reel",
                title = "Saved Reel Topic $idx",
                summary = "A detailed guide about topic number $idx with long notes ".repeat(4),
                category = when (idx % 3L) {
                    0L -> "Tools & Apps"
                    1L -> "Food & Recipes"
                    else -> "Places & Travel"
                },
                status = "completed",
                items = listOf(IdeaItem(id = idx * 10, sourceId = idx, title = "Point $idx", details = "Useful detail $idx")),
            )
        }
        val engine = ClipChatEngine()
        val selected = engine.selectRelevantClips("Summarize everything I saved", clips, maxClips = 8)
        assertEquals(8, selected.size)

        val prompt = engine.buildPromptWithContext("Summarize everything I saved", clips, selected, emptyList())
        assertTrue(prompt.contains("FULL LIBRARY INDEX"))
        for (idx in 1L..8L) {
            assertTrue("Missing index entry for clip $idx", prompt.contains("Saved Reel Topic $idx"))
            assertTrue("Missing detailed clip block $idx", prompt.contains("[Clip #$idx]"))
        }

        // Verify plural query ("tools") matches category/items across all matching clips
        val toolMatches = engine.selectRelevantClips("What tools did I save?", clips, maxClips = 8)
        assertTrue(toolMatches.any { it.localId == 3L })
        assertTrue(toolMatches.any { it.localId == 6L })
    }
}
