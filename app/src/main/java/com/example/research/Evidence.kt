package com.example.research

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.academic.Choose
import com.example.academic.Field
import com.example.academic.normalize

internal fun numbers(rows: List<Branch>): List<String> {
    val n = IntArray(3)
    return rows.map {
        val d = it.depth.coerceIn(0,2)
        n[d]++
        for (i in d+1..2) n[i] = 0
        n.take(d+1).joinToString(".")
    }
}

internal object Evidence {
    fun passage(paper: Paper, query: String): String? =
        (paper.abstractText.take(8000)+"\n"+paper.excerpt.take(8000)).splitToSequence(Regex("""(?<=[.!؟])\s+|\n+"""))
            .firstOrNull { it.isNotBlank() && normalize(it).contains(normalize(query)) }
    fun terms(p: Paper): Set<String> = normalize(p.title + " " + p.keywords.take(30).joinToString(" "))
        .split(" ").filter { it.length >= 4 && it !in setOf("with","from","this","pour","dans","étude","study","دراسة") }.toSet()
    fun related(p: Paper, papers: List<Paper>): List<Pair<Paper,Set<String>>> {
        val terms = terms(p)
        return papers.filter { it.id != p.id }.map { it to terms.intersect(terms(it)) }
            .filter { it.second.isNotEmpty() }.sortedByDescending { it.second.size }.take(8)
    }
}

@Composable
internal fun EvidenceMatrix(s: ResearchSession) {
    var open by remember { mutableStateOf(false) }
    var claim by remember { mutableStateOf("") }
    var focus by remember { mutableIntStateOf(0) }
    val selected = s.papers.filter { it.id in s.evidence }.ifEmpty { s.papers }.take(60)
    if (selected.isEmpty()) return
    TextButton(onClick = { open = true }) { Text(stringResource(R.string.ac_matrix)) }
    if (!open) return
    val matches by produceState<Map<String,String?>>(emptyMap(),selected,claim) {
        kotlinx.coroutines.delay(150)
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            selected.associate { it.id to Evidence.passage(it,claim) }
        }
    }
    AlertDialog(onDismissRequest = { open = false },title = { Text(stringResource(R.string.ac_matrix)) },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_ok)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Field(claim,R.string.ac_claim) { claim = it.take(140) }
                Text(stringResource(R.string.ac_literal))
                if (claim.isNotBlank() && matches.isNotEmpty() && matches.values.all { it == null }) Text(stringResource(R.string.ac_gap))
                Text(stringResource(R.string.ac_related),style=MaterialTheme.typography.titleSmall)
                Choose(selected.map { it.title },focus) { focus = it }
                val root = selected.getOrElse(focus) { selected.first() }
                remember(selected,root) { Evidence.related(root,selected) }.forEach { (p,terms) ->
                    TextButton(onClick = { focus = selected.indexOf(p) }) {
                        Text("↳ " + terms.joinToString(", ") + " → " + p.title)
                    }
                }
                selected.forEach { p ->
                    HorizontalDivider()
                    Text(p.title,style=MaterialTheme.typography.titleSmall)
                    Text(listOfNotNull(p.year,p.venue,p.doi).joinToString(" · "))
                    Text(stringResource(when {
                        p.conflict -> R.string.ac_conflict
                        p.verified -> R.string.ac_verified
                        else -> R.string.ac_unverified
                    }))
                    Text(matches[p.id] ?: stringResource(R.string.ac_unsupported))
                }
            }
        })
}
