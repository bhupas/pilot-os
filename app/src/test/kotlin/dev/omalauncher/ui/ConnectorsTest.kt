package dev.omalauncher.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ConnectorsTest {
    @Test fun theUsersListAddsAndTakesOut() {
        val one = withShared(null, "notion", "https://mcp.notion.com/mcp")
        assertEquals(mapOf("notion" to "https://mcp.notion.com/mcp"), sharedConnectors(one))
        assertEquals(emptyMap<String, String>(), sharedConnectors(withShared(one, "notion", null)))
        assertEquals(emptyMap<String, String>(), sharedConnectors("not json"))
    }

    @Test fun openCodeGetsARemoteServerAndKeepsTheRest() {
        val config = opencodeWith("""{"model":"opencode/big-pickle"}""", "notion", "https://mcp.notion.com/mcp")
        val o = JSONObject(config)
        assertEquals("opencode/big-pickle", o.getString("model"))
        assertEquals("remote", o.getJSONObject("mcp").getJSONObject("notion").getString("type"))
        assertFalse(JSONObject(opencodeWith(config, "notion", null)).getJSONObject("mcp").has("notion"))
    }

    @Test fun codexGetsItsTableAndKeepsTheRest() {
        val before = "model = \"gpt-5\"\n\n[mcp_servers.notion]\nurl = \"https://old\"\n\n[mcp_servers.notion.env]\nA = \"1\"\n\n[profiles.x]\nmodel = \"o3\"\n"
        val after = codexWith(before, "notion", "https://mcp.notion.com/mcp")
        assertEquals("model = \"gpt-5\"\n\n[profiles.x]\nmodel = \"o3\"\n\n[mcp_servers.notion]\nurl = \"https://mcp.notion.com/mcp\"\n", after)
        assertEquals("model = \"gpt-5\"\n\n[profiles.x]\nmodel = \"o3\"\n", codexWith(after, "notion", null))
        assertEquals("[mcp_servers.linear]\nurl = \"https://mcp.linear.app/mcp\"\n", codexWith(null, "linear", "https://mcp.linear.app/mcp"))
    }

    @Test fun statusesComeFromEachAgentsList() {
        val codex = codexConnectors("""[{"name":"notion","enabled":true,"auth_status":"not_logged_in"},{"name":"x","enabled":false},{"name":"y","enabled":true,"auth_status":"o_auth"}]""")
        assertEquals(listOf("needs-auth", "disabled", "connected"), codex.map { it.status })
        val opencode = opencodeConnectors("┌  MCP Servers\n│\n●  \u001B[32m✓\u001B[0m notion \u001B[2mconnected\n●  ⚠ linear needs authentication\n", listOf("notion", "linear", "gone"))
        assertEquals(listOf("connected", "needs-auth", "pending"), opencode.map { it.status })
    }
}
