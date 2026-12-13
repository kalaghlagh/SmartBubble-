package com.example.academic

import kotlin.math.abs
import kotlin.math.max

data class Derivation(val start: String, val relation: String, val end: String, val path: List<Fact>)

/** Only transitive classification and ordering rules derive new claims. Prerequisites are paths. */
class Reasoning(facts: List<Fact>) {
    init { require(facts.map { it.subjectId }.distinct().size <= 1) }
    val conflicts = Knowledge.conflicts(facts)
    val evidence = facts.filter { it.supported && it.key !in conflicts }
    private val nodes = evidence.groupBy { normalize(it.concept) }

    fun properties(term: String) = nodes[normalize(term)].orEmpty()
    fun compare(a: String, b: String) = properties(a) to properties(b)

    fun paths(start: String, relation: String, limit: Int = 4): List<Derivation> {
        require(relation in setOf("CLASS","REQUIRES","COMPARE"))
        val seen = mutableSetOf(normalize(start))
        val pending = ArrayDeque<Pair<String,List<Fact>>>()
        pending.add(start to emptyList())
        val result = mutableListOf<Derivation>()
        while (pending.isNotEmpty() && result.size < 64) {
            val (term, path) = pending.removeFirst()
            if (path.size >= limit.coerceIn(0,6)) continue
            for (fact in properties(term).filter { it.relation == relation }.take(16)) {
                if (!seen.add(normalize(fact.value))) continue
                val next = path + fact
                result += Derivation(start, relation, fact.value, next)
                if (result.size == 64) break
                pending.add(fact.value to next)
            }
        }
        return result
    }
}

data class Measure(val amount: Double, val unit: String) {
    init { require(amount.isFinite() && unit in units) }
    fun convert(to: String): Measure {
        val source = units.getValue(unit)
        val target = units.getValue(to)
        require(source.first == target.first)
        return Measure(amount * source.second / target.second, to)
    }
    fun matches(other: Measure, tolerance: Double = 1e-6): Boolean {
        if (units[unit]?.first != units[other.unit]?.first || tolerance !in 0.0..0.01) return false
        return runCatching { abs(amount - other.convert(unit).amount) <= tolerance * max(abs(amount), 1e-6) }.getOrDefault(false)
    }
    override fun toString() = (java.math.BigDecimal.valueOf(amount).stripTrailingZeros().toPlainString() + " " + unit).trim()
    companion object {
        val units = mapOf("m" to ("length" to 1.0), "cm" to ("length" to .01), "km" to ("length" to 1000.0),
            "s" to ("time" to 1.0), "min" to ("time" to 60.0), "h" to ("time" to 3600.0),
            "kg" to ("mass" to 1.0), "g" to ("mass" to .001), "L" to ("volume" to 1.0), "mL" to ("volume" to .001),
            "m/s" to ("speed" to 1.0), "km/h" to ("speed" to (1.0/3.6)), "mol" to ("amount" to 1.0),
            "mol/L" to ("concentration" to 1.0), "m²" to ("area" to 1.0), "" to ("number" to 1.0))
        private val pattern = Regex("""^([-+]?[0-9]+(?:[.,][0-9]+)?)\s*([a-zA-Z/²]*)$""")
        fun parse(input: String): Measure? = pattern.matchEntire(input.trim().takeIf { it.length <= 64 } ?: "")?.let {
            val n = it.groupValues[1].replace(',','.').toDoubleOrNull() ?: return null
            if (n.isFinite() && it.groupValues[2] in units) Measure(n,it.groupValues[2]) else null
        }
    }
}

/** Closed list of dimensioned two-variable equations. No expression evaluator or provider code. */
enum class Equation(val equation: String, val output: String, val left: String, val right: String, val divide: Boolean) {
    DISTANCE("d=v*t","m","m/s","s",false),
    SPEED("v=d/t","m/s","m","s",true),
    AREA("A=l*w","m²","m","m",false),
    CONCENTRATION("c=n/V","mol/L","mol","L",true),
    MEAN("mean=sum/count","","","",true);

    fun evaluate(a: Measure,b: Measure): Measure {
        val x = a.convert(left).amount
        val y = b.convert(right).amount
        require(x.isFinite() && y.isFinite() && y > 0 && (this == MEAN || x >= 0))
        if (this == MEAN) require(y % 1 == 0.0)
        return Measure(if (divide) x/y else x*y, output)
    }
    companion object {
        fun read(text: String): Equation? {
            val safe = text.filterNot { it.isWhitespace() }.replace('×','*').replace('÷','/')
            return entries.find { it.equation == safe }
        }
    }
}
