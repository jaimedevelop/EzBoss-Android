package pro.ezboss.mobile

import android.app.DatePickerDialog
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import pro.ezboss.mobile.ui.theme.WorkspaceRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private val inspectionStatuses = mapOf(
    "" to "Pending", "passed" to "Passed", "needs_work" to "Need Work", "failed" to "Failed",
)

@Composable
private fun inspectionStatusColors(status: String): Pair<Color, Color> = when (status) {
    "passed" -> Color(0xFFDCFCE7) to Color(0xFF14532D)
    "needs_work" -> Color(0xFFFEF9C3) to Color(0xFF713F12)
    "failed" -> Color(0xFFFEE2E2) to Color(0xFF7F1D1D)
    else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun ProjectInspectionsScreen(
    model: AuthViewModel, projectId: String, canAdd: Boolean,
    onOpenWorkOrder: (String) -> Unit, onOpenEntries: (String, Boolean) -> Unit,
) {
    val path = "projects/${Uri.encode(projectId)}/inspections"
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val workOrders = rememberProjectWorkOrders(model, projectId)
    var rows by remember(path) { mutableStateOf<List<JSONObject>?>(null) }
    var loadError by remember(path) { mutableStateOf<String?>(null) }
    var saveError by remember(path) { mutableStateOf<String?>(null) }
    var revision by remember(path) { mutableIntStateOf(0) }
    var saving by remember(path) { mutableStateOf(false) }
    var requestId by rememberSaveable(path) { mutableStateOf<String?>(null) }
    var location by rememberSaveable(path) { mutableStateOf("") }
    var inspectionName by rememberSaveable(path) { mutableStateOf("") }
    var inspectionReason by rememberSaveable(path) { mutableStateOf("") }
    var status by rememberSaveable(path) { mutableStateOf("") }
    var failureReason by rememberSaveable(path) { mutableStateOf("") }
    var inspectorName by rememberSaveable(path) { mutableStateOf("") }
    var previous by rememberSaveable(path) { mutableStateOf(false) }
    var notes by rememberSaveable(path) { mutableStateOf("") }
    var date by rememberSaveable(path) { mutableStateOf("") }
    var requiredItems by rememberSaveable(path) { mutableStateOf("") }
    var editingId by rememberSaveable(path) { mutableStateOf<String?>(null) }
    val validDraft = listOf(inspectionName, inspectorName, location).all { it.trim().length in 1..250 } &&
        listOf(notes, requiredItems, inspectionReason, failureReason).all { it.length <= 4000 } &&
        (status != "failed" || failureReason.isNotBlank())

    LaunchedEffect(path, revision) {
        loadError = null
        try {
            rows = operationRows(model.operation(path))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            loadError = error.message ?: "Could not load inspections."
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Inspections", style = MaterialTheme.typography.headlineSmall)
            if (requestId == null) saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (canAdd && rows != null) {
            item {
                val id = requestId
                if (id == null) {
                    Button(enabled = !saving, onClick = {
                        editingId = null
                        requiredItems = ""
                        location = ""
                        inspectorName = ""
                        inspectionName = ""
                        inspectionReason = ""
                        status = ""
                        failureReason = ""
                        previous = false
                        notes = ""
                        date = LocalDate.now().toString()
                        saveError = null
                        requestId = UUID.randomUUID().toString()
                    }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Add Inspection")
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (editingId == null) {
                            for (isPrevious in listOf(true, false)) {
                                val label = if (isPrevious) "Previous Inspection" else "Upcoming Inspection"
                                FilterChip(
                                    selected = previous == isPrevious,
                                    onClick = { previous = isPrevious },
                                    label = { Text(label) },
                                    enabled = !saving,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                )
                            }
                            OutlinedButton(enabled = !saving, onClick = {
                                val selected = LocalDate.parse(date)
                                DatePickerDialog(context, { _, year, month, day ->
                                    date = LocalDate.of(year, month + 1, day).toString()
                                }, selected.year, selected.monthValue - 1, selected.dayOfMonth).show()
                            }) { Text("Date: $date") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(inspectionName, { inspectionName = it }, Modifier.weight(1f), enabled = !saving,
                                label = { Text("Inspection Name") }, singleLine = true)
                            OutlinedTextField(inspectorName, { inspectorName = it }, Modifier.weight(1f), enabled = !saving,
                                label = { Text("Inspector Name") }, singleLine = true)
                        }
                        OutlinedTextField(inspectionReason, { inspectionReason = it }, Modifier.fillMaxWidth(),
                            enabled = !saving, label = { Text("Reason for inspection") })
                        OutlinedTextField(location, { location = it }, Modifier.fillMaxWidth(), enabled = !saving,
                            label = { Text("Location") }, singleLine = true)
                        OutlinedTextField(requiredItems, { requiredItems = it }, Modifier.fillMaxWidth(), enabled = !saving,
                            label = { Text("Required Items") }, minLines = 3, maxLines = 8)
                        OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), enabled = !saving,
                            label = { Text("Note") }, minLines = 3, maxLines = 8)
                        Text("Status")
                        for ((value, label) in inspectionStatuses) {
                            val (background, foreground) = inspectionStatusColors(value)
                            FilterChip(selected = status == value, onClick = { status = value },
                                label = { Text(label) }, enabled = !saving,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = background, selectedLabelColor = foreground,
                                ))
                        }
                        if (status == "failed") {
                            OutlinedTextField(failureReason, { failureReason = it }, Modifier.fillMaxWidth(),
                                enabled = !saving, label = { Text("Failure Reason") })
                        }
                        saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = validDraft && !saving, onClick = {
                                if (saving) return@Button
                                saving = true
                                saveError = null
                                val inspectionId = editingId
                                val endpoint = if (inspectionId == null) path else "$path/${Uri.encode(inspectionId)}"
                                val body = JSONObject().put("requiredItems", requiredItems).put("notes", notes)
                                    .put("inspectionName", inspectionName).put("inspectorName", inspectorName)
                                    .put("location", location).put("inspectionReason", inspectionReason)
                                    .put("status", status).put("failureReason", failureReason)
                                if (inspectionId == null) {
                                    body.put("id", id).put("scheduledDate", date)
                                        .put("inspectionType", if (previous) "previous" else "upcoming")
                                }
                                scope.launch {
                                    try {
                                        val inspection = model.operation(endpoint, if (inspectionId == null) "POST" else "PATCH", body) as JSONObject
                                        rows = (rows.orEmpty().filter { it.getString("id") != inspection.getString("id") } + inspection)
                                            .sortedWith(compareBy({ it.getString("scheduledDate") }, { it.getString("id") }))
                                        requestId = null
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (error: Exception) {
                                        saveError = error.message ?: "Could not save the inspection."
                                    } finally {
                                        saving = false
                                    }
                                }
                            }) {
                                Text(when {
                                    saving -> "Saving…"
                                    else -> "Save Inspection"
                                })
                            }
                            TextButton(enabled = !saving, onClick = { requestId = null }) { Text("Cancel") }
                        }
                    }
                }
            }
        }
        val inspections = rows
        val error = loadError
        when {
            error != null -> item {
                Text(error, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { revision++ }) { Text("Retry") }
            }
            inspections == null -> item { CircularProgressIndicator() }
            inspections.isEmpty() -> item { Text("No inspections yet.") }
            else -> items(inspections, key = { it.getString("id") }) { inspection ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        val inspectionId = inspection.getString("id")
                        val scheduledDate = inspection.getString("scheduledDate")
                        val previousInspection = when (inspection.optString("inspectionType")) {
                            "previous" -> true
                            "upcoming" -> false
                            else -> scheduledDate < LocalDate.now().toString()
                        }
                        val hasPunchList = inspection.optBoolean("hasPunchList")
                        Text(inspection.optString("inspectionName").ifBlank {
                            if (previousInspection) "Previous Inspection" else "Upcoming Inspection"
                        }, style = MaterialTheme.typography.titleMedium)
                        val outcome = inspection.optString("status")
                        val (background, foreground) = inspectionStatusColors(outcome)
                        Surface(color = background, contentColor = foreground, shape = MaterialTheme.shapes.small) {
                            Text(inspectionStatuses[outcome] ?: "Pending", Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                        inspection.optString("inspectionReason").takeIf { it.isNotBlank() }?.let { Text(it) }
                        if (outcome == "failed") Text("Failure Reason: ${inspection.optString("failureReason")}")
                        inspection.optString("inspectorName").takeIf { it.isNotEmpty() }?.let { Text(it) }
                        Text(scheduledDate, style = MaterialTheme.typography.bodyMedium)
                        inspection.getString("location").takeIf { it.isNotEmpty() }?.let { Text(it) }
                        val inspectionNotes = inspection.optString("notes")
                        if (inspectionNotes.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("Note", style = MaterialTheme.typography.titleSmall)
                            Text(inspectionNotes)
                        }
                        val items = inspection.optString("requiredItems")
                        if (items.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text("Required Items", style = MaterialTheme.typography.titleSmall)
                            Text(items)
                        }
                        if (canAdd && requestId == null) {
                            TextButton(enabled = !saving, onClick = {
                                editingId = inspectionId
                                requestId = inspectionId
                                inspectionName = inspection.optString("inspectionName")
                                inspectorName = inspection.optString("inspectorName")
                                inspectionReason = inspection.optString("inspectionReason")
                                location = inspection.optString("location")
                                status = outcome
                                failureReason = inspection.optString("failureReason")
                                notes = inspectionNotes
                                requiredItems = items
                                saveError = null
                                scope.launch { listState.scrollToItem(0) }
                            }) { Text("Edit Inspection") }
                        }
                        TextButton(enabled = !saving && requestId == null, onClick = {
                            onOpenEntries(inspectionId, false)
                        }) { Text("Update Notes") }
                        if (hasPunchList || canAdd) {
                            TextButton(enabled = !saving && requestId == null, onClick = {
                                if (saving) return@TextButton
                                if (hasPunchList) {
                                    onOpenEntries(inspectionId, true)
                                } else {
                                    saving = true
                                    saveError = null
                                    scope.launch {
                                        try {
                                            model.operation("$path/$inspectionId/punch-list", "POST", JSONObject())
                                            rows = rows?.map { row ->
                                                if (row.getString("id") == inspectionId) {
                                                    JSONObject(row.toString()).put("hasPunchList", true)
                                                } else row
                                            }
                                            onOpenEntries(inspectionId, true)
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (error: Exception) {
                                            saveError = error.message ?: "Could not create the punch list."
                                            listState.scrollToItem(0)
                                        } finally {
                                            saving = false
                                        }
                                    }
                                }
                            }) { Text(if (hasPunchList) "Open Punch List" else "Create punchlist") }
                        }
                    }
                }
            }
        }
        projectWorkOrders(workOrders, onOpenWorkOrder)
    }
}

