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
}
