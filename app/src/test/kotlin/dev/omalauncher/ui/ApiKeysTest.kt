package dev.omalauncher.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ApiKeysTest {
    @Test fun providersComeFromOpenCodesCatalogByName() {
        val catalog = """{"groq":{"id":"groq","name":"Groq","doc":"https://console.groq.com/docs"},"anthropic":{"id":"anthropic","name":"Anthropic","models":{}},"x":{"name":"no id"}}"""
        assertEquals(listOf("Anthropic", "Groq"), providerCatalog(catalog).map { it.name })
        assertEquals(emptyList<Provider>(), providerCatalog("not json"))
    }

    @Test fun aKeyIsSetOrTakenOutLeavingTheOthers() {
        val one = withKey(null, "groq", "gsk_1")
        assertEquals("""{"type":"api","key":"gsk_1"}""", JSONObject(one).getJSONObject("groq").toString())
        val two = withKey(one, "anthropic", "sk-2")
        assertEquals(setOf("groq", "anthropic"), keyed(two))
        assertEquals(setOf("anthropic"), keyed(withKey(two, "groq", null)))
    }
}
