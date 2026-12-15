package com.ruralerides.snapvm.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.system.Os
import android.system.OsConstants
import com.ruralerides.snapvm.engine.WineProcessHibernator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Live Windows Task Manager sheet inside SnapVM Studio.
 * Lists live Wine guest processes from `/proc`, shows RAM RSS and thread count,
 * and allows 1-tap Hibernate (SIGSTOP), Resume (SIGCONT), or End Task (SIGTERM)
 * while strictly protecting system daemons (`wineserver`, `explorer.exe`, installers).
 */
@Composable
fun SnapVmTaskManagerSheet(
    containerId: Int,
    onDismiss: () -> Unit
) {
    var refreshTick by remember { mutableIntStateOf(0) }
    var processes by remember { mutableStateOf<List<WineProcessHibernator.LiveWineProcessInfo>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(refreshTick) {
        processes = withContext(Dispatchers.IO) {
            WineProcessHibernator.scanLiveWineGuestProcesses()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Windows Task Manager", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                IconButton(
                    onClick = { refreshTick++ },
                    modifier = Modifier.testTag("task_manager_refresh_btn")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh process list")
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .testTag("snapvm_task_manager_sheet"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${processes.size} active Wine/Windows process(es) • System services protected",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (processes.isEmpty()) {
                    Text(
                        text = "No active Windows processes detected right now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        items(processes, key = { it.pid }) { proc ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("task_manager_row_${proc.pid}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = proc.name,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "PID ${proc.pid} • ${proc.rssMb} MB RAM • ${proc.threads} thr" +
                                                    if (proc.isHibernated) " • FROZEN" else if (proc.isProtected) " • PROTECTED" else "",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = if (proc.isHibernated) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (!proc.isProtected) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            if (proc.isHibernated) {
                                                FilledTonalButton(
                                                    onClick = {
                                                        val ok = WineProcessHibernator.resumeProcess(proc.pid)
                                                        statusMessage = if (ok) "Resumed ${proc.name} (PID ${proc.pid})." else "Could not resume PID ${proc.pid}."
                                                        refreshTick++
                                                    },
                                                    modifier = Modifier.heightIn(min = 48.dp).testTag("task_resume_${proc.pid}")
                                                ) {
                                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Text("Resume", style = MaterialTheme.typography.labelSmall)
                                                }
                                            } else {
                                                OutlinedButton(
                                                    onClick = {
                                                        val ok = WineProcessHibernator.hibernateProcess(proc.pid, proc.name, containerId)
                                                        statusMessage = if (ok) "Hibernated ${proc.name} (0% CPU)." else "Protected or busy."
                                                        refreshTick++
                                                    },
                                                    modifier = Modifier.heightIn(min = 48.dp).testTag("task_hibernate_${proc.pid}")
                                                ) {
                                                    Icon(Icons.Default.PauseCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Text("Freeze", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val killed = runCatching {
                                                        Os.kill(proc.pid, OsConstants.SIGTERM)
                                                        true
                                                    }.getOrDefault(false)
                                                    statusMessage = if (killed) "Sent End Task to ${proc.name}." else "Could not terminate PID ${proc.pid}."
                                                    refreshTick++
                                                },
                                                modifier = Modifier.heightIn(min = 48.dp).testTag("task_kill_${proc.pid}")
                                            ) {
                                                Icon(Icons.Default.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Text("End", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("task_manager_close_btn")
            ) {
                Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text("Close")
            }
        }
    )
}
