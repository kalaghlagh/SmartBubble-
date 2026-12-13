package com.example.academic

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.core.content.edit
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import com.example.MainActivity
import com.example.R
import com.example.data.model.DocumentEntity
import com.example.document.model.WordDocumentModel
import com.example.document.model.WordSection
import com.example.ui.AppNavTab
import com.example.ui.SmartBubbleViewModel
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

enum class AcademicRole(val actions: List<Int>) {
    STUDENT(listOf(0,1,2,3,4,5)), TEACHER(listOf(2,4,0,1,3,5)), RESEARCHER(listOf(5,1,0,4,2,3))
}

data class SharedMaterial(val text: String, val uri: Uri?) {
    companion object {
        @Suppress("DEPRECATION")
        fun from(intent: Intent, ownAuthority: String): SharedMaterial? {
            if (intent.action !in listOf(Intent.ACTION_SEND,Intent.ACTION_VIEW)) return null
            val uri = if (intent.action == Intent.ACTION_VIEW) intent.data else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (uri != null && (uri.scheme != "content" || uri.authority.isNullOrBlank() ||
                    uri.authority?.substringAfterLast('@') == ownAuthority)) return null
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(60000)?.toString().orEmpty()
            return if (text.isBlank() && uri == null) null else SharedMaterial(text,uri)
        }
    }
}

suspend fun saveNotes(context: Context, vm: SmartBubbleViewModel, subject: Subject, title: String, body: String) =
    withContext(Dispatchers.IO) {
        require(body.isNotBlank() && body.length <= 60000)
        val id = UUID.randomUUID().toString()
        val file = File(context.filesDir,"generated_docs/$id.docx")
        val link = Membership(subject.id,id)
        val version = digest(body)
        val facts = Knowledge.extract(link,version,listOf(Page("",body)),vm.appLanguage.value)
        require(facts.isNotEmpty())
        val name = title.trim().take(120).ifBlank { subject.name }
        try {
            com.example.document.docx.DocxEngine().generateDocx(word(name,body),file)
            vm.database.withTransaction {
                vm.database.documentDao().insertDocument(DocumentEntity(id,name,"DOCX",file.path,file.length(),
                    body.split(Regex("\\s+")).size,1,providerUsed="",textContent=body))
                val dao = vm.database.academicDao()
                dao.attach(link)
                dao.replace(link,version,facts)
            }
        } finally {
            withContext(NonCancellable) {
                if (vm.database.documentDao().getDocumentById(id) == null) file.delete()
            }
        }
    }

fun word(title: String, body: String) = WordDocumentModel(title=title,
    sections=listOf(WordSection("", paragraphs=body.lines())))

@Composable
fun SharedReview(vm: SmartBubbleViewModel, material: SharedMaterial, close: () -> Unit) {
    val subjects by remember { vm.database.academicDao().subjects() }.collectAsState(emptyList())
    var id by remember { mutableStateOf("") }
    val subject = subjects.find { it.id == id }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var error by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest=close, title={ Text(stringResource(R.string.study_share)) },
        text={ Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(material.text.take(600))
            material.uri?.let { Text(it.lastPathSegment.orEmpty().takeLast(100)) }
            Choose(listOf(stringResource(R.string.ac_none))+subjects.map { it.name },
                subjects.indexOf(subject)+1) { id = subjects.getOrNull(it-1)?.id.orEmpty() }
            if (error) Text(stringResource(R.string.ac_error))
            if (saving) LinearProgressIndicator()
            if (!saving && (material.uri != null || subject != null)) Action(R.string.ac_save) {
                scope.launch {
                    saving = true
                    try {
                        if (material.uri != null) vm.importFilesToLibrary(listOf(material.uri),subjectId=subject?.id)
                        else saveNotes(context,vm,requireNotNull(subject),material.text.lineSequence().first(),material.text)
                        vm.setNavTab(AppNavTab.LIBRARY)
                        close()
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = true }
                    finally { saving = false }
                }
            }
        } },
        confirmButton={ TextButton(enabled = !saving,onClick={
            vm.academicSubject.value = id
            material.uri?.let { vm.importFilesToLibrary(listOf(it),forAgent=true) }
            if (material.text.isNotBlank()) vm.dictatedText.value = material.text.take(24000)
            vm.setNavTab(AppNavTab.CHAT)
            close()
        }) { Text(stringResource(R.string.ac_agent)) } },
        dismissButton={ TextButton(onClick=close) { Text(stringResource(R.string.ac_cancel)) } })
}

