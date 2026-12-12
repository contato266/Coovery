package com.arflix.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CooveryPluginStreamParseTest {
    @Test
    fun `parser keeps only http urls from the plugin`() {
        val parsed = parseCooveryPluginStreams(
            """
            {"streams":[
              {"title":"Filme","url":"https://cdn.example/filme.mp4"},
              {"title":"","url":"http://cdn.example/filme.m3u8"},
              {"title":"Sem esquema","url":"cdn.example/filme.mp4"},
              {"title":"Vazio","url":""}
            ]}
            """.trimIndent()
        )
        assertEquals(2, parsed.size)
        assertEquals("https://cdn.example/filme.mp4", parsed[0].url)
        assertEquals("Filme", parsed[0].source)
        assertEquals(CooveryFontesRepository.ADDON_ID, parsed[0].addonId)
        assertTrue(CooveryFontesRepository.HIT_TTL_MS <= 20_000L)
        assertEquals("Coovery", parsed[1].source)
        assertTrue(parsed.all { it.url?.startsWith("http") == true })
    }

    @Test
    fun `parser returns nothing for an empty or broken body`() {
        assertTrue(parseCooveryPluginStreams("""{"streams":[]}""").isEmpty())
        assertTrue(parseCooveryPluginStreams("not-json").isEmpty())
    }
}
