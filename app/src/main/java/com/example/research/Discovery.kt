package com.example.research

import com.example.ai.providers.Json
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private fun Any?.obj() = Json.obj(this).orEmpty()
private fun Any?.array() = Json.arr(this).orEmpty()
private fun Any?.string() = (this as? String).orEmpty().trim()
private fun Any?.number() = (this as? Number)?.toInt()
fun doiKey(text: String) = text.trim().lowercase().removePrefix("doi:").trim()
    .removePrefix("https://doi.org/").removePrefix("http://doi.org/").removePrefix("https://dx.doi.org/")
fun validDoi(text: String) = Regex("""10\.\d{4,9}/[^\s<>"]+""").matches(doiKey(text))
private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFKD)
    .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

data class Search(val query: String, val author: String = "", val since: Int? = null, val until: Int? = null,
                  val oa: Boolean = false, val type: String = "", val page: Int = 1,
                  val relation: String = "", val seed: Paper? = null) {
    fun matches(p: Paper) = (!oa || p.open == true) && (since == null || (p.year ?: 0) >= since) &&
        (until == null || (p.year ?: Int.MAX_VALUE) <= until) &&
        (type.isBlank() || norm(p.type).contains(norm(type))) &&
        (author.isBlank() || p.authors.any { norm(it).contains(norm(author)) })

    fun score(p: Paper): Int {
        val words = norm(query).split(" ").filter { it.length > 1 }.distinct()
        val title = norm(p.title)
        val keys = norm(p.keywords.joinToString(" "))
        val abstract = norm(p.abstractText)
        return words.sumOf { w -> (if (title.contains(w)) 6 else 0) + (if (keys.contains(w)) 3 else 0) +
            (if (abstract.contains(w)) 2 else 0) } +
            ((p.year ?: 0) - 2015).coerceIn(0, 10) / 2 + (if (p.verified) 3 else 0) +
            (if (p.type.isNotBlank()) 1 else 0) + (p.citations ?: 0).coerceIn(0, 100) / 50
    }
}

object Papers {
    // Bibliographic feeds alternate SI unit spellings even for the very same DOI.
    // Normalize specific metric units, without fuzzy-matching different titles.
    private val metricUnit = Regex("""\b(nano|micro|milli|centi|kilo)metre(s?)\b""")
    private fun titleKey(value: String) = metricUnit.replace(norm(value)) {
        it.groupValues[1] + "meter" + it.groupValues[2]
    }

    fun parse(provider: String, body: String): List<Paper> {
        val root = requireNotNull(Json.obj(Json.parse(body)))
        val rows = root["results"] ?: root["data"] ?: root["papers"] ?: root["recommendedPapers"]
        return (rows?.array() ?: listOf(root)).mapNotNull { row ->
            val m = (row.obj()["citingPaper"] ?: row.obj()["citedPaper"] ?: row).obj()
            val id = (m["id"] ?: m["paperId"]).string().substringAfterLast('/')
            val title = m["title"].string()
            if (id.isBlank() || title.isBlank()) return@mapNotNull null
            val location = m["primary_location"].obj()
            val access = m["open_access"].obj()
            val journal = m["journal"].obj()
            val bib = m["biblio"].obj()
            val abstract = m["abstract"].string().ifBlank {
                m["abstract_inverted_index"].obj().flatMap { (word, offsets) ->
                    offsets.array().mapNotNull { n -> n.number()?.let { it to word } }
                }.sortedBy { it.first }.joinToString(" ") { it.second }
            }
            val authors = (m["authorships"] ?: m["authors"]).array().map {
                (it.obj()["author"].obj()["display_name"] ?: it.obj()["name"]).string()
            }.filter { it.isNotBlank() }
            val doi = doiKey((m["doi"] ?: m["externalIds"].obj()["DOI"]).string())
            val openUrl = (location["pdf_url"] ?: access["oa_url"] ?: m["openAccessPdf"].obj()["url"]).string()
            Paper("$provider:$id", title, provider, doi, authors,
                (m["publication_year"] ?: m["year"]).number(),
                (location["source"].obj()["display_name"] ?: journal["name"] ?: m["venue"]).string(),
                abstract.take(16000), m["type"].string().ifBlank { m["publicationTypes"].array().joinToString() },
                (m["keywords"] ?: m["fieldsOfStudy"]).array().map { it.obj()["display_name"].string().ifBlank { it.string() } },
                (m["cited_by_count"] ?: m["citationCount"]).number(),
                location["landing_page_url"].string().ifBlank { if (validDoi(doi)) "https://doi.org/$doi" else m["url"].string() },
                openUrl, (access["is_oa"] ?: m["isOpenAccess"]) as? Boolean ?: true.takeIf { openUrl.isNotBlank() },
                volume = (bib["volume"] ?: journal["volume"]).string(), issue = bib["issue"].string(),
                pages = journal["pages"].string().ifBlank { listOf(bib["first_page"],bib["last_page"]).map { it.string() }.filter { it.isNotEmpty() }.distinct().joinToString("–") })
        }
    }

