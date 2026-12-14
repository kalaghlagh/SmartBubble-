package com.example.academic

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.unit.dp
import com.example.R

@Composable
fun StudyCards(home:Boolean,click:(Int)->Unit) {
    val titles=if(home) labels(R.string.ai_titles) else listOf(str(R.string.ac_learn),str(R.string.ac_practice),str(R.string.ac_progress))
    val tips=labels(R.string.ai_tips)
    val icons=if(home) listOf(Icons.Default.MenuBook,Icons.Default.Layers,Icons.Default.Assignment,Icons.Default.Search)
        else listOf(Icons.Default.MenuBook,Icons.Default.Assignment,Icons.Default.BarChart)
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        if(home) {
            Icon(Icons.Default.School,null,Modifier.align(Alignment.CenterHorizontally).size(54.dp),tint=MaterialTheme.colorScheme.primary)
            Text(str(R.string.ai_welcome),Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.titleLarge)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val large=androidx.compose.ui.platform.LocalDensity.current.fontScale>1.4f
            val n=if(maxWidth<290.dp || large) 1 else if(home) 2 else 3
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                titles.indices.toList().chunked(n).forEach { indices->
                    Row(Modifier.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        indices.forEach { i->
                            val tag=if(home) "study_card_$i" else listOf("subject_learn","subject_practice","subject_progress")[i]
                            Card({click(i)},Modifier.weight(1f).fillMaxHeight().testTag(tag),
                                colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerHigh)) {
                                Column(Modifier.padding(if(home) 16.dp else 10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                    Icon(icons[i],null,tint=MaterialTheme.colorScheme.primary)
                                    Text(titles[i],style=MaterialTheme.typography.titleSmall)
                                    if(home) Text(tips[i],style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
