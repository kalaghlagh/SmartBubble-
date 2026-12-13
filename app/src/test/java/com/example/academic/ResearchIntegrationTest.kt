package com.example.academic

import com.example.research.*
import org.junit.Assert.*
import org.junit.Test

class ResearchIntegrationTest {
    @Test fun nestedNumbersAndEvidenceAreSourceBound() {
        val rows = listOf(0,1,1,2,0,1).map { Branch("عنوان",it) }
        assertEquals(listOf("1","1.1","1.2","1.2.1","2","2.1"), numbers(rows))
        val a = Paper("a","Heat transfer","local",abstractText="We measured heat. No effect was observed.")
        val b = Paper("b","Heat flow","local")
        val c = Paper("c","Education","local")
        assertEquals("We measured heat.",Evidence.passage(a,"heat"))
        assertNull(Evidence.passage(b,"heat"))
        assertEquals(b,Evidence.related(a,listOf(a,b,c)).single().first)
    }
}
