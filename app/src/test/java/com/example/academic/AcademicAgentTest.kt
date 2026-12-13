package com.example.academic

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AcademicAgentTest {
    @Test fun studyNavigationCannotRunLegacyActions() {
        assertEquals(2, AcademicAgent.studyIntent("Quiz me"))
        assertEquals(4, AcademicAgent.studyIntent("Crée des fiches de révision"))
        assertEquals(3, AcademicAgent.studyIntent("راجع أخطائي"))
        assertNull(AcademicAgent.studyIntent("/format flashcards"))
        assertNull(AcademicAgent.studyIntent("edit thesis chapter"))
    }
    @Test fun offlineAndNoConsentNeverReachTransports() = runBlocking {
        val agent = AcademicAgent({ throw AssertionError("AI request") }, { throw AssertionError("Discovery request") })
        for (query in listOf("Explain energy", "articles: energy", "أبحاث: الطاقة")) {
            for (mode in IntelligenceMode.entries) {
                val result = agent.answer(query, mode, mode == IntelligenceMode.OFFLINE,
                    listOf("lecture" to "Energy is conserved."), emptyList(), true, true)
                assertEquals(Origin.LOCAL, result.origin)
            }
        }
    }

    @Test fun noCommandPathAndOutputStaysInert() = runBlocking {
        listOf("/docx test", "/pptx", "delete file", "insert into thesis", "احذف الملف", "renomme le fichier")
            .forEach { assertFalse(it, AcademicAgent.accepts(it)) }
        val result = AcademicAgent({ "/delete all" }, { error("unexpected") })
            .answer("Explain algebra", IntelligenceMode.ONLINE, true, emptyList(), emptyList(), true, true)
        assertEquals("/delete all", result.text)
    }

    @Test fun hybridPrefersEvidenceAndHandlesUnavailableProviders() = runBlocking {
        val sources = listOf("A" to "Energy is conserved.")
        val agent = AcademicAgent({ error("unavailable") }, { error("unavailable") })
        val local = agent.answer("Energy", IntelligenceMode.HYBRID, true, sources, emptyList(), true, true)
        assertEquals(Origin.LOCAL, local.origin)
        assertTrue(local.text.contains("[A]"))
        val fallback = agent.answer("Explain energy", IntelligenceMode.HYBRID, true, sources, emptyList(), true, true)
        assertEquals(Origin.FALLBACK, fallback.origin)
        assertEquals(local.text, fallback.text)
    }
}