@Composable
fun ProjectUpdateNotesScreen(
    model: AuthViewModel, path: String, title: String, canAdd: Boolean,
    punchList: Boolean = false, projectId: String? = null, inspectionPunchList: Boolean = false, onOpenWorkOrder: (String) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val workOrders = if (projectId != null) rememberProjectWorkOrders(model, projectId) else null
    var rows by remember(path) { mutableStateOf<List<JSONObject>?>(null) }
    var loadError by remember(path) { mutableStateOf<String?>(null) }
    var saveError by remember(path) { mutableStateOf<String?>(null) }
    var statusError by remember(path) { mutableStateOf<String?>(null) }
    var addingItem by rememberSaveable(path) { mutableStateOf(false) }
    var revision by remember(path) { mutableIntStateOf(0) }
    var saving by remember(path) { mutableStateOf(false) }
    var requestId by rememberSaveable(path) { mutableStateOf<String?>(null) }
    var itemName by rememberSaveable(path) { mutableStateOf("") }
    var itemLocation by rememberSaveable(path) { mutableStateOf("") }
    var note by rememberSaveable(path) { mutableStateOf("") }

    LaunchedEffect(path, revision) {
        loadError = null
        try {
            rows = operationRows(model.operation(path))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            loadError = error.message ?: if (punchList) "Could not load the punch-list." else "Could not load update notes."
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(title, style = MaterialTheme.typography.headlineSmall) }
        val notes = rows
        val error = loadError
        when {
            error != null -> item {
                Text(error, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { revision++ }) { Text("Retry") }
            }
            notes == null -> item { CircularProgressIndicator() }
            else -> {
                if (punchList) item {
                    val prepItems = notes.filter { it.has("completed") }
                    Text(if (prepItems.isEmpty()) "No punch-list items yet."
                        else "${prepItems.count { !it.getBoolean("completed") }} of ${prepItems.size} items open")
                    statusError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                if (canAdd) item {
                    val id = requestId
                    if (id == null) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (punchList) Button(enabled = !saving, onClick = {
                                addingItem = true
                                itemName = ""
                                itemLocation = ""
                                requestId = UUID.randomUUID().toString()
                                note = ""
                                saveError = null
                            }) { Text("Add Punch-list Item") }
                            if (!inspectionPunchList) TextButton(enabled = !saving, onClick = {
                                addingItem = false
                                requestId = UUID.randomUUID().toString()
                                note = ""
                                saveError = null
                            }) { Text("Add Update Note") }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (addingItem) {
                                OutlinedTextField(itemName, { itemName = it }, Modifier.fillMaxWidth(), enabled = !saving,
                                    label = { Text("Name") }, singleLine = true)
                                OutlinedTextField(itemLocation, { itemLocation = it }, Modifier.fillMaxWidth(), enabled = !saving,
                                    label = { Text("Location") }, singleLine = true)
                            }
                            OutlinedTextField(
                                value = note, onValueChange = { note = it }, label = { Text(if (addingItem) "Reason" else "Update note") },
                                minLines = 3, maxLines = 8, enabled = !saving, modifier = Modifier.fillMaxWidth(),
                            )
                            saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !saving && note.isNotBlank() && note.length <= 4000 &&
                                    (!addingItem || listOf(itemName, itemLocation).all { it.trim().length in 1..250 }), onClick = {
                                    if (saving) return@Button
                                    saving = true
                                    saveError = null
                                    val body = JSONObject().put("id", id).put("text", note)
                                    if (addingItem) body.put("kind", "item").put("name", itemName).put("location", itemLocation)
                                    scope.launch {
                                        try {
                                            val saved = model.operation(path, "POST", body) as JSONObject
                                            rows = listOf(saved) + rows.orEmpty().filter { it.getString("id") != saved.getString("id") }
                                            requestId = null
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (error: Exception) {
                                            saveError = error.message ?: if (addingItem) "Could not save the punch-list item." else "Could not save the update note."
                                        } finally {
                                            saving = false
                                        }
                                    }
                                }) { Text(if (saving) "Saving…" else if (addingItem) "Save Item" else "Save Note") }
                                TextButton(enabled = !saving, onClick = { requestId = null }) { Text("Cancel") }
                            }
                        }
                    }
                }
                if (!punchList && notes.isEmpty()) item { Text("No update notes yet.") }
                items(notes, key = { it.getString("id") }) { row ->
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            if (punchList && row.has("completed")) {
                                val completed = row.getBoolean("completed")
                                val name = row.optString("name")
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Checkbox(checked = completed, enabled = canAdd && !saving, onCheckedChange = { checked ->
                                        saving = true
                                        statusError = null
                                        scope.launch {
                                            try {
                                                val itemId = row.getString("id")
                                                val body = JSONObject().put("completed", checked)
                                                val updated = model.operation("$path/$itemId", "PATCH", body) as JSONObject
                                                rows = rows?.map { if (it.getString("id") == itemId) updated else it }
                                            } catch (error: CancellationException) {
                                                throw error
                                            } catch (error: Exception) {
                                                statusError = error.message ?: "Could not update the item."
                                            } finally {
                                                saving = false
                                            }
                                        }
                                    })
                                    Text(name.ifBlank { row.getString("text") })
                                }
                                if (name.isNotBlank()) {
                                    Text(row.optString("location"))
                                    Text(row.getString("text"))
                                }
                            } else {
                                Text(row.getString("text"))
                                val createdAt = row.getString("createdAt")
                                val date = runCatching { Instant.parse(createdAt).atZone(ZoneId.systemDefault()).toLocalDate().toString() }
                                    .getOrDefault(createdAt.take(10))
                                Text(if (punchList) "Update note · $date" else date, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        if (workOrders != null) projectWorkOrders(workOrders, onOpenWorkOrder)
    }
}

private class ProjectWorkOrders {
    var rows by mutableStateOf<List<JSONObject>?>(null)
    var error by mutableStateOf<String?>(null)
    var revision by mutableIntStateOf(0)
}

@Composable
private fun rememberProjectWorkOrders(model: AuthViewModel, projectId: String): ProjectWorkOrders {
    val state = remember(projectId) { ProjectWorkOrders() }
    LaunchedEffect(projectId, state.revision) {
        state.error = null
        val query = Uri.Builder().appendQueryParameter("projectId", projectId).build()
        try {
            state.rows = operationRows(model.operation("work-orders$query"))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            state.error = error.message ?: "Could not load work orders."
        }
    }
    return state
}

private fun LazyListScope.projectWorkOrders(state: ProjectWorkOrders, onOpen: (String) -> Unit) {
    item { Text("Work Orders", style = MaterialTheme.typography.titleLarge) }
    val error = state.error
    val rows = state.rows
    when {
        error != null -> item {
            Text(error, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { state.revision++ }) { Text("Retry") }
        }
        rows == null -> item { CircularProgressIndicator() }
        rows.isEmpty() -> item { Text("No linked work orders.") }
        else -> items(rows, key = { "work-order-" + it.getString("id") }) { row ->
            val subtitle = listOf(row.optString("customerName"), row.optString("status"))
                .filter { it.isNotBlank() }.joinToString(" · ")
            WorkspaceRecord(row.getString("woNumber"), subtitle) { onOpen(row.getString("id")) }
        }
    }
}
