package dev.omalauncher.ui

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AcpEventsTest {
    @Test fun modelsComeFromTheSessionsModelChoice() {
        val options =
            JSONArray(
                """[{"id":"model","type":"select","options":[{"value":"opencode/big-pickle","name":"OpenCode/Big Pickle"},{"value":"x/y","name":""}]},
                    {"id":"mode","options":[{"value":"build","name":"build"}]}]""",
            )
        assertEquals(listOf("opencode/big-pickle" to "OpenCode/Big Pickle", "x/y" to "x/y"), acpModels(options).map { it.id to it.name })
        assertEquals(emptyList<ChatModel>(), acpModels(null))
    }

    @Test fun toolCallsBecomeStepsOnceTheirCommandIsKnown() {
        val tools = HashMap<String, Pair<String, String>>()
        // As OpenCode sends them: first the bare tool, then its command, running, then done.
        assertNull(acpStep(JSONObject("""{"toolCallId":"t1","title":"bash","kind":"execute","status":"pending","rawInput":{"cwd":"/root"}}"""), tools))
        assertEquals(
            CodexEvent.Step("t1", "running android timer 3m", running = true),
            acpStep(JSONObject("""{"toolCallId":"t1","title":"android timer 3m","kind":"execute","status":"in_progress","rawInput":{"command":"android timer 3m"}}"""), tools),
        )
        // The last update leaves the command out: it's remembered.
        assertEquals(CodexEvent.Step("t1", "ran android timer 3m", running = false), acpStep(JSONObject("""{"toolCallId":"t1","status":"completed"}"""), tools))
        assertEquals(CodexEvent.Step("t2", "read SKILL.md", running = false, failed = true), acpStep(JSONObject("""{"toolCallId":"t2","title":"root/.claude/skills/pilot-os/SKILL.md","kind":"read","status":"failed"}"""), tools))
        assertNull(acpStep(JSONObject("""{"toolCallId":"t3","title":"read","kind":"read","status":"pending"}"""), tools))
        assertEquals("timer started", acpStep(JSONObject("""{"toolCallId":"t1","status":"completed","rawOutput":{"output":"timer started"}}"""), tools)?.output)
    }

    @Test fun permissionIsAllowedOnceEachTime() {
        val params = JSONObject("""{"options":[{"optionId":"a","kind":"allow_always"},{"optionId":"o","kind":"allow_once"},{"optionId":"r","kind":"reject_once"}]}""")
        assertEquals("o", acpAllow(params))
        assertNull(acpAllow(JSONObject("""{"options":[{"optionId":"r","kind":"reject_once"}]}""")))
    }
}