    fun verify(p: Paper, body: String): Paper {
        val m = Json.parse(body).obj()["message"].obj()
        val ok = validDoi(p.doi) && doiKey(m["DOI"].string()) == doiKey(p.doi) &&
            titleKey(m["title"].array().firstOrNull().string()) == titleKey(p.title)
        return p.copy(verified = ok, conflict = !ok)
    }

    fun merge(input: List<Paper>): List<Paper> {
        val result = mutableListOf<Paper>()
        for (p in input) {
            val i = result.indexOfFirst { a ->
                a.id == p.id || p.id in a.aliases || a.id in p.aliases ||
                    (validDoi(p.doi) && doiKey(p.doi) == doiKey(a.doi)) ||
                    (p.year != null && p.year == a.year && titleKey(a.title) == titleKey(p.title) &&
                        p.authors.isNotEmpty() && a.authors.isNotEmpty() && norm(a.authors.first()) == norm(p.authors.first()))
            }
            if (i < 0) { result += p; continue }
            val a = result[i]
            val conflict = a.conflict || p.conflict || titleKey(a.title) != titleKey(p.title) ||
                (a.year != null && p.year != null && a.year != p.year) ||
                (validDoi(a.doi) && validDoi(p.doi) && doiKey(a.doi) != doiKey(p.doi))
            result[i] = a.copy(aliases = (a.aliases + p.aliases + p.id).distinct() - a.id,
                doi = a.doi.ifBlank { p.doi }, authors = a.authors.ifEmpty { p.authors },
                venue = a.venue.ifBlank { p.venue }, year = a.year ?: p.year,
                abstractText = a.abstractText.ifBlank { p.abstractText }, openUrl = a.openUrl.ifBlank { p.openUrl },
                open = if (p.open == true) true else a.open ?: p.open, citations = a.citations ?: p.citations,
                conflict = conflict, verified = !conflict && (a.verified || p.verified))
        }
        return result
    }
}

class ApiFailure(val status: Int, val waitSeconds: Long? = null) : IOException()

// Dedicated unauthenticated transport. No request logging, automatic redirects or cookies.
class AcademicHttp {
    private val client = OkHttpClient.Builder().addInterceptor(com.example.academic.NetworkBoundary).callTimeout(25, TimeUnit.SECONDS).followRedirects(false)
        .retryOnConnectionFailure(false).build()
    private val lock = Mutex()
    private val next = mutableMapOf<String,Long>()

    suspend fun get(url: HttpUrl, headers: Map<String,String>): String = lock.withLock {
        repeat(3) { attempt ->
            delay(((next[url.host] ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0))
            next[url.host] = System.currentTimeMillis() + 1100
            try {
                return@withLock suspendCancellableCoroutine<String> { continuation ->
                    val request = Request.Builder().url(url).header("User-Agent","SmartBubbleAcademic/1.0")
                    headers.forEach { (k,v) -> request.header(k,v) }
                    val call = client.newCall(request.build())
                    continuation.invokeOnCancellation { call.cancel() }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
                        override fun onResponse(call: Call, response: Response) {
                            try {
                                val text = response.use {
                                    if (!it.isSuccessful) throw ApiFailure(it.code, it.header("Retry-After")?.toLongOrNull())
                                    val src = requireNotNull(it.body).source()
                                    if (src.request(4_000_001)) throw ApiFailure(413)
                                    src.readUtf8()
                                }
                                continuation.resume(text)
                            } catch (e: Exception) { continuation.resumeWithException(e) }
                        }
                    })
                }
            } catch (e: IOException) {
                val code = (e as? ApiFailure)?.status
                if (code != null && code != 429 && code !in 500..599) throw e
                val wait = maxOf((e as? ApiFailure)?.waitSeconds ?: 0, 2L shl attempt)
                next[url.host] = System.currentTimeMillis() + wait * 1000
                if (attempt == 2 || wait > 8 || code == 429) throw e
            }
        }
        error("exhausted")
    }
}

