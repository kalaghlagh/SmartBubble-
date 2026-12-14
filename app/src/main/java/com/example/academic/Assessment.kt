package com.example.academic

import com.squareup.moshi.JsonClass
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.random.Random

enum class Family {
    CHOICE, BOOLEAN, GAP, IDENTIFY, MATCH_DEFINITION, MATCH_RELATION, CLASSIFY, COMPARE, ORDER, SEQUENCE,
    DETECT, CORRECT, REVERSE, EFFECT, NUMERICAL, FORMULA, CONVERT, MULTI, CARD, SHORT
}
enum class Level { REMEMBER, UNDERSTAND, APPLY, ANALYZE }
enum class ExamMode { PRACTICE, EXAMINATION, WEAK, COVERAGE, REVIEW }

data class ExamSpec(
    val count: Int = 10, val families: Set<Family> = Family.entries.toSet(),
    val level: Level? = null, val mode: ExamMode = ExamMode.PRACTICE, val seed: Long = 0
)

@JsonClass(generateAdapter = true)
data class Question(
    val keys: List<String>, val concepts: List<String>, val family: Family, val level: Level,
    val context: String, val answer: String, val options: List<String>, val evidence: List<String>,
    val fingerprint: String, val steps: String = "", val numeric: Boolean = false
) {
    val ordered get() = family in setOf(Family.SEQUENCE,Family.ORDER,Family.MATCH_DEFINITION,Family.MATCH_RELATION)
    fun grade(input: String): Double {
        if (input.isBlank()) return 0.0
        if (numeric) {
            val expected = Measure.parse(answer) ?: return 0.0
            val actual = Measure.parse(input) ?: return 0.0
            return if (expected.matches(actual, .0001)) 1.0 else 0.0
        }
        if (ordered) {
            val parts = input.split('/').map(::normalize)
            val expected = answer.split('/').map(::normalize)
            if (parts.size != expected.size || parts.distinct().size != parts.size) return 0.0
            return parts.indices.count { parts[it] == expected[it] }.toDouble() / expected.size
        }
        return if (input.trim() == answer || (normalize(answer).isNotEmpty() &&
            normalize(input) == normalize(answer) && answer.none(Char::isDigit))) 1.0 else 0.0
    }
}

data class Generation(
    val selected: List<Question>, val attempts: Int, val accepted: Int, val exact: Int, val semantic: Int,
    val families: Map<Family,Int>, val levels: Map<Level,Int>, val coverage: Int
)

class Assessment(private val boolean: List<String>) {
    init { require(boolean.size == 2 && boolean.distinct().size == 2) }

