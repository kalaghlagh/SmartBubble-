package com.example.research

import com.example.thesis.core.*
import com.example.thesis.model.*

object Transfer {
    fun valid(rows: List<Branch>) = rows.isNotEmpty() && rows.size <= 100 &&
        rows.withIndex().all { (i,row) -> row.title.isNotBlank() && row.depth in 0..2 &&
            row.depth <= (rows.getOrNull(i-1)?.depth ?: -1)+1 }

    fun range(rows: List<Branch>, i: Int): IntRange {
        var end = i+1
        while (end < rows.size && rows[end].depth > rows[i].depth) end++
        return i until end
    }

    fun move(rows: List<Branch>, i: Int, down: Boolean): List<Branch> {
        val first = if (down) i else (i-1 downTo 0).firstOrNull { rows[it].depth <= rows[i].depth } ?: return rows
        val a = range(rows,first)
        val j = a.last + 1
        if (rows.getOrNull(j)?.depth != rows[i].depth || rows[first].depth != rows[i].depth) return rows
        val b = range(rows,j)
        return rows.take(first) + rows.slice(b) + rows.slice(a) + rows.drop(b.last+1)
    }

    // A branch replacement only affects the editable research draft, never the live thesis.
    fun accept(rows: List<Branch>, suggestions: List<Branch>, id: String?): List<Branch> {
        if (id == null) return (rows + suggestions).also { require(valid(it)) }
        val i = rows.indexOfFirst { it.id == id }
        require(i >= 0 && valid(suggestions) && suggestions.count { it.depth == 0 } == 1)
        val replacement = suggestions.map { it.copy(depth = it.depth + rows[i].depth) }
        return (rows.take(i) + replacement + rows.drop(range(rows,i).last + 1)).also { require(valid(it)) }
    }

    fun append(snapshot: ThesisSnapshot, rows: List<Branch>): List<ThesisOp> {
        require(valid(rows))
        val parents = arrayOfNulls<String>(3)
        var previous = snapshot.children(null).lastOrNull { it.kind in listOf(SectionKind.INTRODUCTION,SectionKind.PART,SectionKind.CHAPTER) }?.id
        return rows.map { row ->
            val kind = listOf(SectionKind.CHAPTER,SectionKind.SECTION,SectionKind.SUBSECTION)[row.depth]
            val section = ThesisSection(ThesisStructure.newId("sec"), parents.getOrNull(row.depth-1), kind, row.title.trim(),0)
            parents[row.depth] = section.id
            ThesisOp.AddSection(section, if (row.depth == 0) previous else null).also { if (row.depth == 0) previous = section.id }
        }
    }

    fun initial(meta: ThesisMeta, rows: List<Branch>): List<ThesisSection> {
        val defaults = ThesisStructure.defaultSections(meta.language,meta.level)
        if (rows.isEmpty()) return defaults
        val base = ThesisSnapshot(meta,defaults.filterNot { it.kind == SectionKind.CHAPTER }, emptyList())
        return ThesisOperations.apply(base,append(base,rows)).sections
    }

    fun insert(project: String?, session: ResearchSession, snapshot: ThesisSnapshot, id: String?, text: String,
               table: Boolean = false, replace: String? = null, citation: String? = null): List<ThesisOp> {
        require(project != null && project == session.project && text.isNotBlank())
        val section = requireNotNull(snapshot.section(id))
        require(section.enabled && section.kind.writable)
        if (replace != null) {
            val old = requireNotNull(snapshot.element(replace))
            require(old.sectionId == id && old.type == ElementType.PARAGRAPH)
            return listOf(ThesisOp.ReplaceText(old.id,text))
        }
        val elements = if (table) {
            val rows = text.lines().filter { it.isNotBlank() }.map { it.trim('|').split('|','\t').map(String::trim) }
            require(rows.size in 2..200 && rows.first().size in 2..20 && rows.all { it.size == rows.first().size })
            listOf(NewElement(ThesisStructure.newId("el"), ElementType.TABLE,"",
                ElementData(tableHeader = rows.first(),tableRows = rows.drop(1))))
        } else text.split(Regex("""\n\s*\n""")).filter { it.isNotBlank() }.map {
            val linked = session.papers.find { p -> p.id == citation }
            val source = if (linked == null) "" else Citations.inlineKey(linked)
            NewElement(ThesisStructure.newId("el"),ElementType.PARAGRAPH,it.trim(), ElementData(source = source))
        }
        return listOf(ThesisOp.AddElements(section.id,null,elements))
    }
}