@Composable
fun ProfileOptions(vm: SmartBubbleViewModel) {
    val role by vm.academicRole.collectAsState()
    val ctx = LocalContext.current
    val prefs = vm.academicPrefs
    Text(stringResource(R.string.ac_profile))
    Choose(labels(R.string.study_roles),role.ordinal) {
        vm.academicRole.value = AcademicRole.entries[it]
        prefs.edit { putInt("role",it) }
    }
    var auto by remember { mutableStateOf(prefs.getBoolean("autoIndex",false)) }
    FilterChip(auto,{ auto = !auto; prefs.edit { putBoolean("autoIndex",auto) } },
        { Text(stringResource(R.string.study_index_auto)) })
    val usage by produceState<Long?>(null) {
        value = withContext(Dispatchers.IO) {
            listOf(ctx.filesDir,ctx.noBackupFilesDir,ctx.getDatabasePath("smart_bubble_db").parentFile)
                .filterNotNull().distinct().sumOf { root -> root.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        }
    }
    usage?.let { Text(stringResource(R.string.study_storage)+" · "+it/1048576) }
    if (Build.VERSION.SDK_INT >= 30) {
        var enabled by remember { mutableStateOf(prefs.getBoolean("bubble",false)) }
        var failed by remember { mutableStateOf(false) }
        fun configure(show: Boolean) {
            failed = runCatching { Bubble.configure(ctx,show) }.isFailure
            if (!failed) {
                enabled = show
                prefs.edit { putBoolean("bubble",show) }
            }
        }
        val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) configure(true) else failed = true
        }
        FilterChip(enabled,{
            if (!enabled && Build.VERSION.SDK_INT >= 33) grant.launch(Manifest.permission.POST_NOTIFICATIONS)
            else configure(!enabled)
        },{ Text(stringResource(R.string.study_bubble)) })
        Text(stringResource(R.string.study_bubble_help),style=MaterialTheme.typography.bodySmall)
        if (failed) Text(stringResource(R.string.ac_error))
    }
}

// Android conversation bubbles need no overlay permission or resident service.
@androidx.annotation.RequiresApi(30)
private object Bubble {
    @android.annotation.SuppressLint("MissingPermission")
    fun configure(ctx: Context, enable: Boolean) {
        val manager = requireNotNull(ctx.getSystemService(NotificationManager::class.java))
        val shortcuts = requireNotNull(ctx.getSystemService(ShortcutManager::class.java))
        val id = "academic-bubble"
        if (!enable) {
            manager.cancel(204)
            shortcuts.removeLongLivedShortcuts(listOf(id))
            return
        }
        check(manager.areNotificationsEnabled())
        val label = ctx.getString(R.string.ac_agent)
        val icon = Icon.createWithResource(ctx,R.mipmap.ic_launcher)
        val assistant = Person.Builder().setName(label).setIcon(icon).setBot(true).build()
        val launch = Intent(ctx,MainActivity::class.java).setAction("com.example.SHOW_ACADEMIC")
        val shortcut = ShortcutInfo.Builder(ctx,id).setShortLabel(label).setLongLived(true)
            .setPerson(assistant).setIcon(icon).setIntent(launch).build()
        shortcuts.pushDynamicShortcut(shortcut)
        manager.createNotificationChannel(NotificationChannel(id,label,NotificationManager.IMPORTANCE_DEFAULT))
        val notification = Notification.Builder(ctx,id).setShortcutId(id)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentIntent(PendingIntent.getActivity(ctx,204,launch,PendingIntent.FLAG_IMMUTABLE))
            .setStyle(Notification.MessagingStyle(Person.Builder().setName(ctx.getString(R.string.app_name)).build())
                .addMessage(ctx.getString(R.string.study_bubble),System.currentTimeMillis(),assistant))
            .setBubbleMetadata(Notification.BubbleMetadata.Builder(id).setDesiredHeight(600).build())
            .build()
        manager.notify(204,notification)
    }
}
