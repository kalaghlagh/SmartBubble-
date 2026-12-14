package com.example.academic

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class Length(val passages: Int) { QUICK(3), STANDARD(8), DETAILED(18) }
enum class Strategy { INTRODUCTION, DEFINE, COMPARE, STEPS, PREREQUISITES, EXAMPLES, RECALL, PROGRESSIVE, SPACED }
data class Lesson(val strategy: Strategy, val passages: List<Fact>, val map: List<Derivation>, val concepts: List<String>, val explanation:String = "")

object Learning {
    private val common = setOf("the","are","and","une","des","est","dans","من","في","على","إلى")
    private fun words(s: String) = normalize(s).split(' ').filter { it.length >= 3 && it !in common }.take(60).toSet()

    suspend fun compose(facts: List<Fact>, length: Length, topic: String = "", weak: Set<String> = emptySet(),
                        due: Set<String> = emptySet(), preferred: Strategy? = null): Lesson {
        currentCoroutineContext().ensureActive()
        val graph = Reasoning(facts)
        val search = normalize(topic)
        val eligible = graph.evidence.filter { it.relation != "HEADING" &&
            (search.isBlank() || normalize(it.excerpt + " " + it.concept).contains(search)) }
        val focus = eligible.firstOrNull { it.concept in due || it.concept in weak }?.concept
            ?: eligible.firstOrNull { it.concept.isNotBlank() }?.concept.orEmpty()
        val dependencies = graph.paths(focus, "REQUIRES")
        val strategy = preferred ?: when {
            focus in due -> Strategy.SPACED
            focus in weak && dependencies.isNotEmpty() -> Strategy.PREREQUISITES
            focus in weak && eligible.any { it.relation == "EXAMPLE" } -> Strategy.EXAMPLES
            focus in weak -> Strategy.RECALL
            eligible.any { it.relation == "SEQUENCE" } -> Strategy.STEPS
            eligible.any { it.relation == "COMPARE" } -> Strategy.COMPARE
            search.isNotBlank() && eligible.any { it.relation == "DEFINITION" } -> Strategy.DEFINE
            else -> Strategy.INTRODUCTION
        }
        val extras = if (strategy == Strategy.PREREQUISITES) dependencies.reversed().flatMap { graph.properties(it.end) } else emptyList()
        val candidates = (extras + eligible).distinctBy { normalize(it.excerpt) }
        val terms = candidates.map { words(it.excerpt) }
        val frequency = terms.flatten().groupingBy { it }.eachCount()
        val scores = candidates.indices.map { i ->
            currentCoroutineContext().ensureActive()
            val fact = candidates[i]
            val boost = when (strategy) {
                Strategy.PREREQUISITES -> fact in extras || fact.relation == "REQUIRES"
                Strategy.STEPS -> fact.relation in setOf("LIST","SEQUENCE","CAUSE")
                Strategy.DEFINE, Strategy.RECALL -> fact.relation == "DEFINITION"
                Strategy.COMPARE -> fact.relation in setOf("COMPARE","TABLE","PROPERTY")
                Strategy.EXAMPLES -> fact.relation == "EXAMPLE"
                Strategy.SPACED -> fact.concept in due
                Strategy.PROGRESSIVE -> fact.relation in setOf("FORMULA","CAUSE","CLASS")
                Strategy.INTRODUCTION -> fact.relation in setOf("DEFINITION","CLASS")
            }
            i to (terms[i].sumOf { kotlin.math.ln(1.0 + frequency.getValue(it)) } / (terms[i].size+1)
                + fact.confidence + (if (boost) 4 else 0) + (if (fact.concept in weak) 2 else 0))
        }
        val ranked=scores.sortedByDescending { it.second }.map { it.first }
        // Pick strong passages across the source before filling remaining slots.
        val anchors=if(candidates.size>length.passages*3 && preferred==null && weak.isEmpty() && due.isEmpty())
            ranked.distinctBy { it*length.passages/candidates.size } else emptyList()
        val selected=(anchors+ranked).distinct().take(length.passages).sorted().map(candidates::get)
        val map = (dependencies + graph.paths(focus,"CLASS") + graph.paths(focus,"COMPARE")).take(12)
        return Lesson(strategy, selected, map, selected.map { it.concept }.filter { it.isNotBlank() }.distinct().take(12))
    }
}
