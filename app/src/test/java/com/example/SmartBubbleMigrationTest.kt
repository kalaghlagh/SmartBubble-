package com.example

import com.example.academic.*
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.SmartBubbleDatabase
import com.example.data.model.ChatMessageEntity
import com.example.data.model.ConversationEntity
import com.example.data.model.DocumentEntity
import com.example.data.model.ProviderEntity
import com.example.data.model.TemplateEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Verifies that existing on-device databases are opened/upgraded by the PRODUCTION database
 * configuration ([SmartBubbleDatabase.build]) without losing any user data.
 *
 * Each historical schema below is a frozen copy of the DDL Room generated for that version
 * (reconstructed from the entity classes at the commit that introduced the version). After
 * opening/migrating, Room validates the resulting schema against the compiled entities, so a
 * fixture that drifts from the real schema makes these tests fail.
 */
@RunWith(RobolectricTestRunner::class)
class SmartBubbleMigrationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbName = "migration-test.db"
    private var opened: SmartBubbleDatabase? = null

    @Before
    fun setUp() {
        context.deleteDatabase(dbName)
    }

    @After
    fun tearDown() {
        opened?.close()
        context.deleteDatabase(dbName)
    }

    // ---------------------------------------------------------------- frozen schemas

    private val documentsDdl =
        "CREATE TABLE IF NOT EXISTS `documents` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, " +
            "`fileType` TEXT NOT NULL, `filePath` TEXT NOT NULL, `fileSize` INTEGER NOT NULL, " +
            "`wordCount` INTEGER NOT NULL, `pageOrSlideCount` INTEGER NOT NULL, `templateId` TEXT, " +
            "`templateName` TEXT, `providerUsed` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
            "`isFavorite` INTEGER NOT NULL, `projectId` TEXT, `summary` TEXT NOT NULL, " +
            "`textContent` TEXT NOT NULL, `isOrchestratorVerified` INTEGER NOT NULL, PRIMARY KEY(`id`))"

    private val templatesV1Ddl =
        "CREATE TABLE IF NOT EXISTS `templates` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
            "`fileType` TEXT NOT NULL, `originalFilePath` TEXT NOT NULL, `profileJson` TEXT NOT NULL, " +
            "`isDefaultWord` INTEGER NOT NULL, `isDefaultPpt` INTEGER NOT NULL, " +
            "`isDefaultExcel` INTEGER NOT NULL, `isDefaultPdf` INTEGER NOT NULL, " +
            "`createdAt` INTEGER NOT NULL, `lastModified` INTEGER NOT NULL, `version` INTEGER NOT NULL, " +
            "`compatibilityStatus` TEXT NOT NULL, `thumbnailColorHex` TEXT NOT NULL, PRIMARY KEY(`id`))"

    private val templatesV2Ddl =
        "CREATE TABLE IF NOT EXISTS `templates` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
            "`fileType` TEXT NOT NULL, `originalFilePath` TEXT NOT NULL, `profileJson` TEXT NOT NULL, " +
            "`fileSize` INTEGER NOT NULL, `isDefaultWord` INTEGER NOT NULL, `isDefaultPpt` INTEGER NOT NULL, " +
            "`isDefaultExcel` INTEGER NOT NULL, `isDefaultPdf` INTEGER NOT NULL, " +
            "`createdAt` INTEGER NOT NULL, `lastModified` INTEGER NOT NULL, `version` INTEGER NOT NULL, " +
            "`compatibilityStatus` TEXT NOT NULL, `thumbnailColorHex` TEXT NOT NULL, PRIMARY KEY(`id`))"

    private val knowledgeSourcesV1Ddl =
        "CREATE TABLE IF NOT EXISTS `knowledge_sources` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
            "`sourceType` TEXT NOT NULL, `uriOrUrl` TEXT NOT NULL, `extractedText` TEXT NOT NULL, " +
            "`notebookReference` TEXT, `processingStatus` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
            "PRIMARY KEY(`id`))"

    private val providersDdl =
        "CREATE TABLE IF NOT EXISTS `ai_providers` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
            "`providerType` TEXT NOT NULL, `baseUrl` TEXT NOT NULL, `encryptedApiKey` TEXT NOT NULL, " +
            "`modelName` TEXT NOT NULL, `isDefault` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
            "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"

    private val chatMessagesDdl =
        "CREATE TABLE IF NOT EXISTS `chat_messages` (`id` TEXT NOT NULL, `sessionId` TEXT NOT NULL, " +
            "`isUser` INTEGER NOT NULL, `content` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, " +
            "`attachedDocId` TEXT, `attachedDocTitle` TEXT, `attachedDocType` TEXT, " +
            "`orchestratorNote` TEXT, PRIMARY KEY(`id`))"

    private val conversationsDdl =
        "CREATE TABLE IF NOT EXISTS `conversations` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, " +
            "`lastMessagePreview` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
            "PRIMARY KEY(`id`))"

    // ---------------------------------------------------------------- helpers

    private fun createRawDatabase(version: Int, vararg ddl: String, populate: (SQLiteDatabase) -> Unit) {
        val file = context.getDatabasePath(dbName)
        file.parentFile?.mkdirs()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            ddl.forEach { raw.execSQL(it) }
            populate(raw)
            raw.version = version
        } finally {
            raw.close()
        }
    }

    private fun SQLiteDatabase.insertRow(table: String, vararg pairs: Pair<String, Any?>) {
        val values = ContentValues()
        pairs.forEach { (k, v) ->
            when (v) {
                null -> values.putNull(k)
                is String -> values.put(k, v)
                is Int -> values.put(k, v)
                is Long -> values.put(k, v)
                is Boolean -> values.put(k, if (v) 1 else 0)
                else -> error("Unsupported value type for $k")
            }
        }
        check(insertOrThrow(table, null, values) != -1L)
    }

    private fun insertDocument(db: SQLiteDatabase, id: String, title: String, path: String) =
        db.insertRow(
            "documents", "id" to id, "title" to title, "fileType" to "DOCX", "filePath" to path,
            "fileSize" to 18_432L, "wordCount" to 312, "pageOrSlideCount" to 4, "templateId" to "tmpl-company-report",
            "templateName" to "Company Report Template", "providerUsed" to "OpenAI", "createdAt" to 1_700_000_000_000L,
            "isFavorite" to true, "projectId" to null, "summary" to "Generated by OpenAI • 18 KB",
            "textContent" to "تقرير ربع سنوي\nQuarterly report body", "isOrchestratorVerified" to true
        )

    private fun insertTemplateV1(db: SQLiteDatabase, id: String, name: String, type: String, path: String, defaultWord: Boolean) =
        db.insertRow(
            "templates", "id" to id, "name" to name, "fileType" to type, "originalFilePath" to path,
            "profileJson" to """{"templateId":"$id","name":"$name"}""", "isDefaultWord" to defaultWord,
            "isDefaultPpt" to false, "isDefaultExcel" to false, "isDefaultPdf" to false,
            "createdAt" to 1_690_000_000_000L, "lastModified" to 1_695_000_000_000L, "version" to 2,
            "compatibilityStatus" to "Compatible", "thumbnailColorHex" to "#1D52D8"
        )

    private fun insertTemplateV2(db: SQLiteDatabase, id: String, name: String, type: String, size: Long, defaultPpt: Boolean) =
        db.insertRow(
            "templates", "id" to id, "name" to name, "fileType" to type, "originalFilePath" to "/data/t/$id.pptx",
            "profileJson" to "{}", "fileSize" to size, "isDefaultWord" to false, "isDefaultPpt" to defaultPpt,
            "isDefaultExcel" to false, "isDefaultPdf" to false, "createdAt" to 1_690_000_000_000L,
            "lastModified" to 1_695_000_000_000L, "version" to 1, "compatibilityStatus" to "Partial",
            "thumbnailColorHex" to "#E05D26"
        )

    private fun insertMessage(db: SQLiteDatabase, id: String, session: String, isUser: Boolean, content: String, ts: Long) =
        db.insertRow(
            "chat_messages", "id" to id, "sessionId" to session, "isUser" to isUser, "content" to content,
            "timestamp" to ts, "attachedDocId" to null, "attachedDocTitle" to null, "attachedDocType" to null,
            "orchestratorNote" to null
        )

    private fun insertProvider(db: SQLiteDatabase, id: String, name: String, isDefault: Boolean) =
        db.insertRow(
            "ai_providers", "id" to id, "name" to name, "providerType" to "OpenAI-compatible",
            "baseUrl" to "https://example.invalid/v1", "encryptedApiKey" to "ZW5jcnlwdGVk", "modelName" to "model-x",
            "isDefault" to isDefault, "status" to "Ready", "createdAt" to 1_690_000_000_000L
        )

    private fun openProduction(): SmartBubbleDatabase =
        SmartBubbleDatabase.build(context, dbName).also { opened = it }

    private fun countRows(db: SmartBubbleDatabase, table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM `$table`").use { c ->
            c.moveToFirst(); c.getInt(0)
        }

    // ---------------------------------------------------------------- tests

    /** A user's current (v3) database is opened as-is: nothing is dropped, rewritten or reset. */
    @Test
    fun existingVersion3Database_opensWithAllUserDataIntact() = runBlocking {
        createRawDatabase(
            3, documentsDdl, templatesV2Ddl, providersDdl, chatMessagesDdl, conversationsDdl
        ) { db ->
            insertDocument(db, "doc-1", "تقرير الربع الأول.docx", "/data/generated_docs/a.docx")
            insertDocument(db, "doc-2", "Board Minutes.docx", "/data/generated_docs/b.docx")
            insertTemplateV2(db, "user-tpl-1", "قالب العرض", "PPTX", 2_202_009L, defaultPpt = true)
            insertProvider(db, "p-user", "My Provider", isDefault = true)
            db.insertRow(
                "conversations", "id" to "conv-1", "title" to "خطة المشروع",
                "lastMessagePreview" to "Draft the plan", "updatedAt" to 1_700_000_100_000L,
                "createdAt" to 1_700_000_000_000L
            )
            insertMessage(db, "m-1", "conv-1", true, "Draft the plan", 1_700_000_000_000L)
            insertMessage(db, "m-2", "conv-1", false, "Here is the plan", 1_700_000_100_000L)
        }

        val db = openProduction()

        val docs = db.documentDao().getAllDocuments().first()
        assertEquals(setOf("doc-1", "doc-2"), docs.map { it.id }.toSet())
        assertEquals("تقرير الربع الأول.docx", db.documentDao().getDocumentById("doc-1")?.title)
        assertTrue(db.documentDao().getDocumentById("doc-1")!!.isFavorite)

        val template = db.templateDao().getTemplateById("user-tpl-1")
        assertNotNull(template)
        assertEquals("قالب العرض", template!!.name)
        assertEquals(2_202_009L, template.fileSize)
        assertTrue(template.isDefaultPpt)

        assertEquals("My Provider", db.providerDao().getDefaultProvider()?.name)
        assertEquals("خطة المشروع", db.conversationDao().getConversationById("conv-1")?.title)
        assertEquals(2, db.chatDao().getMessagesForSession("conv-1").first().size)
    }

    /** v3 -> v4: Thesis Builder tables are created; all existing data is kept and the new tables work. */
    @Test
    fun migrateFromVersion3_addsThesisTablesAndKeepsData() = runBlocking {
        createRawDatabase(3, documentsDdl, templatesV2Ddl, providersDdl, chatMessagesDdl, conversationsDdl) { db ->
            insertDocument(db, "doc-1", "Report.docx", "/data/generated_docs/a.docx")
            insertTemplateV2(db, "tpl-1", "Deck", "PPTX", 10L, defaultPpt = true)
            insertProvider(db, "p-1", "Mine", isDefault = true)
            insertMessage(db, "m-1", "conv-1", true, "hello", 1_000L)
        }
        val db = openProduction() // Room validates the migrated schema against the entities
        assertEquals("Report.docx", db.documentDao().getDocumentById("doc-1")?.title)
        assertTrue(db.templateDao().getTemplateById("tpl-1")!!.isDefaultPpt)
        assertEquals("Mine", db.providerDao().getDefaultProvider()?.name)
        assertEquals(1, countRows(db, "chat_messages"))
        assertEquals(0, countRows(db, "thesis_projects"))
        db.thesisDao().insertProject(
            com.example.data.model.ThesisProjectEntity(
                "t-1", "Thesis", "MASTER", "ar", "", "", "", "", "", "", "", "", "", "", null, null, true, null, 0, 1L, 1L
            )
        )
        assertEquals("Thesis", db.thesisDao().project("t-1")?.title)
    }

    /** Frozen v4 Thesis Builder DDL (as created by MIGRATION_3_4). */
    private val thesisV4Ddl = arrayOf(
        "CREATE TABLE IF NOT EXISTS `thesis_projects` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `level` TEXT NOT NULL, " +
            "`language` TEXT NOT NULL, `studentName` TEXT NOT NULL, `university` TEXT NOT NULL, `faculty` TEXT NOT NULL, " +
            "`department` TEXT NOT NULL, `specialization` TEXT NOT NULL, `supervisor` TEXT NOT NULL, `coSupervisor` TEXT NOT NULL, " +
            "`academicYear` TEXT NOT NULL, `juryMembers` TEXT NOT NULL, `extraMetadata` TEXT NOT NULL, `logoAssetId` TEXT, " +
            "`templateId` TEXT, `aiAssist` INTEGER NOT NULL, `currentRevisionId` TEXT, `currentRevisionNumber` INTEGER NOT NULL, " +
            "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `thesis_sections` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `parentId` TEXT, " +
            "`kind` TEXT NOT NULL, `title` TEXT NOT NULL, `position` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE INDEX IF NOT EXISTS `index_thesis_sections_projectId` ON `thesis_sections` (`projectId`)",
        "CREATE TABLE IF NOT EXISTS `thesis_elements` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `sectionId` TEXT NOT NULL, " +
            "`type` TEXT NOT NULL, `position` INTEGER NOT NULL, `text` TEXT NOT NULL, `data` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, " +
            "PRIMARY KEY(`id`))",
        "CREATE INDEX IF NOT EXISTS `index_thesis_elements_projectId` ON `thesis_elements` (`projectId`)",
        "CREATE INDEX IF NOT EXISTS `index_thesis_elements_sectionId` ON `thesis_elements` (`sectionId`)",
        "CREATE TABLE IF NOT EXISTS `thesis_assets` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `originalName` TEXT NOT NULL, " +
            "`path` TEXT NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `mimeType` TEXT NOT NULL, " +
            "`sizeBytes` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE INDEX IF NOT EXISTS `index_thesis_assets_projectId` ON `thesis_assets` (`projectId`)",
        "CREATE TABLE IF NOT EXISTS `thesis_revisions` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `number` INTEGER NOT NULL, " +
            "`source` TEXT NOT NULL, `summary` TEXT NOT NULL, `snapshotPath` TEXT NOT NULL, `snapshotHash` TEXT NOT NULL, " +
            "`restoredFrom` INTEGER, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE INDEX IF NOT EXISTS `index_thesis_revisions_projectId` ON `thesis_revisions` (`projectId`)",
        "CREATE TABLE IF NOT EXISTS `thesis_proposals` (`id` TEXT NOT NULL, `projectId` TEXT NOT NULL, `baseRevisionId` TEXT, " +
            "`source` TEXT NOT NULL, `kind` TEXT NOT NULL, `status` TEXT NOT NULL, `request` TEXT NOT NULL, `payload` TEXT NOT NULL, " +
            "`targetHashes` TEXT NOT NULL, `explanation` TEXT NOT NULL, `warnings` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
            "`decidedAt` INTEGER, PRIMARY KEY(`id`))",
        "CREATE INDEX IF NOT EXISTS `index_thesis_proposals_projectId` ON `thesis_proposals` (`projectId`)"
    )

    /** v4 -> v5: existing thesis projects and sections keep their data; new columns get defaults and work. */
    @Test
    fun migrateFromVersion4_keepsThesisDataAndAddsColumns() = runBlocking {
        createRawDatabase(4, documentsDdl, templatesV2Ddl, providersDdl, chatMessagesDdl, conversationsDdl, *thesisV4Ddl) { db ->
            insertDocument(db, "doc-1", "Report.docx", "/data/generated_docs/a.docx")
            db.insertRow(
                "thesis_projects", "id" to "t-1", "title" to "مذكرة", "level" to "MASTER", "language" to "ar", "studentName" to "Amina",
                "university" to "U", "faculty" to "", "department" to "", "specialization" to "", "supervisor" to "S", "coSupervisor" to "",
                "academicYear" to "2025-2026", "juryMembers" to "", "extraMetadata" to "", "logoAssetId" to null, "templateId" to null,
                "aiAssist" to 1, "currentRevisionId" to null, "currentRevisionNumber" to 0, "createdAt" to 1L, "updatedAt" to 2L
            )
            db.insertRow("thesis_sections", "id" to "s-1", "projectId" to "t-1", "parentId" to null, "kind" to "INTRODUCTION",
                "title" to "مقدمة عامة", "position" to 0, "enabled" to 1)
            db.insertRow("thesis_elements", "id" to "e-1", "projectId" to "t-1", "sectionId" to "s-1", "type" to "PARAGRAPH",
                "position" to 0, "text" to "نص المقدمة", "data" to "", "updatedAt" to 1L)
        }
        val db = openProduction() // Room validates the migrated schema against the entities
        assertEquals("Report.docx", db.documentDao().getDocumentById("doc-1")?.title)
        val p = db.thesisDao().project("t-1")!!
        assertEquals("مذكرة", p.title)
        assertEquals("Amina", p.studentName)
        assertEquals("", p.subtitle)
        assertEquals("", p.studentId)
        // v7 columns: table of contents depth and page numbering defaults.
        assertEquals(3, p.tocDepth)
        assertFalse(p.frontMatterRoman)
        assertEquals(1, p.mainPageStart)
        val sections = db.thesisDao().sections("t-1")
        assertEquals("مقدمة عامة", sections.single().title)
        assertFalse(sections.single().completed)
        assertEquals("", sections.single().description)
        assertEquals("نص المقدمة", db.thesisDao().elements("t-1").single().text)
        db.thesisDao().upsertSections(listOf(sections.single().copy(completed = true, description = "Draft")))
        assertTrue(db.thesisDao().sections("t-1").single().completed)
        db.thesisDao().updateProject(p.copy(subtitle = "Étude", studentId = "42", submissionDate = "2026-06-15"))
        assertEquals("Étude", db.thesisDao().project("t-1")!!.subtitle)
    }

    /** v5 -> v6 (Smart Templates): templates and documents keep their data; defaults and favorites work. */
    @Test
    fun migrateFromVersion5_addsSmartTemplatesAndKeepsData() = runBlocking {
        val thesisV5 = thesisV4Ddl + arrayOf(
            "ALTER TABLE `thesis_sections` ADD COLUMN `completed` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `thesis_sections` ADD COLUMN `description` TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE `thesis_projects` ADD COLUMN `subtitle` TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE `thesis_projects` ADD COLUMN `studentId` TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE `thesis_projects` ADD COLUMN `submissionDate` TEXT NOT NULL DEFAULT ''"
        )
        createRawDatabase(5, documentsDdl, templatesV2Ddl, providersDdl, chatMessagesDdl, conversationsDdl, *thesisV5) { db ->
            insertDocument(db, "doc-1", "رسالة توصية.docx", "/data/generated_docs/a.docx")
            insertTemplateV2(db, "tpl-1", "Letterhead", "DOCX", 10L, defaultPpt = false)
        }
        val db = openProduction() // Room validates the migrated schema against the entities
        val doc = db.documentDao().getDocumentById("doc-1")!!
        assertEquals("رسالة توصية.docx", doc.title)
        assertEquals(null, doc.documentKind)
        assertEquals(null, doc.contentJson)
        val tpl = db.templateDao().getTemplateById("tpl-1")!!
        assertEquals("Letterhead", tpl.name)
        assertEquals(null, tpl.subcategoryId)
        // The new tables and columns work.
        val dao = db.smartTemplateDao()
        dao.classify("tpl-1", "letters", "letters.recommendation")
        dao.setDefault(com.example.data.model.TemplateDefaultEntity("letters.recommendation", "tpl-1"))
        dao.setDefault(com.example.data.model.TemplateDefaultEntity("letters", "builtin.letters.formal"))
        dao.addFavorite(com.example.data.model.TemplateFavoriteEntity("builtin.reports.modern"))
        assertEquals("letters.recommendation", db.templateDao().getTemplateById("tpl-1")!!.subcategoryId)
        assertEquals(mapOf("letters.recommendation" to "tpl-1", "letters" to "builtin.letters.formal"), dao.defaults().associate { it.scopeId to it.templateId })
        assertEquals(listOf("builtin.reports.modern"), dao.favorites().map { it.templateId })
        db.documentDao().insertDocument(doc.copy(id = "doc-2", documentKind = "letters.recommendation", contentJson = "{}", sourceRequest = "r", documentLanguage = "ar"))
        assertEquals("letters.recommendation", db.documentDao().getDocumentById("doc-2")!!.documentKind)
    }

    /**
     * v7 -> v8 (Agent): only the agent_tasks table is added. Conversations, messages, providers and
     * documents written before the update stay exactly as they were, and the Agent's checkpoints work.
     */
    @Test
    fun migrateFromVersion7_addsAgentTasksAndKeepsConversations() = runBlocking {
        val thesisV7 = thesisV4Ddl + arrayOf(
            "ALTER TABLE `thesis_sections` ADD COLUMN `completed` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `thesis_sections` ADD COLUMN `description` TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE `thesis_projects` ADD COLUMN `subtitle` TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE `thesis_projects` ADD COLUMN `studentId` TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE `thesis_projects` ADD COLUMN `submissionDate` TEXT NOT NULL DEFAULT ''",
            // v6
            "ALTER TABLE `templates` ADD COLUMN `categoryId` TEXT",
            "ALTER TABLE `templates` ADD COLUMN `subcategoryId` TEXT",
            "ALTER TABLE `documents` ADD COLUMN `documentKind` TEXT",
            "ALTER TABLE `documents` ADD COLUMN `contentJson` TEXT",
            "ALTER TABLE `documents` ADD COLUMN `sourceRequest` TEXT",
            "ALTER TABLE `documents` ADD COLUMN `documentLanguage` TEXT",
            "CREATE TABLE IF NOT EXISTS `template_defaults` (`scopeId` TEXT NOT NULL, `templateId` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`scopeId`))",
            "CREATE TABLE IF NOT EXISTS `template_favorites` (`templateId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`templateId`))",
            // v7
            "ALTER TABLE `thesis_projects` ADD COLUMN `tocDepth` INTEGER NOT NULL DEFAULT 3",
            "ALTER TABLE `thesis_projects` ADD COLUMN `frontMatterRoman` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `thesis_projects` ADD COLUMN `mainPageStart` INTEGER NOT NULL DEFAULT 1"
        )
        createRawDatabase(7, documentsDdl, templatesV2Ddl, providersDdl, chatMessagesDdl, conversationsDdl, *thesisV7) { db ->
            insertProvider(db, "p-1", "My OpenAI", isDefault = true)
            insertProvider(db, "p-2", "My Claude", isDefault = false)
            db.insertRow(
                "conversations", "id" to "conv-1", "title" to "Plan de thèse",
                "lastMessagePreview" to "Here is the plan", "updatedAt" to 1_700_000_100_000L,
                "createdAt" to 1_700_000_000_000L
            )
            insertMessage(db, "m-1", "conv-1", true, "اكتب خطة", 1_700_000_000_000L)
            insertMessage(db, "m-2", "conv-1", false, "Here is the plan", 1_700_000_100_000L)
            insertDocument(db, "doc-1", "Plan.docx", "/data/generated_docs/plan.docx")
        }

        val db = openProduction() // runs 7 -> 8; Room validates the schema against the entities

        assertEquals("Plan de thèse", db.conversationDao().getConversationById("conv-1")?.title)
        assertEquals(listOf("اكتب خطة", "Here is the plan"), db.chatDao().getMessagesForSession("conv-1").first().map { it.content })
        assertEquals("My OpenAI", db.providerDao().getDefaultProvider()?.name)
        assertEquals(2, countRows(db, "ai_providers"))
        assertEquals("Plan.docx", db.documentDao().getDocumentById("doc-1")?.title)
        assertEquals(0, countRows(db, "agent_tasks"))

        // The new table stores and finds task checkpoints.
        val dao = db.agentTaskDao()
        dao.upsert(com.example.data.model.AgentTaskEntity("t-1", "conv-1", "PAUSED", "{}", 1L, 2L))
        dao.upsert(com.example.data.model.AgentTaskEntity("t-2", "conv-1", "COMPLETED", "{}", 3L, 4L))
        assertEquals(listOf("t-1", "t-2"), dao.forSession("conv-1").map { it.id })
        assertEquals(listOf("t-1"), dao.unfinished().map { it.id })
        dao.upsert(com.example.data.model.AgentTaskEntity("t-1", "conv-1", "CANCELLED", "{}", 1L, 5L))
        assertEquals(emptyList<String>(), dao.unfinished().map { it.id })

        // Clearing a conversation removes its task records too, never other data.
        com.example.data.db.ConversationCleaner(db).clearConversation("conv-1", "New Conversation")
        assertEquals(0, countRows(db, "agent_tasks"))
        assertEquals(2, countRows(db, "ai_providers"))
        assertEquals("Plan.docx", db.documentDao().getDocumentById("doc-1")?.title)
    }

    /** Data written through Room survives closing and reopening with the production config. */
    @Test
    fun roomCreatedDatabase_survivesReopen() = runBlocking {
        SmartBubbleDatabase.build(context, dbName).apply {
            templateDao().insertTemplate(
                TemplateEntity(
                    id = "t-user", name = "Letterhead", fileType = "DOCX",
                    originalFilePath = "/data/t/letterhead.docx", profileJson = "{}",
                    fileSize = 4096L, isDefaultWord = true
                )
            )
            documentDao().insertDocument(
                DocumentEntity(
                    id = "d-user", title = "Notes.docx", fileType = "DOCX", filePath = "/data/d/notes.docx",
                    fileSize = 1024L, wordCount = 10, pageOrSlideCount = 1, providerUsed = "OpenAI"
                )
            )
            providerDao().insertProvider(
                ProviderEntity(
                    id = "p-1", name = "Custom", providerType = "OpenAI", baseUrl = "https://x.invalid",
                    encryptedApiKey = "k", modelName = "m", isDefault = true
                )
            )
            conversationDao().insertConversation(ConversationEntity(id = "c-1", title = "Chat"))
            chatDao().insertMessage(ChatMessageEntity(id = "m-1", sessionId = "c-1", isUser = true, content = "hi"))
            close()
        }

        val db = openProduction()
        assertEquals("Letterhead", db.templateDao().getTemplateById("t-user")?.name)
        assertEquals("Notes.docx", db.documentDao().getDocumentById("d-user")?.title)
        assertEquals("Custom", db.providerDao().getDefaultProvider()?.name)
        assertEquals("Chat", db.conversationDao().getConversationById("c-1")?.title)
        assertEquals(1, db.chatDao().getMessagesForSession("c-1").first().size)
    }

    /** v1 -> v3: templates gain fileSize, chat history gets conversations, legacy table is kept. */
    @Test
    fun migrateFromVersion1_preservesAllData() = runBlocking {
        createRawDatabase(1, documentsDdl, templatesV1Ddl, knowledgeSourcesV1Ddl, chatMessagesDdl) { db ->
            insertDocument(db, "doc-v1", "Legacy Report.docx", "/data/generated_docs/legacy.docx")
            insertTemplateV1(db, "tpl-v1", "Contract Template", "DOCX", "/data/t/contract.docx", defaultWord = true)
            db.insertRow(
                "knowledge_sources", "id" to "ks-1", "name" to "Policy PDF", "sourceType" to "PDF",
                "uriOrUrl" to "content://docs/policy.pdf", "extractedText" to "Policy text",
                "notebookReference" to null, "processingStatus" to "Synced", "createdAt" to 1_680_000_000_000L
            )
            insertMessage(db, "a1", "session-a", true, "اكتب لي تقريراً عن المبيعات", 1_000L)
            insertMessage(db, "a2", "session-a", false, "إليك التقرير المطلوب", 2_000L)
            insertMessage(db, "b1", "session-b", false, "Welcome!", 5_000L)
        }

        val db = openProduction()

        assertEquals("Legacy Report.docx", db.documentDao().getDocumentById("doc-v1")?.title)

        val tpl = db.templateDao().getTemplateById("tpl-v1")!!
        assertEquals("Contract Template", tpl.name)
        assertTrue(tpl.isDefaultWord)
        assertEquals(0L, tpl.fileSize) // unknown until backfilled from the file at start-up
        assertEquals(2, tpl.version)

        // Unused legacy table and its data are preserved, not dropped.
        assertEquals(1, countRows(db, "knowledge_sources"))

        assertEquals(0, countRows(db, "ai_providers"))

        val a = db.conversationDao().getConversationById("session-a")!!
        assertEquals("اكتب لي تقريراً عن المبيعات", a.title)
        assertEquals("إليك التقرير المطلوب", a.lastMessagePreview)
        assertEquals(1_000L, a.createdAt)
        assertEquals(2_000L, a.updatedAt)

        // A session with no user message gets the generic title (auto-renamed on next prompt).
        assertEquals("New Conversation", db.conversationDao().getConversationById("session-b")!!.title)
        assertEquals(3, countRows(db, "chat_messages"))
    }

    /** v2 -> v3: providers and templates untouched, conversations created from history. */
    @Test
    fun migrateFromVersion2_preservesAllData() = runBlocking {
        createRawDatabase(2, documentsDdl, templatesV2Ddl, providersDdl, chatMessagesDdl) { db ->
            insertDocument(db, "doc-v2", "Q3 Budget.docx", "/data/generated_docs/q3.docx")
            insertTemplateV2(db, "tpl-v2", "Pitch Deck", "PPTX", 2_202_009L, defaultPpt = true)
            insertProvider(db, "p-a", "Primary", isDefault = true)
            insertProvider(db, "p-b", "Secondary", isDefault = false)
            insertMessage(
                db, "x1", "session-x", true,
                "Please write a very long request that is definitely longer than thirty-two characters", 10L
            )
        }

        val db = openProduction()

        assertEquals("Q3 Budget.docx", db.documentDao().getDocumentById("doc-v2")?.title)
        val tpl = db.templateDao().getTemplateById("tpl-v2")!!
        assertEquals(2_202_009L, tpl.fileSize)
        assertTrue(tpl.isDefaultPpt)
        assertEquals(2, db.providerDao().getAllProviders().first().size)
        assertEquals("Primary", db.providerDao().getDefaultProvider()?.name)

        val conv = db.conversationDao().getConversationById("session-x")!!
        assertEquals(32, conv.title.length)
        assertEquals(1, db.chatDao().getMessagesForSession("session-x").first().size)
    }

    /**
     * A database the app cannot migrate (here: a newer version, i.e. a downgrade) must fail
     * loudly and leave the user's data on disk untouched instead of silently wiping it.
     */
    @Test
    fun unmigratableDatabase_failsWithoutDeletingData() {
        createRawDatabase(
            99, documentsDdl, templatesV2Ddl, providersDdl, chatMessagesDdl, conversationsDdl
        ) { db ->
            insertDocument(db, "doc-keep", "Keep me.docx", "/data/generated_docs/keep.docx")
        }

        val db = openProduction()
        try {
            db.openHelper.writableDatabase
            fail("Opening a database without a migration path must throw instead of wiping data")
        } catch (expected: IllegalStateException) {
            // expected: no destructive fallback
        } finally {
            db.close()
            opened = null
        }

        val raw = SQLiteDatabase.openDatabase(
            context.getDatabasePath(dbName).path, null, SQLiteDatabase.OPEN_READONLY
        )
        raw.use {
            it.rawQuery("SELECT title FROM documents WHERE id = 'doc-keep'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Keep me.docx", c.getString(0))
            }
            assertEquals(99, it.version)
        }
    }
    @Test fun upgrade8PreservesFilesAndInvalidatesOnlyDependentWork() = runBlocking {
        val schema = java.io.File("schemas/com.example.data.db.SmartBubbleDatabase/8.json")
        val entities = org.json.JSONObject(schema.readText()).getJSONObject("database").getJSONArray("entities")
        val ddl = buildList {
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                fun sql(obj: org.json.JSONObject) = obj.getString("createSql")
                    .replace("$" + "{TABLE_NAME}", entity.getString("tableName"))
                add(sql(entity))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) add(sql(indices.getJSONObject(j)))
            }
        }
        createRawDatabase(8, *ddl.toTypedArray()) {
            insertDocument(it, "d", "Physics", "/original")
            insertDocument(it, "x", "History", "/other")
        }
        val db = openProduction()
        val dao = db.academicDao()
        val file = db.documentDao().getDocumentById("d")!!
        assertEquals("Physics", file.title)
        for ((id, doc) in listOf("a" to "d", "b" to "d", "c" to "x")) {
            dao.create(Subject(id, id))
            val item = Membership(id, doc)
            dao.attach(item)
            dao.replace(item, "1", listOf(Fact(0, id, id, doc, "1", "1", "Energy is work",
                "en", "Energy", "DEFINITION", "work", 0.9)))
            dao.save(com.example.academic.Record(id, id, "LESSON", "Energy"))
            dao.link(listOf(Dependency(id, id)))
            assertEquals(id, dao.search(id, "energy").single().key)
        }
        dao.detach(dao.membership("a", "d")!!)
        assertTrue(dao.records("a").first().isEmpty())
        assertEquals(1, dao.records("b").first().size)
        db.documentDao().updateDocument(file.copy(title = "Mechanics"))
        assertEquals(1, dao.search("b", "energy").size)
        db.documentDao().updateDocument(file.copy(textContent = "Changed"))
        assertTrue(dao.search("b", "energy").isEmpty())
        assertTrue(dao.records("b").first().isEmpty())
        assertEquals("", dao.membership("b", "d")!!.version)
        db.documentDao().deleteDocument(file)
        assertTrue(dao.documents("b").first().isEmpty())
        assertEquals(1, dao.search("c", "energy").size)
        dao.remove(Subject("c", "c"))
        assertTrue(dao.search("c", "energy").isEmpty())
        assertNotNull(db.documentDao().getDocumentById("x"))
    }
}
