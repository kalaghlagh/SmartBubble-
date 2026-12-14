package com.example.academic

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest
import java.text.Normalizer

fun digest(vararg input: String): String {
    val hash = MessageDigest.getInstance("SHA-256")
    input.forEach { hash.update(it.toByteArray()); hash.update(0.toByte()) }
    return java.math.BigInteger(1, hash.digest()).toString(16).padStart(64, '0')
}

private val marks = Regex("""[\p{M}ـ]""")
private val delimiters = Regex("""[^\p{L}\p{N}]+""")
fun normalize(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
    .replace(marks, "").replace(delimiters, " ").trim()

fun searchTerms(input: String): String = Regex("""[\p{L}\p{N}]+""").findAll(input.take(512))
    .map { "\"" + it.value + "\"" }.distinct().take(12).joinToString(" OR ")

data class Page(val locator: String, val text: String, val confidence: Double = 1.0)

val Fact.supported get() = status in setOf("EXTRACTED", "VERIFIED") && confidence >= .7 && excerpt.isNotBlank()

/** Extract only explicit edges. Unstructured passages remain quotable, never premises for rules. */
object Knowledge {
    private val rules = linkedMapOf(
        "CLASS" to "is a type of|belongs to|fait partie de|est classé parmi|est un type de|appartient à|ينتمي إلى|نوع من",
        "REQUIRES" to "requires|depends on|nécessite|dépend de|يتطلب|يعتمد على",
        "CAUSE" to "causes|leads to|engendre|favorise|entraîne|provoque|يسبب|يؤدي إلى",
        "PROPERTY" to "has|possesses|est équipé de|permet de|sert à|est utilisé pour|se caractérise par|comprend|utilise|possède|a pour propriété|له|لها|يملك",
        "COMPARE" to "is greater than|est supérieur à|أكبر من",
        "DEFINITION" to "is defined as|means|is|are|correspond à|est appelée|consiste à|est défini par|désigne|est|sont|هو|هي|يعني|تعني"
    ).mapValues { Regex("""^(.{1,90}?)\s+(?:${it.value})\s+(.{1,450})$""", RegexOption.IGNORE_CASE) }
    private val quantity = Regex("""^(.{1,80}?)\s*[:=]\s*([-+]?\d+(?:[.,]\d+)?\s*[\p{L}°µ%/²³]+)$""")
    private val formula = Regex("""^([a-zA-Z]\w{0,10})\s*=\s*([a-zA-Z0-9*/^.+()×÷ -]{1,90})$""")
    private val uncertain = Regex("""\b(might|may|possibly|could|not|peut|pas|قد|ربما|ليس|لا)\b""", RegexOption.IGNORE_CASE)
    private val split = Regex("""\n+|(?<=[.!?؟])\s+""")
    private val arabic = Regex("""[\u0600-\u06ff]""")
    private val english = Regex("""\b(is|of|are|the|has|requires)\b""", RegexOption.IGNORE_CASE)
    private val french = Regex("""[éèêàçù]|\b(le|la|une?|des|est|sont|de|les|du)\b""", RegexOption.IGNORE_CASE)
    private val enumeration = Regex("""^\s*(?:\d+[.)]|[-•])\s+.+""")
    private val assignment = Regex("""^(.{1,80}?)\s*:\s+(.{2,450})$""")

    private fun classify(text: String, heading: String): Triple<String, String, String> {
        fun pair(pattern: Regex, kind: String) = pattern.matchEntire(text)?.let {
            Triple(it.groupValues[1].trim(), kind, it.groupValues[2].trim())
        }
        val passage = Triple(heading, "PASSAGE", text)
        if (uncertain.containsMatchIn(text) || text.endsWith('?') || text.endsWith('؟')) return passage
        if (text.startsWith("#")) return Triple(text.trimStart('#',' '), "HEADING", text)
        if ('|' in text || '\t' in text) return Triple(heading, "TABLE", text)
        if (text.startsWith("Example", true) || text.startsWith("Exemple", true) || text.startsWith("مثال"))
            return Triple(heading, "EXAMPLE", text)
        if (enumeration.matches(text)) return Triple(heading, "LIST", text)
        pair(quantity, "QUANTITY")?.let { return it }
        pair(formula, "FORMULA")?.let { return it }
        pair(assignment, "SEQUENCE")?.takeIf { it.third.contains(" → ") || it.third.contains(" -> ") }?.let { return it }
        for ((kind, rule) in rules) pair(rule, kind)?.let { return it }
        return pair(assignment, "PROPERTY") ?: passage
    }

    suspend fun extract(item: Membership, version: String, pages: List<Page>, language: String): List<Fact> {
        val facts = LinkedHashMap<String, Fact>()
        var heading = ""
        var budget = 300_000
        val repeated=if(pages.size<3) emptySet() else pages.flatMap {
            val lines=listOf(it.text.trim().substringBefore('\n'),it.text.trim().substringAfterLast('\n'))
            listOfNotNull(lines.firstOrNull(),lines.lastOrNull()).distinct()
        }.groupingBy { it.trim() }.eachCount().filter { it.value>=3 && it.key.length<80 }.keys
        for (page in pages) {
            if (budget <= 0 || facts.size >= 1500) break
            val content = page.text.take(budget).replace('\u00a0',' ').replace("­","")
                .replace(Regex("""(?<=\p{L})-\s*\n(?=\p{Ll})"""),"")
                .replace(Regex("""(?<=\p{L})[ \t]*\n(?=\p{Ll})(?![^\n]{0,20}[=:|])""")," ")
            budget -= content.length
            for (fragment in content.splitToSequence(split)) {
                currentCoroutineContext().ensureActive()
                if (facts.size >= 1500) break
                val excerpt = fragment.trim()
                if (excerpt in repeated || excerpt.matches(Regex("""(?i)page\s+\d+(?:/\d+)?"""))) continue
                if (excerpt.length !in 3..1500 || excerpt.none(Char::isLetter)) continue
                val (concept, kind, value) = classify(excerpt.trimEnd('.', '!', '؛'), heading)
                if (kind == "HEADING") heading = concept
                if (value.isBlank()) continue
                val lang = when {
                    arabic.containsMatchIn(excerpt) -> "ar"
                    french.containsMatchIn(excerpt) -> "fr"
                    english.containsMatchIn(excerpt) -> "en"
                    else -> language
                }
                val key = digest(item.subjectId, item.documentId, page.locator, excerpt)
                val confidence = minOf(if (kind == "PASSAGE") .75 else .90, page.confidence)
                facts[key] = Fact(0, key, item.subjectId, item.documentId, version, page.locator, excerpt,
                    lang, concept, kind, value, confidence, if (confidence < .7) "UNCERTAIN" else "EXTRACTED")
            }
        }
        return facts.values.toList()
    }

    fun conflicts(facts: List<Fact>): Set<String> = facts.filter {
        it.relation in setOf("QUANTITY", "FORMULA", "DEFINITION") && it.supported
    }.groupBy { normalize(it.concept) to it.relation }.values
        .filter { group -> group.map { it.value.lowercase().trim() }.distinct().size > 1 }
        .flatten().mapTo(mutableSetOf()) { it.key }
}
