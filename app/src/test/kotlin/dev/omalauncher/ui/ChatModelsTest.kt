package dev.omalauncher.ui

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatModelsTest {
    @Test fun claudeCodeListsItsModelsInTheHandshake() {
        val models =
            claudeModels(
                JSONArray(
                    """[{"value":"default","displayName":"Default (recommended)","description":"Opus · everyday","supportedEffortLevels":["low","high"]},
                       {"value":"haiku","displayName":"Haiku","description":"Fastest"},{"value":""}]""",
                ),
            )
        assertEquals(listOf("default", "haiku"), models.map { it.id })
        assertEquals(listOf("low", "high"), models[0].efforts)
        assertTrue(models[1].efforts.isEmpty())
    }

    @Test fun codexListsWhatItsPickerShowsInOrder() {
        // What `codex debug models` prints, after whatever comes before the JSON.
        val out =
            """note: something first
            {"models":[{"slug":"b","display_name":"B","description":"","visibility":"list","priority":2,"supported_reasoning_levels":[{"effort":"low"}]},
                       {"slug":"hidden","display_name":"H","visibility":"hide","priority":0},
                       {"slug":"a","display_name":"A","description":"Best","visibility":"list","priority":1,"supported_reasoning_levels":[]}]}"""
        val models = codexModels(out)
        assertEquals(listOf("a", "b"), models.map { it.id })
        assertEquals(listOf("low"), models[1].efforts)
        assertTrue(codexModels("not json").isEmpty())
    }

    @Test fun freeModelsAreThoseThatCostNothing() {
        val catalog = """{"opencode":{"models":{"big-pickle":{"cost":{"input":0,"output":0}},"pro":{"cost":{"input":1.5,"output":6}}}},"groq":{"models":{"x":{}}}}"""
        assertEquals(setOf("opencode/big-pickle"), freeModels(catalog, listOf("opencode/big-pickle", "opencode/pro", "groq/x", "nope/y")))
    }

    @Test fun aModelThatRanOutGivesWayToTheNextFreeOne() {
        val models = listOf(ChatModel("a", "A", "", emptyList(), free = true), ChatModel("paid", "P", "", emptyList()), ChatModel("b", "B", "", emptyList(), free = true), ChatModel("c", "C", "", emptyList(), free = true))
        assertEquals("b", nextFreeModel("429 Too Many Requests: rate limit exceeded", "a", models, emptySet())?.id)
        assertEquals("c", nextFreeModel("Insufficient balance, add credits", "a", models, setOf("b"))?.id)
        // Anything else is an ordinary error; and with every free one used up, there's nowhere to go.
        assertEquals(null, nextFreeModel("connection reset", "a", models, emptySet()))
        assertEquals(null, nextFreeModel("quota exceeded", "a", models, setOf("b", "c")))
    }
}
