package com.example.academic

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class LearningTest {
    private suspend fun extract(s: String) = Knowledge.extract(Membership("s","d"),"v",listOf(Page("1",s)),"en")
    @Test fun prerequisitesAndCycles() = runBlocking {
        val facts = extract("Calculus requires Algebra.\nAlgebra requires Arithmetic.\nArithmetic requires Calculus.\nAlgebra is a mathematical field.")
        val graph = Reasoning(facts)
        assertEquals(2,graph.paths("Calculus","REQUIRES").last().path.size)
        val lesson = Learning.compose(facts,Length.QUICK,"Calculus",setOf("Calculus"))
        assertEquals(Strategy.PREREQUISITES,lesson.strategy)
        assertTrue(lesson.passages.any { it.concept == "Algebra" })
        assertTrue(lesson.passages.all { it in facts })
        assertTrue(Learning.compose(facts,Length.STANDARD,"unknown").passages.isEmpty())
    }

    @Test fun summaryLengthsAndIsolation() = runBlocking {
        val facts = extract((1..30).joinToString("\n") { "Topic $it is a named example." })
        for (size in Length.entries) assertEquals(size.passages,Learning.compose(facts,size).passages.size)
        assertTrue(runCatching { Reasoning(facts + facts.first().copy(subjectId="other")) }.isFailure)
        val task = async(start = CoroutineStart.LAZY) { Learning.compose(facts,Length.DETAILED) }
        task.cancel()
        assertTrue(task.isCancelled)
    }

    @Test fun boundedMathematics() {
        assertEquals(Measure(2.0,"m/s"),Equation.SPEED.evaluate(Measure(1.2,"km"),Measure(10.0,"min")))
        assertTrue(Measure(2.0,"m/s").matches(Measure(7.2,"km/h")))
        assertFalse(Measure(2.0,"m/s").matches(Measure(2.0,"kg")))
        assertNull(Equation.read("x=exec()"))
        assertNull(Equation.read("d=v*t+1"))
        assertTrue(runCatching { Equation.SPEED.evaluate(Measure(2.0,"m"),Measure(0.0,"s")) }.isFailure)
        assertTrue(runCatching { Equation.SPEED.evaluate(Measure(2.0,"kg"),Measure(1.0,"s")) }.isFailure)
    }
}