    suspend fun compose(facts: List<Fact>, history: List<Exposure>, spec: ExamSpec, budget: Int = 1200): Generation {
        require(spec.count in 1..100 && budget in 1..5000 && spec.families.isNotEmpty())
        val subject = facts.firstOrNull()?.subjectId
        require(facts.all { it.subjectId == subject } && (subject == null || history.all { it.subjectId == subject }))
        val random = Random(spec.seed)
        val safe = Reasoning(facts).evidence.filter { it.concept.isNotBlank() &&
            it.relation !in setOf("PASSAGE","TABLE","HEADING","EXAMPLE","LIST") && it.value.length in 1..240
        }.distinctBy { Triple(it.concept.lowercase(),it.relation,it.value.lowercase()) }.shuffled(random)
        // Ambiguous completions cannot be marked wrong simply because a different
        // source was chosen. Exclude non-unique edges before sampling peers.
        val outgoing = safe.groupingBy { Triple(it.language,it.relation,normalize(it.concept)) }.eachCount()
        val incoming = safe.groupingBy { Triple(it.language,it.relation,normalize(it.value)) }.eachCount()
        val unique = safe.filter { it.relation in setOf("FORMULA","QUANTITY","SEQUENCE") ||
            (outgoing[Triple(it.language,it.relation,normalize(it.concept))] == 1 &&
             incoming[Triple(it.language,it.relation,normalize(it.value))] == 1) }
        val groups = unique.groupBy { it.relation to it.language }
        // Only unambiguous, acyclic, same-language chains support a transitive comparison.
        val ordering = unique.filter { it.relation=="COMPARE" }.associateBy { it.language to normalize(it.concept) }
        fun chain(first: Fact): Fact? {
            val seen = mutableSetOf(normalize(first.concept))
            var current = first
            val second = ordering[first.language to normalize(first.value)] ?: return null
            repeat(8) {
                val token = normalize(current.value)
                if (!seen.add(token)) return null
                current = ordering[first.language to token] ?: return second
            }
            return null
        }
        val families = spec.families.sortedBy { it.ordinal }.shuffled(random)
        val previous = history.filter { !it.review }
        val seen = previous.mapTo(hashSetOf()) { it.fingerprint }
        val prompts = previous.mapTo(hashSetOf()) { it.normalized }
        val used = history.take(80).groupingBy { it.options }.eachCount()
        val exactSet = hashSetOf<String>()
        val pool = mutableListOf<Question>()
        val coverage = mutableSetOf<String>()
        val acceptedFamilies = mutableMapOf<Family, Int>()
        val levels = mutableMapOf<Level, Int>()
        val latest = history.filter { it.grade != null }.groupBy { it.concept }.mapValues { it.value.maxBy { e -> e.seen } }
        val weak = latest.filterValues { it.grade!! < .7 }.keys
        val review = spec.mode == ExamMode.REVIEW
        val now = System.currentTimeMillis()
        var exact = 0
        var semantic = 0
        var attempts = 0
        for (i in 0 until budget) {
            currentCoroutineContext().ensureActive()
            if (unique.isEmpty()) break
            val f = unique[i % unique.size]
            val family = families[(i % unique.size + i / unique.size) % families.size]
            attempts++
            if (review && (latest[f.concept]?.due ?: Long.MAX_VALUE) > now) continue
            val group = groups.getValue(f.relation to f.language)
            val q = if (family == Family.COMPARE && f.relation == "COMPARE" &&
                (spec.level == Level.ANALYZE || (spec.level == null && i % 2 == 0))) {
                val next = chain(f)
                if (next == null) candidate(f,group,family,random)
                else {
                    val options = listOf(f.concept,next.value).shuffled(random)
                    val evidence = listOf(f.excerpt,next.excerpt)
                    Question(listOf(f.key,next.key),listOf(f.concept,next.concept),family,Level.ANALYZE,
                        evidence.shuffled(random).joinToString("\n")+"\n"+options.joinToString(" · "),
                        f.concept,options,evidence,digest("transitive",normalize(f.concept),normalize(next.value)),
                        f.concept+" > "+f.value+" > "+next.value)
                }
            } else candidate(f,group,family,random)
            if (q == null) continue
            if (spec.level != null && q.level != spec.level || !valid(q)) continue
            val normalized = normalize(q.context)
            if (!exactSet.add(q.context) || (!review && normalized in prompts)) { exact++; continue }
            if ((review && q.fingerprint !in seen) || (!review && !seen.add(q.fingerprint))) { semantic++; continue }
            if (review && pool.any { it.fingerprint == q.fingerprint }) { semantic++; continue }
            prompts.add(normalized)
            coverage.addAll(q.keys)
            acceptedFamilies[q.family] = (acceptedFamilies[q.family] ?: 0) + 1
            levels[q.level] = (levels[q.level] ?: 0) + 1
            pool += q
        }
        val accepted = pool.size
        val selected = mutableListOf<Question>()
        val topicCounts = mutableMapOf<String,Int>()
        val familyCounts = mutableMapOf<Family,Int>()
        val recent = previous.take(20).groupingBy { it.family }.eachCount()
        while (pool.isNotEmpty() && selected.size < spec.count) {
            currentCoroutineContext().ensureActive()
            val best = pool.maxBy { q ->
                val need = if (q.concepts.first() in weak) (if (spec.mode == ExamMode.WEAK) 14 else 2) else 0
                need - (topicCounts[q.concepts.first()] ?: 0) * (if (spec.mode == ExamMode.COVERAGE) 10 else 4) -
                    (familyCounts[q.family] ?: 0) * 3 - (recent[q.family.name] ?: 0) -
                    (if (q.options.isEmpty()) 0 else used[q.options.sorted().joinToString("|")] ?: 0)
            }
            pool.remove(best)
            selected += best
            for (term in best.concepts) topicCounts[term] = (topicCounts[term] ?: 0)+1
            familyCounts[best.family] = (familyCounts[best.family] ?: 0)+1
        }
        return Generation(selected,attempts,accepted,exact,semantic,acceptedFamilies,levels,coverage.size)
    }

    private fun valid(q: Question): Boolean {
        if (q.context.isBlank() || q.answer.isBlank() || q.evidence.any(String::isBlank) ||
            q.keys.isEmpty() || q.grade(q.answer) != 1.0) return false
        if (q.numeric && Measure.parse(q.answer) == null) return false
        if (q.options.isNotEmpty() && (q.options.size < 2 || q.options.distinctBy(::normalize).size != q.options.size ||
            q.options.count { q.grade(it) == 1.0 } != 1)) return false
        return true
    }

