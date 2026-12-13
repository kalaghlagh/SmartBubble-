package com.example.academic

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.core.content.edit
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.ui.SmartBubbleViewModel

@Composable
fun AcademicOptions(vm: SmartBubbleViewModel, close: () -> Unit) {
    val mode by vm.intelligenceMode.collectAsState()
    val prefs = vm.academicPrefs
    var count by remember { mutableStateOf(prefs.getString("count","10") ?: "10") }
    var length by remember { mutableIntStateOf(prefs.getInt("length",1)) }
    var enrich by remember { mutableStateOf(prefs.getBoolean("enrich",false)) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.ac_preferences)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ProfileOptions(vm)
                Text(stringResource(R.string.ac_mode_help))
                IntelligenceMode.entries.forEach { option ->
                    FilterChip(
                        selected = mode == option,
                        onClick = { vm.setIntelligenceMode(option) },
                        label = { Text(stringResource(option.label())) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Choose(labels(R.string.ac_length),length) {
                    length = it
                    prefs.edit { putInt("length",it) }
                }
                Field(count,R.string.ac_number) {
                    count = it.take(3)
                    if ((count.toIntOrNull() ?: 0) in 1..100) prefs.edit { putString("count",count) }
                }
                FilterChip(enrich, { enrich = !enrich; prefs.edit { putBoolean("enrich",enrich) } },
                    { Text(stringResource(R.string.ac_enrich)) },enabled=mode!=IntelligenceMode.OFFLINE)
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_ok)) } }
    )
}
