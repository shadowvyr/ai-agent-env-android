package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.database.EngineSettings
import com.example.core.database.ToolPermissionPolicyEntity
import com.example.core.model.ToolKind
import com.example.core.model.ToolPermissionMode
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SecurityPolicyScreen(
    policies: List<ToolPermissionPolicyEntity>,
    settings: EngineSettings,
    onUpdateToolPolicy: (ToolKind, ToolPermissionMode) -> Unit,
    onResetSessionApprovals: () -> Unit,
    onClearWorkspace: () -> Unit,
    onUpdateContextTokens: (Int) -> Unit,
    onUpdateThreadCount: (Int) -> Unit,
    onUpdateTemperature: (Float) -> Unit,
    onUpdateMaxSteps: (Int) -> Unit,
    onUpdateAutoInjectMemory: (Boolean) -> Unit,
    onUpdateDarkTheme: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "إعدادات المحرك والوكيل المحلي",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Context Tokens
                    Column {
                        Text(
                            text = "طول نافذة السياق (n_ctx): ${settings.contextTokens} رمز",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = settings.contextTokens.toFloat(),
                            onValueChange = { onUpdateContextTokens((it / 512f).roundToInt() * 512) },
                            valueRange = 512f..8192f,
                            steps = 14
                        )
                    }

                    // Thread count
                    Column {
                        Text(
                            text = "عدد خيوط المعالج (Threads): ${settings.threadCount}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = settings.threadCount.toFloat(),
                            onValueChange = { onUpdateThreadCount(it.roundToInt()) },
                            valueRange = 1f..8f,
                            steps = 6
                        )
                    }

                    // Temperature
                    Column {
                        Text(
                            text = "درجة الحرارة (Temperature): ${"%.2f".format(settings.temperature)}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = settings.temperature,
                            onValueChange = onUpdateTemperature,
                            valueRange = 0.0f..1.2f
                        )
                    }

                    // Max agent steps
                    Column {
                        Text(
                            text = "الحد الأقصى لخطوات الوكيل: ${settings.maxAgentSteps}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Slider(
                            value = settings.maxAgentSteps.toFloat(),
                            onValueChange = { onUpdateMaxSteps(it.roundToInt()) },
                            valueRange = 2f..12f,
                            steps = 9
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("حقن الذاكرة الدائمة تلقائياً", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "إدراج الحقائق ذات الصلة في موجه الوكيل",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.autoInjectMemory,
                            onCheckedChange = onUpdateAutoInjectMemory
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("المظهر الداكن الهندسي", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "تبديل بين المظهر الداكن والفاتح",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.darkThemeEnabled,
                            onCheckedChange = onUpdateDarkTheme,
                            modifier = Modifier.testTag("dark_theme_switch")
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onResetSessionApprovals,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("reset_session_approvals_button")
                ) {
                    Icon(Icons.Default.LockReset, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تصفير أذونات الجلسة")
                }
                OutlinedButton(
                    onClick = onClearWorkspace,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("clear_workspace_button")
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تنظيف مساحة العمل")
                }
            }
        }

        item {
            Text(
                text = "سياسات الصلاحيات لكل أداة",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        items(policies, key = { it.toolKind.name }) { policy ->
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${policy.toolKind.arabicName} (${policy.toolKind.toolId})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToolPermissionMode.entries.forEach { mode ->
                            FilterChip(
                                selected = policy.mode == mode,
                                onClick = { onUpdateToolPolicy(policy.toolKind, mode) },
                                label = { Text(mode.arabicLabel) }
                            )
                        }
                    }
                }
            }
        }
    }
}
