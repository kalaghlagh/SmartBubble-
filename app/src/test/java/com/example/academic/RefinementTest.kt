package com.example.academic

import com.example.ai.providers.Json
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RefinementTest {
    private val labels=listOf("Vrai","Faux")
    private val link=Membership("géologie","sondages.pdf")
    private val pages=listOf(
        Page("1","""Cours de sondages
Le carottier est un outil de prélèvement cylindrique.
La tarière est une vis de forage.
Le tubage est une enveloppe de stabilisation du trou.
La bentonite est une argile gonflante.
Le trépan est un outil de fragmentation de roche.
Page 1"""),
        Page("2","""Cours de sondages
La boue est un fluide de circulation.
Le pressiomètre est une sonde de mesure de déformation.
La crépine est un élément filtrant.
Le pénétromètre est un appareil de mesure de résistance.
Le forage destructif est une méthode de désagrégation du terrain.
Page 2"""),
        Page("3","""Cours de sondages
Le piézomètre est un instrument de mesure de charge hydraulique.
Le train de tiges est un assemblage de transmission du couple.
La percus-
sion consiste à fragmenter la roche par chocs.
Le soufflage permet de remonter les déblais.
Profondeur: 50 m
Cycle: préparation → forage → nettoyage
Page 3"""),
        Page("4","Une archive est une source exclue."))
    private val spec=ExamSpec(10,setOf(Family.CHOICE),seed=42)
    private val local=StudyPlanner { _,_->error("transport forbidden") }
    private suspend fun fixture()=Knowledge.extract(link,"1",pages,"fr")
    @Test fun sondages()=runBlocking {
        val start=System.nanoTime()
        val all=fixture()
        val facts=scoped(all,link.subjectId,setOf(link.documentId),pageFilter("1–3")!!,"")
        println("SONDAGES indexNs="+(System.nanoTime()-start)+" rows="+facts.size)
        assertTrue(facts.any { it.concept=="La percussion" })
        val plan=StudyPlanInput(IntelligenceMode.OFFLINE,"fr","",spec)
        val first=local.run(plan,facts,emptyList(),labels,true)
        println("SONDAGES "+first.diagnostics)
        first.questions.take(2).forEach {println("SAMPLE "+it.context+" "+it.options+" => "+it.answer)}
        assertEquals(10,first.questions.size)
        val history=first.questions.mapIndexed { i,q->
            assertEquals(1,q.options.count { q.grade(it)==1.0 })
            assertTrue(q.evidence.all { "archive" !in it })
            assertEquals(q.evidence.first(),q.context.replace("___",q.answer))
            Exposure("$i",link.subjectId,q.keys.first(),q.concepts.first(),q.fingerprint,normalize(q.context),q.family.name,"",1,false)
        }
        val again=local.run(plan,facts,history,labels,false)
        assertTrue(again.questions.none { q->history.any { it.fingerprint==q.fingerprint } })
        val mix=Assessment(labels).compose(facts,emptyList(),ExamSpec(30,seed=17),3000)
        println("MIX "+mix.attempts+" "+mix.accepted+" "+mix.exact+" "+mix.semantic+" "+mix.families+" "+mix.levels+" coverage="+mix.coverage)
        assertEquals(30,mix.selected.size)
        assertEquals(20,Assessment(labels).compose(facts,emptyList(),ExamSpec(20,seed=17)).selected.size)
        val sparse=local.run(plan,facts.take(3),emptyList(),labels,false)
        assertEquals(3,sparse.questions.size)
        assertTrue(sparse.questions.all { it.family==Family.CHOICE })
        val lesson=local.run(plan.copy(spec=null,length=Length.QUICK),facts,emptyList(),labels,false)
        println("SUMMARY "+lesson.lesson!!.passages.map{it.locator+" "+it.excerpt})
        assertEquals(3,lesson.lesson!!.passages.size)
        assertEquals(30,StudyRequest.parse("Create 30 questions about drilling techniques")!!.count)
    }

    @Test fun indexedCountDoesNotOverridePageConstraints()=runBlocking {
        val material=listOf(Page("1","Le tubage est un soutènement."),Page("2","Plan de cours."),Page("3","Bibliographie."))+
            (4..441).map { Page(it.toString(),"La section $it est une annexe $it.") }
        val facts=Knowledge.extract(link,"2",material,"fr")
        assertEquals(441,facts.size)
        val selected=scoped(facts,link.subjectId,setOf(link.documentId),setOf(1,2,3),"")
        val reply=local.run(StudyPlanInput(IntelligenceMode.OFFLINE,"fr","",spec),selected,emptyList(),labels,false)
        assertTrue(reply.questions.isEmpty())
        assertEquals(3,selected.size)
        assertTrue(scoped(facts,"other",setOf(link.documentId),setOf(1),"").isEmpty())
        val long=Learning.compose(facts,Length.DETAILED)
        assertTrue(long.passages.any { it.locator.toInt()>400 })
        val equations=Knowledge.extract(link,"3",listOf(Page("1","Length: 50 cm\nv=d/t\nd=v*t")),"en")
        assertEquals(listOf("QUANTITY","FORMULA","FORMULA"),equations.map { it.relation })
    }

    @Test fun cloudConsentRecoveryAndRejection()=runBlocking {
        val rows=fixture().take(3)+Knowledge.extract(link,"1",listOf(Page("3","Une couche imperméable freine les écoulements.")),"fr")
        val item=mapOf("type" to "CHOICE","question" to "Une couche ___ freine les écoulements.",
            "options" to listOf("imperméable","poreuse","fracturée"),"answer" to "imperméable",
            "concept" to "couche","objective" to "REMEMBER","difficulty" to "BEGINNER","source" to 4,
            "excerpt" to rows.last().excerpt,"explanation" to rows.last().excerpt)
        var calls=0
        val fake=StudyPlanner { _,input->
            calls++
            assertFalse(input.contains("archive"))
            if(calls==1) "malformed" else Json.write(listOf(item,item,item+("answer" to "forgé")))
        }
        val plan=StudyPlanInput(IntelligenceMode.ONLINE,"fr","",spec)
        assertEquals(Origin.LOCAL,fake.run(plan,rows,emptyList(),labels,false).origin)
        fake.run(plan.copy(mode=IntelligenceMode.OFFLINE),rows,emptyList(),labels,true)
        assertEquals(0,calls)
        val online=fake.run(plan,rows,emptyList(),labels,true)
        assertEquals(4,online.questions.size)
        assertEquals(Origin.HYBRID,online.origin)
        assertTrue(calls in 2..3)
        val hybrid=fake.run(plan.copy(mode=IntelligenceMode.HYBRID),rows,emptyList(),labels,true)
        assertEquals(4,hybrid.questions.size)
        val lesson=StudyPlanner { _,_->"""{"text":"La tarière permet le forage.","evidence":[1,2]}""" }
            .run(plan.copy(spec=null),rows,emptyList(),labels,true)
        assertTrue(lesson.lesson!!.explanation.isNotEmpty())
        val failing=StudyPlanner { _,_->throw IllegalStateException() }
        assertEquals(Origin.FALLBACK,failing.run(plan,rows,emptyList(),labels,true).origin)
        val cancelled=StudyPlanner { _,_->throw CancellationException() }
        assertTrue(runCatching { cancelled.run(plan,rows,emptyList(),labels,true) }.exceptionOrNull() is CancellationException)
    }
}