object Citations {
    val styles = listOf("APA","IEEE","Vancouver","Chicago","Harvard (Cite Them Right)")
    fun missing(p: Paper) = p.authors.isEmpty() || p.year == null || p.venue.isBlank() ||
        (p.doi.isNotBlank() && !validDoi(p.doi))

    fun inline(p: Paper, style: String, number: Int): String {
        val names = p.authors.map { it.substringAfterLast(' ') }
        val who = when {
            names.isEmpty() -> p.title
            names.size == 1 -> names.first()
            names.size == 2 -> names.joinToString(if (style == "APA") " & " else " and ")
            else -> names.first() + " et al."
        }
        val year = p.year?.toString() ?: "n.d."
        return when(style) {
            "IEEE" -> "[$number]"
            "Vancouver" -> "($number)"
            "Chicago" -> "($who $year)"
            else -> "($who, $year)"
        }
    }

    fun entry(p: Paper, style: String, number: Int): String {
        val authors = p.authors.map { name ->
            val pieces = name.trim().split(Regex("\\s+"))
            val last = pieces.last()
            val initials = pieces.dropLast(1).joinToString(" ") { it.take(1) + "." }
            when {
                initials.isEmpty() -> last
                style == "IEEE" -> "$initials $last"
                style == "Vancouver" -> "$last " + initials.filter { it.isLetter() }
                style == "Chicago" -> name
                else -> "$last, $initials"
            }
        }
        val by = when {
            authors.size < 2 || style == "Vancouver" -> authors.joinToString()
            else -> authors.dropLast(1).joinToString() + (if (style == "APA") ", & " else " and ") + authors.last()
        }
        val year = p.year?.toString() ?: "n.d."
        val doi = if (validDoi(p.doi)) "https://doi.org/${doiKey(p.doi)}" else p.url
        val vol = p.volume + p.issue.takeIf { it.isNotBlank() }?.let { "($it)" }.orEmpty()
        val journal = listOf(p.venue,vol,p.pages).filter(String::isNotBlank).joinToString()
        val entry = when(style) {
            "IEEE" -> "[$number] " + listOf(by,"“${p.title}”",p.venue,p.volume.prefix("vol. "),p.issue.prefix("no. "),p.pages.prefix("pp. "),year).filter(String::isNotBlank).joinToString()
            "Vancouver" -> "$number. " + by.suffix(". ") + p.title + ". " + p.venue.suffix(". ") + year + vol.prefix(";") + p.pages.prefix(":")
            "Chicago" -> by.suffix(". ") + "$year. “${p.title}.” " + p.venue + vol.prefix(" ") + p.pages.prefix(": ")
            "APA" -> by.suffix(" ") + "($year). ${p.title}. $journal"
            else -> by.suffix(" ") + "($year) ‘${p.title}’, $journal"
        }
        return entry.trimEnd(' ',',','.') + "." + doi.prefix(" ")
    }
    private fun String.prefix(prefix: String) = if (isBlank()) "" else prefix + this
    private fun String.suffix(suffix: String) = if (isBlank()) "" else this + suffix

    fun resolve(text: String, ids: List<String>, s: ResearchSession): String =
        Regex("""\[S(\d+)]""").replace(text) {
            val id = ids.getOrNull(it.groupValues[1].toInt()-1)
            val index = s.papers.indexOfFirst { p -> p.id == id }
            require(index >= 0)
            inline(s.papers[index],s.style,index+1)
        }

