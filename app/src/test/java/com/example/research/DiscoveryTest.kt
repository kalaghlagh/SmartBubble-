package com.example.research

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class DiscoveryTest {
    private val alex = """{"results":[{"id":"https://openalex.org/W1","title":"بحث Study","doi":"https://doi.org/10.1234/ABC","publication_year":2024,"authorships":[{"author":{"display_name":"Ada B"}}],"abstract_inverted_index":{"two":[1],"one":[0]},"open_access":{"is_oa":true}}]}"""
    private val s2 = """{"data":[{"paperId":"x","title":"بحث Study","externalIds":{"DOI":"10.1234/abc"},"authors":[{"name":"Ada B"}],"year":2024}]}"""
    @Test fun normalization() = runBlocking {
        val d = Discovery { url, headers ->
            if (url.host.contains("openalex")) {
                assertEquals("oa", url.queryParameter("api_key"))
                alex
            } else {
                assertEquals("ss", headers["x-api-key"])
                s2
            }
        }
        val p = d.search(Search("بحث", oa = true), "oa", "ss").papers.single()
        assertEquals("one two", p.abstractText)
        assertEquals(listOf("S2:x"), p.aliases)
        assertFalse(Search("", since = 2025).matches(p))
        assertTrue(Search("", author = "Ada").matches(p))
        assertEquals(1, Papers.merge(listOf(p,p.copy(id="other",doi=""))).size)
        assertTrue(Papers.verify(p,"""{"message":{"DOI":"10.1234/abc","title":["بحث Study"]}}""").verified)
        assertTrue(Papers.verify(p.copy(title="Nanometer scale"),"""{"message":{"DOI":"10.1234/abc","title":["Nanometre-scale"]}}""").verified)
        assertFalse(Papers.verify(p,"""{"message":{"DOI":"10.1234/abc","title":["Other"]}}""").verified)
    }
    @Test fun partialFailures() = runBlocking {
        for (status in listOf(401,403,429,503)) {
            val r = Discovery { u,_ -> if (u.host.contains("openalex")) alex else throw ApiFailure(status) }.search(Search("study"))
            assertEquals(1,r.papers.size)
            assertTrue(r.errors.single().contains(status.toString()))
        }
    }
    @Test(expected = CancellationException::class) fun cancelled(): Unit = runBlocking {
        Discovery { _,_ -> throw CancellationException() }.search(Search("query"))
        Unit
    }
}
