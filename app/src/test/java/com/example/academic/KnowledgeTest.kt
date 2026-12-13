package com.example.academic

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class KnowledgeTest {
    @Test fun evidenceAndBoundaries() = runBlocking {
        val content = """
            # Biology
            A mammal is a type of vertebrate.
            L'énergie est une grandeur.
            الماء هو مركب كيميائي.
            Mass: 25 kg
            Name | Value
            Distance = v * t
            Sunlight may cause fading.
            A theory is not a law.
        """.trimIndent()
        val item = Membership("s","d")
        val facts = Knowledge.extract(item, "v1", listOf(Page("3", content)), "en")
        assertEquals(listOf("HEADING","CLASS","DEFINITION","DEFINITION","QUANTITY","TABLE","FORMULA","PASSAGE","PASSAGE"),
            facts.map { it.relation })
        assertEquals(listOf("en","fr","ar"), facts.drop(1).take(3).map { it.language })
        assertTrue(facts.all { content.contains(it.excerpt) && it.locator=="3" && it.version=="v1" })
        assertEquals(facts.map { it.key }, Knowledge.extract(item,"v2",listOf(Page("3",content)),"en").map { it.key })
        assertTrue(Knowledge.extract(item,"v2", listOf(Page("","??? 123")), "fr").isEmpty())
        assertFalse(Knowledge.extract(item,"v2", listOf(Page("","Heat causes expansion",.4)), "en").single().supported)
    }

    @Test fun conflictAndUserQuery() = runBlocking {
        val facts = Knowledge.extract(Membership("s","d"),"v",listOf(Page("1","Mass: 30 kg\nMass: 32 kg")), "en")
        assertEquals(2, Knowledge.conflicts(facts).size)
        assertEquals("\"Energy\" OR \"OR\" OR \"1\"", searchTerms("Energy\" OR 1*"))
    }
}
