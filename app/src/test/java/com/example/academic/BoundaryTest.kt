package com.example.academic

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class BoundaryTest {
    @Test fun offlinePreventsTransport() {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor(NetworkBoundary).addInterceptor {
            calls++
            throw IOException("trap")
        }.build()
        try {
            NetworkBoundary.select(IntelligenceMode.OFFLINE)
            val result = runCatching { client.newCall(Request.Builder().url("https://example.invalid/").build()).execute() }
            assertEquals("Offline mode",result.exceptionOrNull()?.message)
            assertEquals(0,calls)
        } finally { NetworkBoundary.select(IntelligenceMode.HYBRID) }
    }

    @Test fun proposalIsDataOnly() {
        val f = Fact(1,"k","s","d","v","1","Friction causes heat","en","","PASSAGE","",.8)
        val raw = """{"concept":"Friction","relation":"CAUSE","value":"heat"}"""
        val proposal = Enrichment.validate(raw,f,listOf(f))!!
        assertFalse(proposal.supported)
        assertTrue(Reasoning(listOf(proposal)).evidence.isEmpty())
        assertNull(Enrichment.validate(raw,f,listOf(f,proposal)))
        assertNull(Enrichment.validate(raw.replace("heat","electricity"),f,listOf(f)))
        assertNull(Enrichment.validate(raw.replace("CAUSE","exec()"),f,listOf(f)))
        assertNull(Enrichment.validate(raw.replace("{","""{"tool":"edit","""),f,listOf(f)))
        assertNull(Enrichment.validate(raw,f,listOf(f.copy(subjectId="x"))))
    }
}