data class DiscoveryResult(val papers: List<Paper>, val errors: List<String>)
class Discovery(private val get: suspend (HttpUrl, Map<String,String>) -> String = AcademicHttp()::get) {
    private val fields = "title,authors,year,abstract,venue,externalIds,isOpenAccess,openAccessPdf,citationCount,publicationTypes,fieldsOfStudy,url,journal"
    suspend fun search(q: Search, alexKey: String = "", scholarKey: String = ""): DiscoveryResult {
        val errors = mutableListOf<String>()
        val results = mutableListOf<Paper>()
        val doi = doiKey(q.query)
        val direct = validDoi(doi)
        val seed = q.seed
        suspend fun request(provider: String, path: String, params: Map<String,String>): String {
            val url = path.toHttpUrl().newBuilder()
            params.forEach { (k,v) -> url.addQueryParameter(k,v) }
            if (provider == "OpenAlex" && alexKey.isNotEmpty()) url.addQueryParameter("api_key",alexKey)
            val headers = if (provider == "S2" && scholarKey.isNotEmpty()) mapOf("x-api-key" to scholarKey) else emptyMap()
            return get(url.build(), headers)
        }
        for (provider in listOf("OpenAlex","S2")) {
            currentCoroutineContext().ensureActive()
            try {
                val sid = seed?.let { (it.aliases + it.id).firstOrNull { id -> id.startsWith("$provider:") }?.substringAfter(':') }
                val params = mutableMapOf<String,String>()
                val path = if (provider == "OpenAlex") {
                    val base = "https://api.openalex.org"
                    if (direct && seed == null) "$base/works/https://doi.org/$doi"
                    else {
                        val filters = mutableListOf<String>()
                        if (seed != null) {
                            if (sid == null) continue
                            filters += when(q.relation) { "citations" -> "cites:$sid"; "references" -> "cited_by:$sid"; else -> "related_to:$sid" }
                        } else if (q.query.isNotBlank()) params["search"] = q.query
                        if (q.author.isNotBlank()) {
                            val authors = Json.parse(request(provider,"$base/authors",mapOf("search" to q.author,"per_page" to "5"))).obj()["results"].array()
                            if (authors.isEmpty()) continue
                            filters += "author.id:" + authors.joinToString("|") { it.obj()["id"].string().substringAfterLast('/') }
                        }
                        q.since?.let { filters += "from_publication_date:$it-01-01" }
                        q.until?.let { filters += "to_publication_date:$it-12-31" }
                        if (q.oa) filters += "is_oa:true"
                        if (filters.isNotEmpty()) params["filter"] = filters.joinToString(",")
                        params["page"] = q.page.toString()
                        params["per_page"] = "10"
                        "$base/works"
                    }
                } else {
                    val base = "https://api.semanticscholar.org/graph/v1"
                    params["fields"] = fields
                    if (direct && seed == null) "$base/paper/DOI:$doi"
                    else {
                        params["limit"] = "10"
                        params["offset"] = ((q.page-1)*10).toString()
                        when {
                            seed != null -> {
                                val id = sid ?: seed.doi.takeIf(::validDoi)?.let { "DOI:$it" } ?: continue
                                if (q.relation == "related") {
                                    params.remove("offset")
                                    "https://api.semanticscholar.org/recommendations/v1/papers/forpaper/$id"
                                } else "$base/paper/$id/${q.relation}"
                            }
                            q.query.isBlank() -> {
                                val id = Json.parse(request(provider,"$base/author/search",mapOf("query" to q.author,"limit" to "1")))
                                    .obj()["data"].array().firstOrNull().obj()["authorId"].string()
                                if (id.isBlank()) continue
                                "$base/author/$id/papers"
                            }
                            else -> {
                                params["query"] = q.query
                                if (q.oa) params["openAccessPdf"] = ""
                                if (q.since != null || q.until != null) params["year"] = "${q.since ?: ""}-${q.until ?: ""}"
                                "$base/paper/search"
                            }
                        }
                    }
                }
                results += Papers.parse(provider, request(provider,path,params))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { errors += "$provider · ${(e as? ApiFailure)?.status ?: "—"}" }
        }
        return DiscoveryResult(Papers.merge(results).filter(q::matches).sortedByDescending(q::score), errors)
    }

    suspend fun verify(p: Paper): Paper {
        require(validDoi(p.doi))
        val url = "https://api.crossref.org/works".toHttpUrl().newBuilder().addPathSegment(doiKey(p.doi)).build()
        return Papers.verify(p, get(url, emptyMap()))
    }
}
