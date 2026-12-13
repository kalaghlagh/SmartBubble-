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

    @Test fun multilingualCoverageWorkload() = runBlocking {
        val fixture = """
            Area is the measure of a surface.
            Speed is distance per unit time.
            Acceleration is the rate of change of velocity.
            Momentum is mass times velocity.
            Kinetic energy is energy of motion.
            Pressure is force per unit area.
            Power is energy transferred per unit time.
            Density is mass per unit volume.
            Length: 125 cm
            Duration: 4 min
            Mass: 7 kg
            Volume: 350 mL
            Motion: rest → acceleration → cruising → braking
            v=d/t
            d=v*t
            A=l*w
            mean=sum/count
            c=n/V
            Le carré est un quadrilatère régulier.
            La masse volumique désigne la masse par unité de volume.
            La vitesse moyenne est le rapport entre distance et durée.
            Un cercle est un ensemble de points équidistants du centre.
            Le rayon est la moitié du diamètre.
            Le diamètre est supérieur à son rayon.
            La mécanique nécessite les mathématiques.
            Une démonstration nécessite des hypothèses.
            السرعة هي المسافة المقطوعة في وحدة الزمن.
            الشغل هو حاصل ضرب القوة في الإزاحة في اتجاهها.
            الزخم هو حاصل ضرب الكتلة في السرعة المتجهة.
            التسارع هو معدل تغير السرعة المتجهة مع الزمن.
            الكثافة هي الكتلة لكل وحدة حجم.
            الضغط هو القوة العمودية على وحدة المساحة.
            الدائرة هي مجموعة نقاط تبعد المسافة نفسها عن المركز.
            المثلث نوع من المضلعات.
            الجبر يتطلب معرفة الحساب.
        """.trimIndent()
        val facts = Knowledge.extract(Membership("course","lecture"),"1",listOf(Page("9",fixture)),"en")
        assertEquals(setOf("fr","en","ar"),facts.map { it.language }.toSet())
        val heaps = java.lang.management.ManagementFactory.getMemoryPoolMXBeans().filter {
            it.type==java.lang.management.MemoryType.HEAP
        }
        heaps.forEach { it.resetPeakUsage() }
        val start = System.nanoTime()
        val stats = engine.compose(facts,emptyList(),ExamSpec(60,mode=ExamMode.COVERAGE,seed=51),4000)
        val duration=(System.nanoTime()-start)/1000000
        val upperBound=heaps.sumOf { it.peakUsage.used }
        println("TRILINGUAL attempts="+stats.attempts+" accepted="+stats.accepted+" rejected="+(stats.attempts-stats.accepted)+
            " exact="+stats.exact+" semantic="+stats.semantic+" facts="+stats.coverage+" selected="+stats.selected.size+
            " families="+stats.families+" objectives="+stats.levels+" ms=$duration heapPoolPeakSumBytes=$upperBound")
        assertEquals(4000,stats.attempts)
        assertTrue(stats.selected.all { it.grade(it.answer)==1.0 })
        assertEquals(stats.selected.size,stats.selected.distinctBy { it.fingerprint }.size)
        assertTrue(stats.selected.flatMap { it.evidence }.all { it in fixture })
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
