package org.neurocore.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ModelProfileDrawerContent(
    profiles: List<ModelProfileStore.Profile>,
    groups: List<ModelProfileStore.Group>,
    activeId: String,
    modifier: Modifier = Modifier,
    onSelect: (ModelProfileStore.Profile) -> Unit,
    onProfilesChanged: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var showCreateModel by remember { mutableStateOf(false) }
    var showCreateGroup by remember { mutableStateOf(false) }
    var modelName by remember { mutableStateOf("") }
    var groupName by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf<String?>(null) }
    var menuForModel by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<ModelProfileStore.Profile?>(null) }
    var deleteError by remember { mutableStateOf("") }

    Column(modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text("Нейронные модели", modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleLarge)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            val ungrouped = profiles.filter { it.groupId == null }
            ungrouped.forEach { profile ->
                ModelProfileRow(profile, groups, activeId, menuForModel == profile.id,
                    onMenu = { menuForModel = if (menuForModel == profile.id) null else profile.id },
                    onDismissMenu = { menuForModel = null },
                    onMove = { target ->
                        ModelProfileStore.moveToGroup(context, profile.id, target)
                        menuForModel = null
                        onProfilesChanged()
                    },
                    onSelect = { onSelect(profile) },
                    onDelete = { deleteError = ""; pendingDelete = profile })
            }
            groups.forEach { group ->
                Text(group.name, modifier = Modifier.padding(start = 24.dp, top = 12.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                profiles.filter { it.groupId == group.id }.forEach { profile ->
                    ModelProfileRow(profile, groups, activeId, menuForModel == profile.id,
                        onMenu = { menuForModel = if (menuForModel == profile.id) null else profile.id },
                        onDismissMenu = { menuForModel = null },
                        onMove = { target ->
                            ModelProfileStore.moveToGroup(context, profile.id, target)
                            menuForModel = null
                            onProfilesChanged()
                        },
                        onSelect = { onSelect(profile) },
                        onDelete = { pendingDelete = profile })
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        TextButton(onClick = { modelName = ""; selectedGroup = null; error = ""; showCreateModel = true },
            modifier = Modifier.fillMaxWidth()) { Text("＋ Создать модель") }
        TextButton(onClick = { groupName = ""; error = ""; showCreateGroup = true },
            modifier = Modifier.fillMaxWidth()) { Text("＋ Создать группу") }
    }

    if (showCreateModel) {
        AlertDialog(
            onDismissRequest = { showCreateModel = false },
            title = { Text("Новая нейронная модель") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = modelName, onValueChange = { modelName = it },
                        label = { Text("Название модели") }, singleLine = true)
                    Text("Группа", style = MaterialTheme.typography.labelMedium)
                    var groupMenu by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { groupMenu = true }) {
                            Text(groups.firstOrNull { it.id == selectedGroup }?.name ?: "Без группы")
                        }
                        DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                            DropdownMenuItem(text = { Text("Без группы") }, onClick = {
                                selectedGroup = null; groupMenu = false
                            })
                            groups.forEach { group ->
                                DropdownMenuItem(text = { Text(group.name) }, onClick = {
                                    selectedGroup = group.id; groupMenu = false
                                })
                            }
                        }
                    }
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { ModelProfileStore.createModel(context, modelName, selectedGroup) }
                        .onSuccess { showCreateModel = false; onProfilesChanged(); onSelect(it) }
                        .onFailure { error = it.message ?: "Не удалось создать модель." }
                }) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showCreateModel = false }) { Text("Отмена") } }
        )
    }

    pendingDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null; deleteError = "" },
            title = { Text("Удалить модель «${profile.name}»?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Будут безвозвратно удалены сама модель, её обученная нейронная память, история чата и настройки. Другие модели и их данные не затрагиваются.")
                    if (deleteError.isNotBlank()) Text(deleteError, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val deleted = ModelProfileStore.deleteModel(context, profile.id)
                    if (deleted) {
                        pendingDelete = null
                        deleteError = ""
                        menuForModel = null
                        onProfilesChanged()
                    } else {
                        deleteError = "Не удалось удалить модель. Проверь, что она не активна, и повтори попытку."
                    }
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null; deleteError = "" }) { Text("Отмена") }
            }
        )
    }

    if (showCreateGroup) {
        AlertDialog(
            onDismissRequest = { showCreateGroup = false },
            title = { Text("Новая группа моделей") },
            text = {
                Column {
                    OutlinedTextField(value = groupName, onValueChange = { groupName = it },
                        label = { Text("Название группы") }, singleLine = true)
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { ModelProfileStore.createGroup(context, groupName) }
                        .onSuccess { showCreateGroup = false; onProfilesChanged() }
                        .onFailure { error = it.message ?: "Не удалось создать группу." }
                }) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showCreateGroup = false }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun ModelProfileRow(
    profile: ModelProfileStore.Profile,
    groups: List<ModelProfileStore.Group>,
    activeId: String,
    menuExpanded: Boolean,
    onMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onMove: (String?) -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        NavigationDrawerItem(
            icon = { Text("◉") },
            label = { Text(profile.name, maxLines = 1) },
            selected = profile.id == activeId,
            onClick = onSelect,
            modifier = Modifier.weight(1f).padding(start = 8.dp)
        )
        Box {
            IconButton(onClick = onMenu) { Text("⋯") }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = onDismissMenu) {
                DropdownMenuItem(text = { Text("Без группы") }, onClick = { onMove(null) })
                groups.forEach { group ->
                    DropdownMenuItem(text = { Text("В группу: ${group.name}") },
                        onClick = { onMove(group.id) })
                }
                if (profile.id != ModelProfileStore.DEFAULT_ID && profile.id != activeId) {
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Удалить модель", color = MaterialTheme.colorScheme.error) },
                        onClick = { onDismissMenu(); onDelete() }
                    )
                }
            }
        }
    }
}
