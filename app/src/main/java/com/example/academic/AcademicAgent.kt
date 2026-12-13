package com.example.academic

import com.example.R
import com.example.ai.providers.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class IntelligenceMode { OFFLINE, ONLINE, HYBRID }
enum class Origin { LOCAL, REMOTE, HYBRID, FALLBACK }

fun IntelligenceMode.label() = when (this) {
    IntelligenceMode.OFFLINE -> R.string.ac_offline
    IntelligenceMode.ONLINE -> R.string.ac_online
    IntelligenceMode.HYBRID -> R.string.ac_hybrid
}

fun Origin.label() = when (this) {
    Origin.LOCAL -> R.string.ac_local
    Origin.REMOTE -> R.string.ac_remote
    Origin.HYBRID -> R.string.ac_hybrid
    Origin.FALLBACK -> R.string.ac_fallback
}

data class AcademicReply(val text: String, val origin: Origin)

/** Only these two outbound capabilities can be injected. Neither accepts a tool call. */
class AcademicAgent(
    private val remote: suspend (String) -> String,
    private val discover: suspend (String) -> String
) {
    companion object {
        private val legacy = Regex(
            """^(?:/|(?:delete|create|insert|edit|rename|format|reformat|share|supprime|modifie|crée|insère|renomme|احذف|عدل|أدرج|نسق|أنشئ).{0,55}(?:file|document|template|thesis|chapter|docx|pdf|fichier|mémoire|modèle|ملف|قالب|رسالة|فصل))""",
            RegexOption.IGNORE_CASE
        )
        fun accepts(text: String) = text.isNotBlank() && text.length <= 24000 && !legacy.containsMatchIn(text.trim())
        // Navigation only. The learner still chooses scope and starts the activity.
        fun studyIntent(text: String): Int? {
            if (!accepts(text)) return null
            val request = text.trim().lowercase()
            return when {
                Regex("^(create |make |generate |crée |génère |أنشئ |اعمل )?(a |un |des )?(flashcards?|fiches de révision|بطاقات مراجعة)").containsMatchIn(request) -> 4
                Regex("^(review my mistakes|revoir mes erreurs|راجع أخطائي|مراجعة أخطائي)").containsMatchIn(request) -> 3
                Regex("^(quiz me|test me|practice exam|create a practice exam|examen blanc|teste.moi|اختبرني|اختبار تدريبي)").containsMatchIn(request) -> 2
                else -> null
            }
        }
        private val papers = Regex("^(papers|articles|أبحاث)\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE)
        private val complex = Regex("compare|analy[sz]|explain|explique|قارن|حلل|اشرح", RegexOption.IGNORE_CASE)
    }

    suspend fun answer(
        question: String, mode: IntelligenceMode, consent: Boolean,
        sources: List<Pair<String, String>>, history: List<String>,
        providerReady: Boolean, connected: Boolean
    ): AcademicReply {
        require(accepts(question))
        currentCoroutineContext().ensureActive()
        val query = papers.matchEntire(question)?.groupValues?.get(2)
        val words = Regex("""[\p{L}\p{N}]{3,}""").findAll(question.lowercase()).take(40).map { it.value }.toSet()
        val ranked = sources.take(8).flatMap { (title, text) ->
            text.take(30000).splitToSequence(Regex("""\n+|(?<=[.!?؟])\s+""")).take(400)
                .map(String::trim).filter { it.length in 8..1500 }
                .map { line -> words.count { line.contains(it, true) } to "[$title] $line" }.toList()
        }.sortedByDescending { it.first }
        val matches = ranked.filter { it.first > 0 }
        val local = (if (question.contains(Regex("summari|résum|لخص|تلخيص", RegexOption.IGNORE_CASE))) ranked else matches)
            .take(6).joinToString("\n\n") { it.second }
        val useNetwork = consent && mode != IntelligenceMode.OFFLINE &&
            (mode == IntelligenceMode.ONLINE || query != null || local.isBlank() || complex.containsMatchIn(question))
        if (!useNetwork) return AcademicReply(local, Origin.LOCAL)
        if (!connected || (query == null && !providerReady)) return AcademicReply(local, Origin.FALLBACK)
        return try {
            currentCoroutineContext().ensureActive()
            val result = if (query != null) discover(query.take(300)) else remote(Json.write(mapOf(
                "question" to question,
                "history" to history.takeLast(4).map { it.take(600) },
                "sources" to ranked.take(8).map { it.second.take(1000) }
            )))
            when {
                result.isBlank() -> AcademicReply(local, Origin.FALLBACK)
                local.isBlank() || query != null -> AcademicReply(result, Origin.REMOTE)
                else -> AcademicReply("$local\n\n────\n\n$result", Origin.HYBRID)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AcademicReply(local, Origin.FALLBACK)
        }
    }
}
