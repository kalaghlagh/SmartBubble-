package com.example.academic

import androidx.room.*
import com.example.data.model.DocumentEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "subjects")
data class Subject(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String, val year: String = "", val semester: String = "", val archived: Boolean = false
)

@Entity(tableName = "subject_documents", primaryKeys = ["subjectId", "documentId"],
    foreignKeys = [
        ForeignKey(entity = Subject::class, parentColumns = ["id"], childColumns = ["subjectId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = DocumentEntity::class, parentColumns = ["id"], childColumns = ["documentId"], onDelete = ForeignKey.CASCADE)
    ], indices = [Index("documentId")])
data class Membership(
    val subjectId: String, val documentId: String,
    val chapter: String = "", val kind: String = "LECTURE", val version: String = ""
)

@Entity(tableName = "facts",
    foreignKeys = [ForeignKey(entity = Membership::class, parentColumns = ["subjectId","documentId"],
        childColumns = ["subjectId","documentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("subjectId", "documentId"), Index("key", unique = true)])
data class Fact(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowid") val rowId: Long = 0,
    val key: String, val subjectId: String, val documentId: String, val version: String,
    val locator: String, val excerpt: String, val language: String,
    val concept: String, val relation: String, val value: String, val confidence: Double,
    val status: String = "EXTRACTED"
)

@Fts4(contentEntity = Fact::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "fact_search")
data class SearchEntry(val concept: String, val excerpt: String, val value: String)

@Entity(tableName = "exposures", foreignKeys = [
    ForeignKey(entity = Fact::class, parentColumns = ["key"], childColumns = ["factKey"], onDelete = ForeignKey.CASCADE)
], indices = [Index("factKey"), Index("subjectId", "seen")])
data class Exposure(
    @PrimaryKey val id: String, val subjectId: String, val factKey: String, val concept: String,
    val fingerprint: String, val normalized: String, val family: String, val options: String,
    val seen: Long, val review: Boolean, val response: String? = null, val grade: Double? = null,
    val due: Long? = null, val intervalDays: Int = 0, val ease: Double = 2.5
)

@Entity(tableName = "academic_records", foreignKeys = [
    ForeignKey(entity = Subject::class, parentColumns = ["id"], childColumns = ["subjectId"], onDelete = ForeignKey.CASCADE)
], indices = [Index("subjectId", "kind")])
data class Record(
    @PrimaryKey val id: String = UUID.randomUUID().toString(), val subjectId: String,
    val kind: String, val body: String, val updated: Long = System.currentTimeMillis()
)

@Entity(tableName = "record_sources", primaryKeys = ["recordId", "factKey"], foreignKeys = [
    ForeignKey(entity = Record::class, parentColumns = ["id"], childColumns = ["recordId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = Fact::class, parentColumns = ["key"], childColumns = ["factKey"], onDelete = ForeignKey.CASCADE)
], indices = [Index("factKey")])
data class Dependency(val recordId: String, val factKey: String)

@Dao
interface AcademicDao {
    @Query("SELECT * FROM subjects ORDER BY archived, name COLLATE NOCASE") fun subjects(): Flow<List<Subject>>
    @Query("SELECT EXISTS(SELECT 1 FROM subjects WHERE id=:id AND archived=0)")
    suspend fun active(id: String): Boolean
    @Insert suspend fun create(subject: Subject)
    @Update suspend fun edit(subject: Subject)
    @Delete suspend fun remove(subject: Subject)
    @Query("SELECT * FROM subject_documents WHERE subjectId=:id") fun documents(id: String): Flow<List<Membership>>
    @Query("SELECT * FROM subject_documents WHERE subjectId=:id AND documentId=:doc") suspend fun membership(id: String, doc: String): Membership?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun attach(item: Membership)
    @Update suspend fun update(item: Membership)
    @Query("UPDATE subject_documents SET chapter=:chapter, kind=:kind WHERE subjectId=:id AND documentId=:doc")
    suspend fun describe(id: String, doc: String, chapter: String, kind: String)
    @Delete suspend fun detach(item: Membership)
    @Query("DELETE FROM facts WHERE subjectId=:id AND documentId=:doc") suspend fun clear(id: String, doc: String)
    @Insert suspend fun insert(facts: List<Fact>)
    @Update suspend fun review(fact: Fact)
    @Delete suspend fun remove(fact: Fact)
    @Query("SELECT * FROM facts WHERE subjectId=:id AND status IN ('PROPOSED','CONFLICT') LIMIT 50")
    fun proposals(id: String): Flow<List<Fact>>
    @Query("SELECT COUNT(*) FROM facts WHERE subjectId=:id") fun count(id: String): Flow<Int>
    @Query("SELECT * FROM facts WHERE subjectId=:id AND documentId=:doc AND locator IN (:pages) ORDER BY rowid LIMIT 1500")
    suspend fun pages(id:String,doc:String,pages:List<String>):List<Fact>
    @Query("SELECT * FROM facts WHERE subjectId=:id AND (:doc='' OR documentId=:doc) ORDER BY rowid LIMIT 3000")
    suspend fun facts(id: String, doc: String = ""): List<Fact>
    @Query("""SELECT f.* FROM facts f JOIN fact_search s ON f.rowid=s.rowid
        WHERE f.subjectId=:id AND fact_search MATCH :query ORDER BY f.confidence DESC LIMIT 100""")
    suspend fun search(id: String, query: String): List<Fact>
    @Query("SELECT * FROM exposures WHERE subjectId=:id ORDER BY seen DESC LIMIT 5000") fun exposures(id: String): Flow<List<Exposure>>
    @Query("SELECT * FROM facts WHERE `key` IN (:keys)") suspend fun byKeys(keys: List<String>): List<Fact>
    @Query("SELECT * FROM academic_records WHERE id=:id") suspend fun get(id: String): Record?
    @Query("SELECT COUNT(*) FROM facts WHERE subjectId=:subject AND `key` IN (:keys) AND status IN ('EXTRACTED','VERIFIED')")
    suspend fun owned(subject: String, keys: List<String>): Int
    @Query("SELECT * FROM exposures WHERE id=:id") suspend fun exposure(id: String): Exposure?
    @Query("SELECT * FROM exposures WHERE subjectId=:id AND concept=:concept AND grade IS NOT NULL ORDER BY seen DESC LIMIT 1")
    suspend fun last(id: String, concept: String): Exposure?
    @Upsert suspend fun log(items: List<Exposure>)
    @Query("DELETE FROM exposures WHERE subjectId=:id") suspend fun forget(id: String)
    @Query("SELECT * FROM academic_records WHERE subjectId=:id ORDER BY updated DESC LIMIT 100") fun records(id: String): Flow<List<Record>>
    @Upsert suspend fun save(record: Record)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun link(items: List<Dependency>)
    @Delete suspend fun remove(record: Record)
    @Query("DELETE FROM academic_records WHERE subjectId=:id AND kind IN ('EXAM','LESSON','PLAN')") suspend fun clearActivity(id: String)

    @Transaction
    suspend fun replace(original: Membership, version: String, facts: List<Fact>) {
        val current = membership(original.subjectId, original.documentId) ?: return
        check(current.version == original.version)
        require(facts.all { it.subjectId == current.subjectId && it.documentId == current.documentId && it.version == version })
        clear(current.subjectId, current.documentId)
        insert(facts)
        update(current.copy(version = version))
    }
}
