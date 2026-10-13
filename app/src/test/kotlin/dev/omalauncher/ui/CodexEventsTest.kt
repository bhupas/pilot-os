package dev.omalauncher.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodexEventsTest {
    private fun event(line: String) = codexEvent(JSONObject(line))

    @Test fun startsAndEndsATurn() {
        assertEquals(CodexEvent.Started("01a1"), event("""{"type":"thread.started","thread_id":"01a1"}"""))
        assertEquals(CodexEvent.Done(1200), event("""{"type":"turn.completed","usage":{"input_tokens":1000,"cached_input_tokens":200,"output_tokens":50}}"""))
        assertEquals(CodexEvent.Failed("401 Unauthorized"), event("""{"type":"turn.failed","error":{"message":"401 Unauthorized"}}"""))
    }

    @Test fun readsRepliesAndSteps() {
        assertEquals(CodexEvent.Reply("Done."), event("""{"type":"item.completed","item":{"id":"item_3","type":"agent_message","text":"Done."}}"""))
        assertEquals(
            CodexEvent.Step("item_1", "running ls -la", running = true),
            event("""{"type":"item.started","item":{"id":"item_1","type":"command_execution","command":"bash -lc 'ls -la'","status":"in_progress"}}"""),
        )
        assertEquals(
            CodexEvent.Step("item_1", "ran ls -la", running = false, failed = true),
            event("""{"type":"item.completed","item":{"id":"item_1","type":"command_execution","command":"bash -lc 'ls -la'","exit_code":2}}"""),
        )
        assertEquals(
            CodexEvent.Step("item_2", "edited notes.md", running = false),
            event("""{"type":"item.completed","item":{"id":"item_2","type":"file_change","changes":[{"path":"/root/notes.md","kind":"update"}]}}"""),
        )
    }

    @Test fun skipsWhatThereIsNothingToShowFor() {
        assertNull(event("""{"type":"turn.started"}"""))
        assertNull(event("""{"type":"error","message":"Reconnecting... 2/5"}"""))
        assertNull(event("""{"type":"item.completed","item":{"id":"item_0","type":"reasoning","text":"**Thinking**"}}"""))
        assertNull(event("""{"type":"item.started","item":{"id":"item_4","type":"agent_message","text":""}}"""))
    }
}
