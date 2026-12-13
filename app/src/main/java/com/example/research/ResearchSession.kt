package com.example.research

import com.example.thesis.model.*
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class Paper(
    val id: String, val title: String, val provider: String,
    val doi: String = "", val authors: List<String> = emptyList(), val year: Int? = null,
    val venue: String = "", val abstractText: String = "", val type: String = "",
    val keywords: List<String> = emptyList(), val citations: Int? = null,
    val url: String = "", val openUrl: String = "", val open: Boolean? = null,
    val retrieved: Long = System.currentTimeMillis(), val verified: Boolean = false,
    val excerpt: String = "", val volume: String = "", val issue: String = "", val pages: String = "",
    val aliases: List<String> = emptyList(), val conflict: Boolean = false
)

data class Turn(val question: String, val answer: String = "", val sources: List<String> = emptyList(),
    val target: String? = null, val warning: String = "", val failed: Boolean = false)

data class Branch(val title: String, val depth: Int, val id: String = UUID.randomUUID().toString())

data class ResearchSession(
    val id: String = UUID.randomUUID().toString(),
    val project: String? = null, val topic: String = "", val language: String = "en",
    val level: AcademicLevel = AcademicLevel.MASTER, val discipline: String = "",
    val specialization: String = "", val questions: String = "", val objectives: String = "",
    val method: String = "", val requirements: String = "", val decisions: String = "",
    val data: String = "", val target: String? = null,
    val papers: List<Paper> = emptyList(), val evidence: List<String> = emptyList(),
    val turns: List<Turn> = emptyList(), val outline: List<Branch> = emptyList(),
    val proposed: List<Branch> = emptyList(), val branchId: String? = null,
    val selection: String = "", val style: String = "APA",
    val draft: String = "", val query: String = "", val cache: List<Paper> = emptyList(),
    val collapsed: List<String> = emptyList(),
    val updated: Long = System.currentTimeMillis()
) {
    companion object {
        fun start(project: String?, meta: ThesisMeta) = ResearchSession(project = project, topic = meta.title,
            language = meta.language, level = meta.level, discipline = meta.department, specialization = meta.specialization)
    }
}

// Private per-session snapshots, like the reformatting workspace. No credentials in snapshots.
class ResearchStore(private val root: File) {
    private val codec by lazy { Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build().adapter(ResearchSession::class.java) }
    private val lock = Mutex()

    private fun directory(project: String?) = File(root, project?.let {
        UUID.nameUUIDFromBytes(it.toByteArray()).toString()
    } ?: "planning")

    suspend fun save(session: ResearchSession) = withContext(Dispatchers.IO) {
        lock.withLock {
            val id = UUID.fromString(session.id).toString()
            val root = directory(session.project).apply { mkdirs() }
            val tmp = File(root, "$id.tmp")
            tmp.outputStream().use { out ->
                out.write(codec.toJson(session).toByteArray())
                out.fd.sync()
            }
            check(tmp.renameTo(File(root, "$id.json")))
        }
    }

    suspend fun sessions(project: String?) = withContext(Dispatchers.IO) {
        lock.withLock {
            directory(project).listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { file ->
                runCatching { codec.fromJson(file.readText()) }.getOrNull()
                    ?.takeIf { it.project == project && it.id == file.nameWithoutExtension }
            }.sortedByDescending { it.updated }
        }
    }
}
