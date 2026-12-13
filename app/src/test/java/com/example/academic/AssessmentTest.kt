package com.example.academic

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AssessmentTest {
    private val engine = Assessment(listOf("True","False"))
    private suspend fun sources() = Knowledge.extract(Membership("subject","doc"),"1",listOf(Page("7","""
        Force is a push or pull.
        Speed is distance per unit time.
        Density is mass per unit volume.
        Power is energy per unit time.
        Oak is a type of tree.
        Copper is a type of metal.
        Dog is a type of mammal.
        Friction causes heating.
        Acceleration requires force.
        Ten is greater than five.
        Cycle: ice → water → steam
        Length: 50 cm
        v=d/t
        d=v*t
        A=l*w
        c=n/V
        mean=sum/count
    """.trimIndent())),"en")

    @Test fun everyFamilyValidAndSeeded() = runBlocking {
        val facts = sources()
        for (family in Family.entries) {
            val spec = ExamSpec(4,setOf(family),seed=42)
            val result = engine.compose(facts,emptyList(),spec,80).selected
            assertTrue(family.name,result.isNotEmpty())
            assertEquals(result,engine.compose(facts,emptyList(),spec,80).selected)
            result.forEach { q ->
                assertEquals(family,q.family)
                assertEquals(1.0,q.grade(q.answer),0.0)
                assertEquals(0.0,q.grade(""),0.0)
                assertTrue(q.evidence.all { e -> facts.any { it.excerpt == e } })
                assertTrue(q.options.filterNot { it == q.answer }.none { q.grade(it) > 0 })
            }
        }
        assertTrue(engine.compose(facts,emptyList(),ExamSpec(level=Level.ANALYZE),100).selected.isEmpty())
    }

    @Test fun noveltyAndReview() = runBlocking {
        val facts = sources().take(1)
        val spec = ExamSpec(5,setOf(Family.GAP, Family.CARD, Family.SHORT))
        val q = engine.compose(facts,emptyList(),spec,20).selected.single()
        val row = Exposure("1","subject",q.keys.first(),q.concepts.first(),q.fingerprint,normalize(q.context),
            q.family.name,"",0,false)
        val attempt = Memory.schedule(row,null,"",0.0,0)
        assertTrue(engine.compose(facts,listOf(attempt),spec,20).selected.isEmpty())
        assertEquals(1,engine.compose(facts,listOf(attempt),spec.copy(mode=ExamMode.REVIEW),20).selected.size)
        val second = Memory.schedule(row,attempt,"ok",1.0,100)
        assertEquals(1,second.intervalDays)
        assertEquals(6,Memory.schedule(row,second,"ok",1.0,200).intervalDays)
        assertEquals(.5,Memory.progress(listOf(second,attempt)).single().mastery,.0001)
        val exam = Exam(listOf(q),ExamMode.EXAMINATION,1000)
        assertTrue(exam.reveal().revealed.isEmpty())
        assertEquals(exam,exam.answer(q.answer,1000))
        assertEquals(1.0,exam.answer(q.answer,0).score(0),0.0)
    }

    @Test fun rejectsMixedSubjectsAndAmbiguousKeys() = runBlocking {
        val facts = sources()
        val mixed = facts + facts.first().copy(subjectId="another")
        assertTrue(runCatching { engine.compose(mixed,emptyList(),ExamSpec()) }.isFailure)
        val ambiguous = Knowledge.extract(Membership("s","d"),"v",listOf(
            Page("5","Copper is a type of metal. Iron is a type of metal.")),"en")
        assertTrue(engine.compose(ambiguous,emptyList(),ExamSpec(families=setOf(Family.IDENTIFY))).selected.isEmpty())
    }

    @Test fun candidateStress() = runBlocking {
        val facts = sources()
        val start = System.nanoTime()
        val stats = engine.compose(facts,emptyList(),ExamSpec(50,seed=126),2000)
        println("STRESS attempts="+stats.attempts+" accepted="+stats.accepted+" rejected="+(stats.attempts-stats.accepted)+
            " exact="+stats.exact+" semantic="+stats.semantic+" facts="+stats.coverage+
            " families="+stats.families+" objectives="+stats.levels+" ms="+(System.nanoTime()-start)/1000000)
        assertEquals(2000,stats.attempts)
        assertEquals(stats.selected.size,stats.selected.distinctBy { it.fingerprint }.size)
    }
}
