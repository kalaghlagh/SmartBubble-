package com.example.research

import com.example.thesis.model.*
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class CommandsTest {
    val rows = listOf(Branch("Existing",0),Branch("Part",1),Branch("New",0))
    val meta = ThesisMeta("Study")
    val doc = ThesisSnapshot(meta,Transfer.initial(meta,rows),emptyList())
    val s = ResearchSession(project = "project", turns = listOf(Turn("question","approved text")))
    @Test fun routesLocally() {
        val a = AcademicCommands.interpret("Insert this paragraph into Chapter 2",s,doc) as AcademicAction.Insert
        assertEquals("New",doc.section(a.section)?.title)
        assertEquals("approved text",a.text)
        assertEquals(AcademicAction.Missing,AcademicCommands.interpret("Insert into Chapter 7",s,doc))
        assertEquals(AcademicAction.Find("science"),AcademicCommands.interpret("ابحث عن science",s,null))
        val paper = Paper("a","local","Local",excerpt="A\tB\n1\t2\n\nC\tD\n3\t4")
        val query = s.copy(papers = listOf(paper),evidence = listOf("a"))
        val t = AcademicCommands.interpret("Extract Table 2 and insert into Chapter 1",query,doc) as AcademicAction.Insert
        assertTrue(t.table)
        assertEquals("C\tD\n3\t4",t.text)
    }
    @Test fun branchReplacement() {
        val replacement = listOf(Branch("Changed",0),Branch("Nested",1))
        assertEquals(listOf("Existing","Changed","Nested","New"),Transfer.accept(rows,replacement,rows[1].id).map { it.title })
        assertThrows(IllegalArgumentException::class.java) { Transfer.accept(rows,replacement,"missing") }
    }
    @Test fun openAccessBlocksPrivateNetwork() {
        for (host in listOf("127.0.0.1","192.168.0.1","::1","169.254.169.254","fd00::1")) {
            assertFalse(OpenAccess.publicAddress(InetAddress.getByName(host)))
        }
    }
}
