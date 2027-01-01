package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.database.AgentTaskRunEntity
import com.example.core.database.ConversationSessionEntity
import com.example.tools.ProjectSummary
import com.example.ui.navigation.AgentEvalRoute
import com.example.ui.navigation.BenchmarkRoute
import com.example.ui.navigation.MemoryRoute
import com.example.ui.navigation.ModelsRoute
import com.example.ui.navigation.SecurityRoute
import com.example.ui.navigation.SkillsRoute
import com.example.ui.navigation.ToolsRoute
import com.example.ui.navigation.WorkspaceRoute

data class DrawerNavLink(
    val route: Any,
    val label: String,
    val icon: ImageVector,
    val testTag: String,
    val badgeText: String? = null
)

@Composable
fun AgentDrawerSheetContent(
    sessions: List<ConversationSessionEntity>,
    projects: List<ProjectSummary>,
    taskRuns: List<AgentTaskRunEntity>,
    activeSessionId: String,
    activeProject: String,
    activeModelName: String?,
    enabledSkillsCount: Int = 0,
    isDarkTheme: Boolean = true,
    onToggleTheme: (Boolean) -> Unit = {},
    currentRouteCheck: (Any) -> Boolean,
    onNewSession: () -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onSelectProject: (String) -> Unit,
    onNavigateRoute: (Any) -> Unit,
    onCloseDrawer: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var renameTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var renameDraft by rememberSaveable { mutableStateOf("") }

    val filteredSessions = if (searchQuery.isBlank()) {
        sessions
    } else {
        sessions.filter {
            it.title.contains(searchQuery, ignoreCase = true) ||
                it.contextSummary.contains(searchQuery, ignoreCase = true) ||
                it.activeProject.contains(searchQuery, ignoreCase = true)
        }
    }

    val navLinks = listOf(
        DrawerNavLink(
            route = ModelsRoute,
            label = "النماذج",
            icon = Icons.Default.Memory,
            testTag = "nav_models",
            badgeText = if (activeModelName != null) "نشط" else null
        ),
        DrawerNavLink(
            route = SkillsRoute,
            label = "المهارات",
            icon = Icons.Default.Extension,
            testTag = "nav_skills",
            badgeText = if (enabledSkillsCount > 0) enabledSkillsCount.toString() else null
        ),
        DrawerNavLink(
            route = ToolsRoute,
            label = "الملفات",
            icon = Icons.Default.FolderOpen,
            testTag = "nav_tools",
            badgeText = if (projects.isNotEmpty()) "${projects.size}" else null
        ),
        DrawerNavLink(
            route = BenchmarkRoute,
            label = "قياس الأداء",
            icon = Icons.Default.Speed,
            testTag = "nav_benchmark"
        ),
        DrawerNavLink(
            route = AgentEvalRoute,
            label = "اختبار الوكيل",
            icon = Icons.AutoMirrored.Filled.FactCheck,
            testTag = "nav_agent_eval"
        ),
        DrawerNavLink(
            route = MemoryRoute,
            label = "السجل والذاكرة",
            icon = Icons.Default.History,
            testTag = "nav_memory",
            badgeText = if (taskRuns.isNotEmpty()) "${taskRuns.size}" else null
        ),
        DrawerNavLink(
            route = SecurityRoute,
            label = "الإعدادات",
            icon = Icons.Default.Settings,
            testTag = "nav_security"
        )
    )

    ModalDrawerSheet(
        modifier = modifier.width(308.dp),
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        drawerTonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Minimalist Brand Header + Light/Dark Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = "المساعد المحلي",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                IconButton(
                    onClick = { onToggleTheme(!isDarkTheme) },
                    modifier = Modifier.testTag("drawer_theme_toggle_button")
                ) {
                    Icon(
                        imageVector = if (isDarkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = if (isDarkTheme) "الوضع الفاتح" else "الوضع الداكن",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Primary Pill Action: محادثة جديدة
            FilledTonalButton(
                onClick = {
                    onNewSession()
                    onNavigateRoute(WorkspaceRoute)
                    onCloseDrawer()
                },
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("drawer_new_chat_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("محادثة جديدة", style = MaterialTheme.typography.labelLarge)
            }

            // Borderless pill search input
            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = "بحث في المحادثات...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(999.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.background,
                    unfocusedContainerColor = MaterialTheme.colorScheme.background,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "السجل",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp)
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (filteredSessions.isEmpty()) {
                    item {
                        Text(
                            text = "لا توجد محادثات مطابقة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp)
                        )
                    }
                } else {
                    items(filteredSessions, key = { it.id }) { session ->
                        val isSelected = session.id == activeSessionId && currentRouteCheck(WorkspaceRoute)
                        Surface(
                            onClick = {
                                onSelectSession(session.id)
                                onNavigateRoute(WorkspaceRoute)
                                onCloseDrawer()
                            },
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.background
                            } else {
                                Color.Transparent
                            },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ChatBubbleOutline,
                                    contentDescription = null,
                                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = session.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isSelected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        renameTarget = session.id
                                        renameDraft = session.title
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "تعديل اسم المحادثة",
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (sessions.size > 1) {
                                    IconButton(onClick = { onDeleteSession(session.id) }) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = "حذف المحادثة",
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
            )

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                navLinks.forEach { link ->
                    val selected = currentRouteCheck(link.route)
                    NavigationDrawerItem(
                        selected = selected,
                        onClick = {
                            onNavigateRoute(link.route)
                            onCloseDrawer()
                        },
                        icon = { Icon(link.icon, contentDescription = link.label, modifier = Modifier.size(19.dp)) },
                        label = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(link.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (link.badgeText != null) {
                                    StatusPill(
                                        text = link.badgeText,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = MaterialTheme.colorScheme.background,
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.onBackground,
                            unselectedContainerColor = Color.Transparent
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag(link.testTag)
                    )
                }
            }
        }
    }

    renameTarget?.let { targetId ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("تسمية المحادثة") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    label = { Text("عنوان المحادثة") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameSession(targetId, renameDraft)
                        renameTarget = null
                    },
                    enabled = renameDraft.isNotBlank(),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text("حفظ")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("إلغاء")
                }
            }
        )
    }
}
