package com.example.academic

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.ui.SmartBubbleViewModel

@Composable
fun AcademicOptions(vm: SmartBubbleViewModel, close: () -> Unit) {
    val mode by vm.intelligenceMode.collectAsState()
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.ac_preferences)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.ac_mode_help))
                IntelligenceMode.entries.forEach { option ->
                    FilterChip(
                        selected = mode == option,
                        onClick = { vm.setIntelligenceMode(option) },
                        label = { Text(stringResource(option.label())) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_ok)) } }
    )
}