    private fun candidate(f: Fact, group: List<Fact>, family: Family, random: Random): Question? {
        val concept = f.concept
        val value = f.value
        val source = f.excerpt
        val termGap = source.replaceFirst(concept,"___")
        val valueGap = source.replaceFirst(value,"___")
        val peers by lazy {
            val offset = random.nextInt(group.size)
            (0 until minOf(32,group.size)).asSequence().map { group[(it+offset)%group.size] }
                .filter { it.key != f.key && !source.contains(it.value,true) && !source.contains(it.concept,true) &&
                    !it.excerpt.contains(concept,true) && !it.excerpt.contains(value,true) }
                .distinctBy { normalize(it.value) }.distinctBy { normalize(it.concept) }.take(3).toList()
        }
        fun question(context: String, answer: String, task: String, choices: List<String> = emptyList(),
                     level: Level = Level.REMEMBER, extra: List<Fact> = emptyList(), steps: String = "",
                     numeric: Boolean = false): Question {
            val evidence = listOf(f) + extra
            val semantic = evidence.map { normalize(it.concept) + "|" + it.relation + "|" + it.value.lowercase() }.sorted()
            return Question(evidence.map { it.key },evidence.map { it.concept },family,level,context,answer,
                choices.shuffled(random),evidence.map { it.excerpt },digest(task, *semantic.toTypedArray()),steps,numeric)
        }
        if (family in setOf(Family.FORMULA, Family.NUMERICAL, Family.MULTI)) {
            if (f.relation != "FORMULA") return null
            val rule = Equation.read(source.trimEnd('.')) ?: return null
            val x = Measure(random.nextInt(2,101).toDouble(),rule.left)
            val y = Measure(random.nextInt(1,11).toDouble(),rule.right)
            val result = rule.evaluate(x,y)
            val answer = if (family == Family.MULTI) {
                val unit = when (result.unit) { "m" -> "cm"; "m/s" -> "km/h"; else -> return null }
                result.convert(unit)
            } else result
            val context = "$source\n$x " + (if (rule.divide) "÷" else "×") + " $y → ? " + answer.unit
            return question(context,answer.toString(),"apply:$x:$y:" + answer.unit,level = Level.APPLY,
                steps = "$context\n$result = $answer",numeric = true)
        }
        if (family == Family.CONVERT) {
            val quantity = Measure.parse(value) ?: return null
            val target = Measure.units.keys.filter { it != quantity.unit &&
                Measure.units[it]?.first == Measure.units[quantity.unit]?.first }.randomOrNull(random) ?: return null
            val answer = quantity.convert(target)
            return question("$concept · $quantity → ? $target",answer.toString(),"convert:$target",
                level = Level.APPLY,steps = "$quantity = $answer",numeric = true)
        }
        if (family == Family.SEQUENCE || family == Family.ORDER) {
            if (f.relation != "SEQUENCE" || '/' in value) return null
            val parts = value.split(" → "," -> ").map { it.trim() }
            if (parts.size !in 3..8 || parts.distinctBy(::normalize).size != parts.size) return null
            val scrambled = parts.shuffled(random).let { if (it == parts) it.reversed() else it }
            return question("$concept\n" + scrambled.joinToString(" · "),parts.joinToString("/"),"order")
        }
        if (f.relation in setOf("FORMULA","QUANTITY","SEQUENCE") || concept.length < 2 ||
            value.length < 2 || valueGap == source || termGap == source || valueGap.contains(value,true) ||
            termGap.contains(concept,true)) return null
        return when (family) {
            Family.GAP, Family.CARD, Family.SHORT -> question(valueGap,value,"value")
            Family.IDENTIFY -> question(termGap,concept,"term")
            Family.EFFECT -> if (f.relation == "CAUSE") question(valueGap,value,"value") else null
            Family.REVERSE -> if (f.relation in setOf("CAUSE","REQUIRES")) question(termGap,concept,"term") else null
            Family.CLASSIFY -> if (f.relation == "CLASS") question(valueGap,value,"value") else null
            Family.CHOICE -> {
                val candidates = peers.filter { it.value.length in maxOf(2,value.length/4)..value.length*4 }
                if(candidates.size>=2) question(valueGap,value,"value",candidates.map { it.value }+value)
                else {
                    // Reverse completion can use other technical terms even when the
                    // incoming relationship is rare. The stem asks for an exact quotation.
                    val alternatives = group.asSequence().map { it.concept }.filter {
                        it.length in 2..90 && !source.contains(it,true) && !it.contains(concept,true)
                    }.distinctBy(::normalize).take(3).toList()
                    if(alternatives.size<2) null else question(termGap,concept,"term",alternatives+concept)
                }
            }
            Family.BOOLEAN -> {
                val same = random.nextBoolean()
                val replacement = if (same) value else peers.firstOrNull()?.value ?: return null
                question(source.replaceFirst(value,replacement),boolean[if (same) 0 else 1],"verify",boolean)
            }
            Family.COMPARE -> if (f.relation == "COMPARE")
                question(listOf(concept,value).shuffled(random).joinToString(" · "),concept,"compare",listOf(concept,value),Level.UNDERSTAND) else null
            Family.CORRECT, Family.DETECT -> {
                val error = peers.firstOrNull()?.value ?: return null
                if (family == Family.CORRECT) question(valueGap.replace("___","[$error]"),value,"value")
                else question(source + "\n" + valueGap.replace("___",error),error,"detect",listOf(concept,error),Level.UNDERSTAND)
            }
            Family.MATCH_DEFINITION, Family.MATCH_RELATION -> {
                if ((f.relation == "DEFINITION") != (family == Family.MATCH_DEFINITION) || peers.size < 2) return null
                val trio = listOf(f)+peers.take(2)
                if (trio.any { '/' in it.value }) return null
                val answers = trio.map { it.value }
                val shuffled = answers.shuffled(random).let { if (it == answers) it.reversed() else it }
                question(trio.joinToString(" · ") { it.concept } + "\n" + shuffled.joinToString(" · "),
                    answers.joinToString("/"),"match",level = Level.UNDERSTAND,extra = trio.drop(1))
            }
            else -> null
        }
    }
}