    private fun key(p: Paper) = "research:" + (p.doi.takeIf(::validDoi)?.let(::doiKey) ?: p.id)
    fun inlineKey(p: Paper) = "cite:" + key(p)

    /** Only explicitly linked citations are managed. Never guess by searching ordinary prose. */
    fun inconsistencies(s: ResearchSession, doc: ThesisSnapshot): Int {
        val references = doc.elements.filter { it.type == ElementType.REFERENCE }.map { it.data.source }.toSet()
        return doc.elements.count { e ->
            val link = e.data.source
            if (!link.startsWith("cite:research:")) false else {
                val i = s.papers.indexOfFirst { inlineKey(it) == link }
                i < 0 || link.removePrefix("cite:") !in references || inline(s.papers[i],s.style,i+1) != e.text
            }
        }
    }

    fun bibliography(s: ResearchSession, doc: ThesisSnapshot, verifiedOnly: Boolean = false): List<ThesisOp> {
        val refs = doc.sections.single { it.kind == SectionKind.REFERENCES && it.enabled }
        val previous = doc.elementsOf(refs.id)
        val ops = mutableListOf<ThesisOp>()
        val additions = mutableListOf<NewElement>()
        s.papers.forEachIndexed { i,p ->
            if (verifiedOnly && (!p.verified || p.conflict)) return@forEachIndexed
            val text = entry(p,s.style,i+1)
            val key = key(p)
            val citation = inline(p,s.style,i+1)
            doc.elements.filter { it.type == ElementType.PARAGRAPH && it.data.source == inlineKey(p) }.forEach { e ->
                // Only change a pristine citation. User-edited paragraphs remain untouched.
                if (e.text != citation && styles.any { style -> inline(p,style,i+1) == e.text })
                    ops += ThesisOp.ReplaceText(e.id,citation)
            }
            val existing = previous.firstOrNull { it.type == ElementType.REFERENCE && it.data.source == key }
            if (existing != null) {
                if (text != existing.text) ops += ThesisOp.ReplaceText(existing.id,text)
                if (p.verified != existing.data.verified) ops += ThesisOp.UpdateData(existing.id,existing.data.copy(verified=p.verified))
            } else if (previous.none { it.text == text || (validDoi(p.doi) && it.text.contains(p.doi,true)) }) {
                additions += NewElement(ThesisStructure.newId("el"),ElementType.REFERENCE,text, ElementData(source=key, verified=p.verified))
            }
        }
        if (additions.isNotEmpty()) ops += ThesisOp.AddElements(refs.id,null,additions)
        return ops
    }

    fun export(s: ResearchSession, ris: Boolean): String = s.papers.mapIndexed { i,p ->
        fun clean(t: String) = t.replace(Regex("[{}\\\\\\r\\n]")," ")
        if (ris) buildString {
            appendLine("TY  - GEN")
            appendLine("TI  - " + clean(p.title))
            p.authors.forEach { appendLine("AU  - " + clean(it)) }
            p.year?.let { appendLine("PY  - $it") }
            if (validDoi(p.doi)) appendLine("DO  - " + clean(p.doi))
            if (p.venue.isNotBlank()) appendLine("JO  - " + clean(p.venue))
            appendLine("ER  - ")
        } else {
            val fields = mapOf("title" to p.title,"author" to p.authors.joinToString(" and "),"year" to p.year?.toString().orEmpty(),
                "doi" to p.doi.takeIf(::validDoi).orEmpty(),"howpublished" to p.venue)
            "@misc{ref${i+1},\n" + fields.filterValues { it.isNotBlank() }.map { "  ${it.key} = {${clean(it.value)}}" }.joinToString(",\n") + "\n}"
        }
    }.joinToString("\n")
}
