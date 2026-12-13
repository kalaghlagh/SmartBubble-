package com.example.research

import com.example.thesis.model.*
import com.example.thesis.core.*
import org.junit.Assert.*
import org.junit.Test

class TransferTest {
    private val meta = ThesisMeta("بحث")
    private val rows = listOf(Branch("Chapter",0),Branch("بحث",1),Branch("Study",2),Branch("Next",0))
    private val doc = ThesisSnapshot(meta,Transfer.initial(meta,rows),emptyList())
    private val p = Paper("1","Study","S2","10.1234/abc",listOf("Ada Smith"),2020,"Journal")
    private val s = ResearchSession(project="a",papers=listOf(p))

    @Test fun hierarchyAndSafeInsertion() {
        assertEquals("Next",Transfer.move(rows,0,true).first().title)
        val id = doc.sections.single { it.title == "Study" }.id
        val ops = Transfer.insert("a",s,doc,id,"Arabic العربية")
        assertTrue(doc.elements.isEmpty())
        val accepted = ThesisOperations.apply(doc,ThesisOperations.decode(ThesisOperations.encode(ops)))
        assertEquals("Arabic العربية",accepted.elementsOf(id).single().text)
        assertEquals(accepted.elements,ThesisOperations.apply(accepted,Transfer.append(accepted,rows)).elements)
        assertThrows(IllegalArgumentException::class.java) { Transfer.insert("b",s,doc,id,"bad") }
        assertThrows(IllegalArgumentException::class.java) { Transfer.insert("a",s,doc,"missing","bad") }
        val table = Transfer.insert("a",s,doc,id,"A|B\n1|2",true)
        assertEquals(listOf("A","B"),ThesisOperations.apply(doc,table).elements.single().data.tableHeader)
    }
    @Test fun references() {
        assertTrue(Citations.missing(p.copy(year=null)))
        assertEquals(listOf("(Smith, 2020)","[1]","(1)","(Smith 2020)","(Smith, 2020)"),
            Citations.styles.map { Citations.inline(p,it,1) })
        for (style in Citations.styles) assertTrue(Citations.entry(p,style,1).contains(p.doi))
        val withRefs = ThesisOperations.apply(doc,Citations.bibliography(s,doc))
        assertTrue(Citations.bibliography(s,withRefs).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { Citations.resolve("[S1]",listOf("gone"),s) }
        assertTrue(Citations.export(s,true).contains("DO  - 10.1234/abc"))
        assertTrue(Citations.export(s,false).contains("@misc"))
    }

    @Test fun managedCitation_relinksOnStyleChange_andWarnsAfterRemoval() {
        val id = doc.sections.single { it.title == "Study" }.id
        val linked = ThesisOperations.apply(doc,Transfer.insert("a",s,doc,id,"(Smith, 2020)",citation=p.id))
        assertEquals(1,Citations.inconsistencies(s,linked))
        val ieee = s.copy(style="IEEE")
        val proposal = Citations.bibliography(ieee,linked)
        val accepted = ThesisOperations.apply(linked,proposal)
        assertEquals("[1]",accepted.elementsOf(id).single().text)
        assertEquals(0,Citations.inconsistencies(ieee,accepted))
        assertEquals(1,Citations.inconsistencies(ieee.copy(papers=emptyList()),accepted))
    }
}
