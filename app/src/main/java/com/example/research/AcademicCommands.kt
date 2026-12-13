package com.example.research

import com.example.thesis.core.ThesisCommandParser
import com.example.thesis.model.ThesisSnapshot

// Only direct user requests go through this parser. No tool instructions are accepted from AI output.
sealed interface AcademicAction {
    data class Find(val terms: String) : AcademicAction
    data class Insert(val text: String, val section: String?, val table: Boolean = false) : AcademicAction
    data object References : AcademicAction
    data object Missing : AcademicAction
    data class Generate(val goal: Goal) : AcademicAction
}

object AcademicCommands {
    private val search = Regex("""^(?:search(?: for)?|find (?:papers|studies)(?: on)?|recherche[rz]?|cherche[rz]?|ابحث(?: عن)?)\s+(.+)""",RegexOption.IGNORE_CASE)
    private val insert = Regex("""^(?:insert|append|add|ins[ée]re[rz]?|ajoute[rz]?|أدرج|ادرج|أضف|اضف)\s""",RegexOption.IGNORE_CASE)
    private val table = Regex("""(?:tableau|table|جدول)\s*(?:n[°o.]?|رقم)?\s*(\p{Nd}+)""",RegexOption.IGNORE_CASE)
    private val numbered = Regex("""(?:chapter|section|chapitre|فصل|قسم)\s*\p{Nd}""",RegexOption.IGNORE_CASE)
    private val refs = Regex("bibliograph|verified references|références vérifiées|المراجع",RegexOption.IGNORE_CASE)
    private val editing = Regex("^(?:improve|rewrite|expand|continue|translate|correct|amélior|réécri|tradui|حسن|حسّن|أعد صياغة|ترجم)",RegexOption.IGNORE_CASE)

    fun interpret(text: String, s: ResearchSession, snapshot: ThesisSnapshot?): AcademicAction {
        val q = text.trim()
        search.find(q)?.let { return AcademicAction.Find(it.groupValues[1]) }
        val target = snapshot?.let { ThesisCommandParser.resolveSection(q,it)?.id }
        if (numbered.containsMatchIn(q) && target == null) return AcademicAction.Missing
        val destination = target ?: s.target
        val n = table.find(q)?.groupValues?.get(1)?.toIntOrNull()
        if (n != null && Regex("extract|insert|extraire|insérer|استخرج|أدرج",RegexOption.IGNORE_CASE).containsMatchIn(q)) {
            val source = s.papers.singleOrNull { it.id in s.evidence && it.excerpt.isNotBlank() } ?: return AcademicAction.Missing
            val blocks = source.excerpt.split(Regex("""\n\s*\n""")).filter { part ->
                part.lines().count { '\t' in it || '|' in it } >= 2
            }
            val body = blocks.getOrNull(n-1)?.lines()?.filter { '\t' in it || '|' in it }?.joinToString("\n")
                ?: return AcademicAction.Missing
            return AcademicAction.Insert(body,destination,true)
        }
        if (insert.containsMatchIn(q)) {
            if (refs.containsMatchIn(q)) return AcademicAction.References
            val explicit = q.substringAfter(':',"").trim()
            val previous = s.turns.lastOrNull { !it.failed && it.warning.isEmpty() }
            val content = explicit.ifEmpty { s.selection }.ifEmpty {
                previous?.let { runCatching { Citations.resolve(it.answer,it.sources,s) }.getOrNull() }.orEmpty()
            }
            if (content.isBlank()) return AcademicAction.Missing
            return AcademicAction.Insert(content,destination)
        }
        return AcademicAction.Generate(if (editing.containsMatchIn(q)) Goal.WRITE else Goal.ASK)
    }
}
