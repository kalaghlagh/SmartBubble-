package com.example.academic

import android.Manifest
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.R
import com.example.core.voice.*
import com.example.ui.SmartBubbleViewModel
import kotlinx.coroutines.*
import java.io.InputStream
import java.io.ByteArrayOutputStream

internal fun InputStream.limited(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        require(out.size() + n <= limit)
        out.write(buffer,0,n)
    }
}

@Composable
fun Lecture(vm: SmartBubbleViewModel, subject: Subject) {
    val ctx = LocalContext.current
    val owner = LocalActivity.current as androidx.lifecycle.LifecycleOwner
    val scope = rememberCoroutineScope()
    var notes by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var audio by remember { mutableStateOf<Uri?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    val voice = remember {
        VoiceAssistantManager(ctx,object : VoiceAssistantManager.Listener {
            override fun onTranscription(text: String) { notes = (notes+"\n"+text).trim().take(60000) }
            override fun onVoiceError(error: VoiceError) { status = R.string.study_audio_help }
            override fun onSpeechCompleted(messageId: String) = Unit
        })
    }
    fun stop() {
        player?.release()
        player = null
        voice.cancelListening()
        recorder?.let {
            if (runCatching { it.stop() }.isFailure) { status = R.string.ac_error; audio = null }
            it.release()
        }
        recorder = null
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) stop() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); stop(); voice.shutdown() }
    }
    val destination = rememberLauncherForActivityResult(CreateDocument("audio/mp4")) { uri ->
        if (uri != null && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            @Suppress("DEPRECATION")
            val device = MediaRecorder()
            try {
                requireNotNull(ctx.contentResolver.openFileDescriptor(uri,"w")).use { fd ->
                    device.setAudioSource(MediaRecorder.AudioSource.MIC)
                    device.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    device.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    device.setOutputFile(fd.fileDescriptor)
                    device.prepare()
                    device.start()
                }
                recorder = device
                audio = uri
            } catch (_: Exception) { device.release(); status = R.string.ac_error }
        }
    }
    var dictate by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { ok ->
        if (!ok) status = R.string.ac_microphone
        else if (dictate) voice.startListening(VoiceText.recognitionTag(vm.appLanguage.value,java.util.Locale.getDefault()))
        else destination.launch("Lecture.m4a")
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) audio = it }
    val text = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                notes = withContext(Dispatchers.IO) {
                    requireNotNull(ctx.contentResolver.openInputStream(uri)).use { it.limited(240000) }
                        .decodeToString(throwOnInvalidSequence=true).also { require(it.length<=60000) }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = R.string.ac_error }
        }
    }
    Text(stringResource(R.string.study_audio_help))
    val state by voice.state.collectAsState()
    if (recorder != null || player != null || state != VoiceState.IDLE) {
        if (recorder != null) Text("● "+stringResource(R.string.study_record),color=MaterialTheme.colorScheme.error)
        Button(onClick=::stop) { Text(stringResource(R.string.study_stop)) }
    } else Actions {
        Action(R.string.study_import_audio) { open.launch(arrayOf("audio/*")) }
        audio?.let { uri ->
            Action(R.string.study_play) {
                val media = MediaPlayer()
                player = media
                try {
                    media.setDataSource(ctx,uri)
                    media.setOnPreparedListener { if (player === it) it.start() }
                    media.setOnCompletionListener { if (player === it) stop() }
                    media.setOnErrorListener { _,_,_ -> stop(); status = R.string.ac_error; true }
                    media.prepareAsync()
                } catch (_: Exception) { stop(); status = R.string.ac_error }
            }
        }
        Action(R.string.study_record) { dictate = false; permission.launch(Manifest.permission.RECORD_AUDIO) }
        Action(R.string.study_dictate) { dictate = true; permission.launch(Manifest.permission.RECORD_AUDIO) }
        Action(R.string.study_transcript) { text.launch(arrayOf("text/plain")) }
    }
    Field(title,R.string.rb_name) { title = it.take(120) }
    OutlinedTextField(notes,{ notes = it.take(60000) },Modifier.fillMaxWidth(),minLines=4,maxLines=10,
        label={ Text(stringResource(R.string.study_studytext)) })
    Button(enabled=!busy && notes.isNotBlank(),onClick={
        busy = true
        scope.launch {
            try { saveNotes(ctx,vm,subject,title,notes); status = R.string.ac_saved }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = R.string.ac_error }
            finally { busy = false }
        }
    }) { Text(stringResource(R.string.study_save_notes)) }
    if (status != 0) Text(stringResource(status))
}
