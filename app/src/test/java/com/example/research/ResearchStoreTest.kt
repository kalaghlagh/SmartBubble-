package com.example.research

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ResearchStoreTest {
    @get:Rule val folder = TemporaryFolder()
    @Test fun isolatedRestoration() = runBlocking {
        val s = ResearchSession(project = "a", topic = "بحث A", turns = listOf(Turn("Pourquoi?", "نتيجة")),
            outline = listOf(Branch("Chapter", 0)), papers = listOf(Paper("id", "Study", "local")))
        val store = ResearchStore(folder.root)
        store.save(s)
        store.save(s.copy(id = java.util.UUID.randomUUID().toString(), project = "b"))
        assertEquals(listOf(s), ResearchStore(folder.root).sessions("a"))
        assertTrue(store.sessions(null).isEmpty())
        store.save(s.copy(turns = emptyList()))
        assertTrue(store.sessions("a").single().turns.isEmpty())
    }
}
