package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.SandboxUiState
import com.example.ui.components.LtrCodeSurface
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun ToolsSandboxScreen(
    sandboxState: SandboxUiState,
    onCreateProject: (String) -> Unit,
    onSelectProject: (String) -> Unit,
    onDeleteProject: (String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onRefreshFiles: () -> Unit,
    onOpenFile: (String) -> Unit,
    onEditorContentChange: (String) -> Unit,
    onSaveActiveEditorFile: () -> Unit,
    onRunEditorPythonFile: () -> Unit,
    onSaveNewFile: (String, String) -> Unit,
    onDeleteFile: (String) -> Unit,
    onPythonCodeChange: (String) -> Unit,
    onRunPython: () -> Unit,
    onTestPatternChange: (String) -> Unit,
    onRunTests: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRunProjectSearch: () -> Unit,
    onShellInputChange: (String) -> Unit,
    onRunShell: () -> Unit,
    shellRunning: Boolean = false,
    onStopShell: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showNewFileDialog by rememberSaveable { mutableStateOf(false) }
    var showNewFolderDialog by rememberSaveable { mutableStateOf(false) }
    var showNewProjectDialog by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
    ) {
        // Project Selector Strip (borderless)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = sandboxState.activeProject.isBlank(),
                    onClick = { onSelectProject("") },
                    label = { Text("عام") },
                    border = null,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
                sandboxState.projects.forEach { proj ->
                    FilterChip(
                        selected = sandboxState.activeProject == proj.name,
                        onClick = { onSelectProject(proj.name) },
                        label = { Text("${proj.name} (${proj.fileCount})") },
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                }
            }
            IconButton(
                onClick = { showNewProjectDialog = true },
                modifier = Modifier.testTag("create_project_button")
            ) {
                Icon(Icons.Default.CreateNewFolder, contentDescription = "مشروع جديد")
            }
            if (sandboxState.activeProject.isNotBlank()) {
                IconButton(onClick = { onDeleteProject(sandboxState.activeProject) }) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "حذف المشروع النشط",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        PrimaryScrollableTabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.background,
            divider = {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                )
            }
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("المحرر والملفات") },
                icon = { Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("بايثون والاختبارات") },
                icon = { Icon(Icons.Default.Science, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("البحث بالمشروع") },
                icon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            Tab(
                selected = selectedTab == 3,
                onClick = { selectedTab = 3 },
                text = { Text("الطرفية") },
                icon = { Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
        }

        when (selectedTab) {
            0 -> FilesAndCodeEditorTab(
                state = sandboxState,
                onRefresh = onRefreshFiles,
                onOpenFile = onOpenFile,
                onEditorContentChange = onEditorContentChange,
                onSaveActiveFile = onSaveActiveEditorFile,
                onRunPythonFile = onRunEditorPythonFile,
                onDeleteFile = onDeleteFile,
                onNewFileClick = { showNewFileDialog = true },
                onNewFolderClick = { showNewFolderDialog = true }
            )
            1 -> PythonAndTestsTab(
                state = sandboxState,
                onCodeChange = onPythonCodeChange,
                onRunPython = onRunPython,
                onPatternChange = onTestPatternChange,
                onRunTests = onRunTests
            )
            2 -> ProjectSearchTab(
                state = sandboxState,
                onQueryChange = onSearchQueryChange,
                onSearch = onRunProjectSearch,
                onOpenHitFile = { path ->
                    onOpenFile(path)
                    selectedTab = 0
                }
            )
            else -> TerminalSandboxTab(
                history = sandboxState.shellHistory,
                input = sandboxState.shellInput,
                isRunning = shellRunning,
                onInputChange = onShellInputChange,
                onRun = onRunShell,
                onStop = onStopShell
            )
        }
    }

    if (showNewFileDialog) {
        NewWorkspaceFileDialog(
            onDismiss = { showNewFileDialog = false },
            onConfirm = { name, content ->
                showNewFileDialog = false
                onSaveNewFile(name, content)
            }
        )
    }

    if (showNewFolderDialog) {
        SimpleNameDialog(
            title = "إنشاء مجلد جديد",
            label = "مسار المجلد (مثال: src/utils)",
            defaultVal = "src",
            onDismiss = { showNewFolderDialog = false },
            onConfirm = { path ->
                showNewFolderDialog = false
                onCreateFolder(path)
            }
        )
    }

    if (showNewProjectDialog) {
        SimpleNameDialog(
            title = "إنشاء مشروع جديد",
            label = "اسم المشروع",
            defaultVal = "my_project",
            onDismiss = { showNewProjectDialog = false },
            onConfirm = { name ->
                showNewProjectDialog = false
                onCreateProject(name)
            }
        )
    }
}

@Composable
private fun FilesAndCodeEditorTab(
    state: SandboxUiState,
    onRefresh: () -> Unit,
    onOpenFile: (String) -> Unit,
    onEditorContentChange: (String) -> Unit,
    onSaveActiveFile: () -> Unit,
    onRunPythonFile: () -> Unit,
    onDeleteFile: (String) -> Unit,
    onNewFileClick: () -> Unit,
    onNewFolderClick: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onNewFileClick,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("new_workspace_file_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("ملف جديد")
                }
                IconButton(
                    onClick = onNewFolderClick,
                    modifier = Modifier.testTag("new_workspace_folder_button")
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "مجلد جديد")
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("refresh_files_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "تحديث")
                }
            }
        }

        if (state.selectedFileName != null) {
            item(key = "code_editor_panel") {
                val lineCount = state.selectedFileContent.lines().size.coerceAtLeast(1)
                val isPython = state.selectedFileName.endsWith(".py", ignoreCase = true)
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = state.selectedFileName + if (state.editorDirty) " •" else "",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            StatusPill(
                                text = "$lineCount أسطر",
                                containerColor = MaterialTheme.colorScheme.background,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            TextField(
                                value = state.selectedFileContent,
                                onValueChange = onEditorContentChange,
                                textStyle = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 13.sp,
                                    lineHeight = 20.sp
                                ),
                                minLines = 8,
                                maxLines = 18,
                                shape = RoundedCornerShape(16.dp),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.background,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.background,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("code_editor_textfield")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onSaveActiveFile,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_editor_file_button")
                            ) {
                                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("حفظ التعديل")
                            }
                            if (isPython) {
                                FilledTonalButton(
                                    onClick = onRunPythonFile,
                                    enabled = !state.pythonRunning,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("run_editor_python_button")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("تشغيل .py")
                                }
                            }
                        }

                        if (state.pythonOutput.isNotBlank()) {
                            LtrCodeSurface(code = state.pythonOutput, label = "مخرجات التشغيل")
                        }
                    }
                }
            }
        }

        if (state.workspaceFiles.isEmpty()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text(
                        text = "المجلد النشط فارغ حالياً. أنشئ ملفاً أو مجلداً أو اطلب من الوكيل بناء مشروعك هنا.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp)
                    )
                }
            }
        } else {
            items(state.workspaceFiles, key = { it.relativePath }) { item ->
                val isSelected = state.selectedFileName == item.relativePath
                Surface(
                    onClick = { if (!item.isDirectory) onOpenFile(item.relativePath) },
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (item.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(text = item.relativePath, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = if (item.isDirectory) "مجلد" else "${item.sizeBytes} بايت",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = { onDeleteFile(item.relativePath) }) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "حذف",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PythonAndTestsTab(
    state: SandboxUiState,
    onCodeChange: (String) -> Unit,
    onRunPython: () -> Unit,
    onPatternChange: (String) -> Unit,
    onRunTests: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "اختبارات بايثون (unittest)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        state.testLastPassed?.let { passed ->
                            StatusPill(
                                text = if (passed) "نجحت الاختبارات" else "فشل/أخطاء",
                                containerColor = if (passed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                                contentColor = if (passed) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            TextField(
                                value = state.testPattern,
                                onValueChange = onPatternChange,
                                placeholder = { Text("Pattern") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.background,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.background,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 13.sp),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Button(
                            onClick = onRunTests,
                            enabled = !state.testRunning,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.testTag("run_tests_button")
                        ) {
                            if (state.testRunning) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("تشغيل")
                        }
                    }
                    if (state.testOutput.isNotBlank()) {
                        LtrCodeSurface(code = state.testOutput, label = "تقرير unittest")
                    }
                }
            }
        }

        item {
            Text(
                text = "وحدة تنفيذ Python 3.11",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        item {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                TextField(
                    value = state.pythonCode,
                    onValueChange = onCodeChange,
                    placeholder = { Text("Python Code") },
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 13.sp,
                        lineHeight = 20.sp
                    ),
                    minLines = 6,
                    maxLines = 12,
                    shape = RoundedCornerShape(18.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("python_code_input")
                )
            }
        }
        item {
            Button(
                onClick = onRunPython,
                enabled = !state.pythonRunning && state.pythonCode.isNotBlank(),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("run_python_button")
            ) {
                if (state.pythonRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(if (state.pythonRunning) "جاري التنفيذ..." else "تشغيل الشيفرة محلياً")
            }
        }
        if (state.pythonOutput.isNotBlank()) {
            item {
                LtrCodeSurface(code = state.pythonOutput, label = "stdout / stderr")
            }
        }
    }
}

@Composable
private fun ProjectSearchTab(
    state: SandboxUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onOpenHitFile: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextField(
                    value = state.searchQuery,
                    onValueChange = onQueryChange,
                    placeholder = { Text("ابحث داخل ملفات المشروع...") },
                    singleLine = true,
                    shape = RoundedCornerShape(999.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("project_search_input")
                )
                Button(
                    onClick = onSearch,
                    enabled = state.searchQuery.isNotBlank() && !state.isSearching,
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .size(50.dp)
                        .testTag("project_search_button")
                ) {
                    Icon(Icons.Default.Search, contentDescription = "بحث")
                }
            }
        }
        if (state.searchHits.isEmpty()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text(
                        text = if (state.searchQuery.isBlank()) {
                            "أدخل كلمة أو اسم دالة للبحث داخل جميع الملفات في المشروع النشط."
                        } else {
                            "لا توجد نتائج مطابقة."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp)
                    )
                }
            }
        } else {
            items(state.searchHits) { hit ->
                Surface(
                    onClick = { onOpenHitFile(hit.relativePath) },
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "${hit.relativePath} : سطر ${hit.lineNumber}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = hit.lineText,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalSandboxTab(
    history: List<String>,
    input: String,
    isRunning: Boolean,
    onInputChange: (String) -> Unit,
    onRun: () -> Unit,
    onStop: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "الطرفية المعزولة (/system/bin/sh)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            StatusPill(
                text = if (isRunning) "قيد التشغيل..." else "بدون root • 30ث • 64KB",
                containerColor = if (isRunning) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
                contentColor = if (isRunning) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                LtrCodeSurface(code = history.joinToString("\n"), label = "/system/bin/sh • workspace")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                TextField(
                    value = input,
                    onValueChange = onInputChange,
                    placeholder = { Text("ls -la | cat file.txt | grep ... | env") },
                    singleLine = true,
                    enabled = !isRunning,
                    shape = RoundedCornerShape(999.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 13.sp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("shell_command_input")
                )
            }
            if (isRunning) {
                Button(
                    onClick = onStop,
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier
                        .size(50.dp)
                        .testTag("stop_shell_button")
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "إيقاف الأمر")
                }
            } else {
                Button(
                    onClick = onRun,
                    enabled = input.isNotBlank(),
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .size(50.dp)
                        .testTag("run_shell_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "تنفيذ الأمر")
                }
            }
        }
    }
}

@Composable
private fun NewWorkspaceFileDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var fileName by rememberSaveable { mutableStateOf("main.py") }
    var fileContent by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("إنشاء ملف في المشروع") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it },
                        label = { Text("Relative path") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = fileContent,
                        onValueChange = { fileContent = it },
                        label = { Text("Content") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (fileName.isNotBlank()) onConfirm(fileName.trim(), fileContent) },
                shape = RoundedCornerShape(999.dp)
            ) {
                Text("حفظ")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

@Composable
private fun SimpleNameDialog(
    title: String,
    label: String,
    defaultVal: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by rememberSaveable { mutableStateOf(defaultVal) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(title) },
        text = {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(label) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                shape = RoundedCornerShape(999.dp)
            ) {
                Text("تأكيد")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}
