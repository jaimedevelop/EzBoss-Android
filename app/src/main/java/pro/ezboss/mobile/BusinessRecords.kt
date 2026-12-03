package pro.ezboss.mobile

import android.app.DatePickerDialog
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import pro.ezboss.mobile.ui.theme.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import pro.ezboss.mobile.data.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale
import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID

private val financeKeys=listOf("date","estimate","poNumber","invoice","invoiceValue","payment","paymentMethod","paymentDate","serviceAddress","jobCompletionDate","completedFor","agent")
private val projectKeys=listOf("name","projectType","startDate","estimatedEndDate","actualEndDate","description","notes")
private val addressKeys=listOf("address","address2","city","state","zipCode")
private val projectFormSections = listOf(
    "General" to listOf("name", "projectType", "description"),
    "Service address" to addressKeys,
    "Schedule" to listOf("startDate", "estimatedEndDate", "actualEndDate"),
    "Progress and notes" to listOf("completionPercentage", "notes", "tags"),
)
private val locationLabels = mapOf(
    "address" to "Street address", "address2" to "Apt or suite (optional)", "city" to "City",
    "state" to "State", "zipCode" to "ZIP code",
)
private val projectStatuses = listOf("planning", "active", "on-hold", "completed", "invoiced", "cancelled")

@Composable fun BusinessRecordsScreen(model: AuthViewModel, destination: String, canWriteProjects: Boolean, canDeleteProjects: Boolean,
    initialProjectId: String? = null, onBackFromProject: (() -> Unit)? = null,
    onLinkedRecords: (projectId: String, section: String, archived: Boolean) -> Unit) {
    val project=destination=="projects"
    val path=if(project) "projects" else "finance-records"
    var creationStep by remember { mutableIntStateOf(0) }
    var estimateSearch by remember { mutableStateOf("") }
    var estimateOptions by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var workerOptions by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selectedEstimates by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedWorkers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var additionalLocations by remember { mutableStateOf<List<Map<String, String>>>(emptyList()) }
    var creationRequestId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var appliedArchive by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("all") }
    var appliedSearch by rememberSaveable { mutableStateOf("") }
    var appliedFilter by rememberSaveable { mutableStateOf("all") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var hasMore by remember { mutableStateOf(false) }
    var detailId by rememberSaveable(initialProjectId) { mutableStateOf(initialProjectId) }
    var detail by remember { mutableStateOf<JSONObject?>(null) }
    val scrollState = rememberScrollState()
    var rows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var clients by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var values by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
    var clientId by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("planning") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope=rememberCoroutineScope()
    val fields = if (project) projectFormSections.flatMap { it.second } else financeKeys
    LaunchedEffect(reload, page, detailId) {
        busy = true
        error = null
        selected = null
        val id = detailId
        try {
            if (id != null) {
                detail = null
                detail = model.operation("projects/${Uri.encode(id)}") as JSONObject
            } else if (project) {
                rows = emptyList()
                val query = Uri.Builder().appendQueryParameter("page", page.toString())
                    .appendQueryParameter("search", appliedSearch)
                if (appliedFilter != "all") query.appendQueryParameter("status", appliedFilter)
                if (appliedArchive) query.appendQueryParameter("archived", "true")
                val payload = model.operation("projects/list${query.build()}") as JSONObject
                rows = operationRows(payload)
                hasMore = payload.getBoolean("hasMore")
            } else {
                rows = operationRows(model.operation(path))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (id == null) { rows = emptyList(); hasMore = false }
            error = if (id != null && (e as? ApiException)?.statusCode == 404) "Project not found in this company."
                else e.message ?: "Could not load. Retry."
        } finally {
            busy = false
        }
    }
    val creating = project && selected?.has("id") == false
    val firstEstimate = estimateOptions.firstOrNull { it.optString("id") == selectedEstimates.firstOrNull() }
    val estimateClientId = firstEstimate?.optString("clientId")
    LaunchedEffect(detailId, selected != null, page, creationStep) { scrollState.scrollTo(0) }
    fun selectClient(client: JSONObject, forNewProject: Boolean) {
        clientId = client.optString("id")
        if (!forNewProject) return
        client.optJSONObject("location")?.let { location ->
            values = values + addressKeys.associateWith { key -> location.optString(key).takeUnless { location.isNull(key) }.orEmpty() }
            return
        }
        val prefix = if (client.optBoolean("billingEqualToService", true)) "billing" else "service"
        val suffixes = listOf("Address", "Address2", "City", "State", "ZipCode")
        values = values + addressKeys.zip(suffixes).associate { (field, suffix) ->
            field to client.optString(prefix + suffix).takeUnless { it == "null" }.orEmpty()
        }
    }
    fun edit(row:JSONObject) {
        if (project && !row.has("id")) creationRequestId = UUID.randomUUID().toString()
        selected=row;message=null
        val data=if(project)row else row.optJSONObject("data") ?: JSONObject()
        values=fields.associateWith{ key->(if(project && key in addressKeys)row.optJSONObject("serviceAddress")?.optString(key) else data.optString(key)).orEmpty().takeUnless{it=="null"}.orEmpty() }
        if (project) {
            values = values + ("tags" to projectTags(row).joinToString("\n"))
            if (!row.has("id")) values = values + ("completionPercentage" to "0")
        }
        clientId=row.optString("clientId","");status=row.optString("status","planning")
    }
    fun loadCreationOptions(start: Boolean = false) = scope.launch {
        busy = true
        error = null
        try {
            val options = model.operation("projects/creation-options") as JSONObject
            fun optionsFor(key: String): List<JSONObject> {
                val array = options.getJSONArray(key)
                return (0 until array.length()).map { array.getJSONObject(it) }
            }
            clients = optionsFor("clients")
            estimateOptions = optionsFor("estimates")
            workerOptions = optionsFor("workers")
            if (start) {
                creationStep = 0
                estimateSearch = ""
                selectedEstimates = emptyList()
                selectedWorkers = emptySet()
                additionalLocations = emptyList()
                edit(JSONObject())
            } else {
                selectedEstimates = selectedEstimates.filter { id -> estimateOptions.any { it.optString("id") == id } }
                selectedWorkers = selectedWorkers.intersect(workerOptions.map { it.optString("id") }.toSet())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Could not load project options. Retry."
        } finally {
            busy = false
        }
    }
    fun showLocations(skipEstimates: Boolean) {
        error = null
        if (skipEstimates) {
            selectedEstimates = emptyList()
        } else if (estimateClientId != null && clientId != estimateClientId) {
            clients.firstOrNull { it.optString("id") == estimateClientId }?.let { selectClient(it, true) }
            firstEstimate?.optJSONObject("location")?.takeIf { !it.isNull("address") && it.optString("address").isNotBlank() }?.let { location ->
                values = values + addressKeys.associateWith { key -> location.optString(key).takeUnless { location.isNull(key) }.orEmpty() }
            }
        }
        creationStep = 1
    }
    fun openProjectEditor(row: JSONObject) = scope.launch {
        busy = true
        error = null
        try {
            val groups = model.operation("clients") as JSONObject
            clients = groups.keys().asSequence().flatMap { key ->
                val group = groups.getJSONArray(key)
                (0 until group.length()).map { group.getJSONObject(it) }
            }.toList()
            edit(row)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Could not load clients. Retry."
        } finally {
            busy = false
        }
    }
    fun closeDetail() {
        if (onBackFromProject != null) {
            onBackFromProject()
        } else {
            detail = null
            detailId = null
            message = null
        }
    }
    fun changeLifecycle(row: JSONObject, archived: Boolean?) = scope.launch {
        if (busy) return@launch
        busy = true
        error = null
        message = null
        try {
            val id = Uri.encode(row.getString("id"))
            val body = JSONObject().put("version", row.getString("version"))
            if (archived == null) {
                model.operation("projects/$id", "DELETE", body)
                closeDetail()
                message = "Project deleted."
            } else {
                model.operation("projects/$id/archive", "POST", body.put("archived", archived))
                message = if (archived) "Project archived." else "Project restored."
            }
            reload++
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = (e as? ApiException)?.takeIf { it.statusCode == 409 }
                ?.let { "The project changed or has linked records. Reload it before trying again." }
                ?: e.message ?: "The project action could not be confirmed."
        } finally {
            busy = false
        }
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            title = { Text("Permanently delete this project?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    detail?.let { changeLifecycle(it, null) }
                }) { Text("Delete project") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
    }
    BackHandler(enabled = detailId != null || (project && selected != null)) {
        if (!busy) {
            if (creating && creationStep > 0) {
                creationStep--
                error = null
            } else if (selected != null) reload++ else closeDetail()
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(scrollState).imePadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        val editingProject = selected?.takeIf { project }
        if (editingProject != null) {
            if (creating) {
                OutlinedButton(onClick = {
                    selected = null
                    reload++
                }, enabled = !busy) { Text("← Back to Projects") }
            }
            Text(
                if (editingProject.has("id")) "Edit Project" else "Create New Project",
                style = MaterialTheme.typography.titleLarge,
            )
            HorizontalDivider()
        } else if (detailId == null) {
            PageHeading(if (project) "Projects" else "Finances", if (project) "Projects, clients and progress" else "Records and linked payment summaries")
        }
        if(busy)EzBossLoadingIndicator()
        error?.let{Text(it,color=MaterialTheme.colorScheme.error)};message?.let{Text(it)}
        if (selected == null && detailId != null) {
            TextButton(onClick = { closeDetail() }, enabled = !busy) { Text(if (onBackFromProject == null) "Back to projects" else "Back to estimates") }
            detail?.let { row ->
                val archived = !row.isNull("archivedAt")
                RecordDetailHeading(
                    title = row.optString("name"),
                    subtitle = listOf(row.optString("projectNumber"), row.optString("clientName"))
                        .filter { it.isNotBlank() }.joinToString(" · "),
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canWriteProjects && !archived) OutlinedButton(onClick = { openProjectEditor(row) }, enabled = !busy) {
                        Text("Edit")
                    }
                    if (canWriteProjects) OutlinedButton(onClick = { changeLifecycle(row, !archived) }, enabled = !busy) {
                        Text(if (archived) "Restore" else "Archive")
                    }
                    if (canDeleteProjects) OutlinedButton(onClick = { confirmDelete = true }, enabled = !busy) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
                Surface(shape = EzBossDesign.ControlShape, color = EzBossDesign.Surface,
                    border = BorderStroke(1.dp, EzBossDesign.Border)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Overview", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = EzBossDesign.OrangeDark,
                                style = MaterialTheme.typography.labelLarge)
                            HorizontalDivider(Modifier.width(88.dp), thickness = 2.dp, color = EzBossDesign.Orange)
                        }
                        listOf("Documents" to "documents", "Documentation" to "documentation", "Work orders" to "work-orders", "Team" to "team",
                            "Inventory & Purchasing" to "inventory-purchasing", "Shipping & Receiving" to "shipments", "Punch-list" to "punch-list", "Inspections" to "inspections", "Financials" to "financials"
                        ).forEach { (title, section) ->
                            TextButton(onClick = { onLinkedRecords(row.getString("id"), section, archived) }, enabled = !busy) {
                                Text(title, color = EzBossDesign.Muted)
                            }
                        }
                    }
                }
                Surface(Modifier.fillMaxWidth(), shape = EzBossDesign.ControlShape, color = EzBossDesign.Surface,
                    border = BorderStroke(1.dp, EzBossDesign.Border)) {
                    Column(Modifier.padding(EzBossDesign.PagePadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.optString("projectType").takeIf { it.isNotBlank() && it != "null" }?.let { Text("Type: $it") }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Status")
                            val projectStatus = row.optString("status")
                            StatusBadge(projectStatus.replace('-', ' ').replaceFirstChar { it.titlecase() }, projectStatus)
                            if (archived) Text("Archived")
                        }
                    }
                }
                Surface(Modifier.fillMaxWidth(), shape = EzBossDesign.CardShape, color = EzBossDesign.Surface,
                    border = BorderStroke(1.dp, EzBossDesign.Border)) {
                    Column(Modifier.padding(EzBossDesign.PagePadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Project Details", style = MaterialTheme.typography.titleMedium)
                        Text("Start: ${row.optString("startDate")}")
                        Text("Estimated end: ${row.optString("estimatedEndDate")}")
                        if (!row.isNull("actualEndDate")) Text("Actual end: ${row.optString("actualEndDate")}")
                        val tags = projectTags(row)
                        if (tags.isNotEmpty()) Text("Tags: " + tags.joinToString(", "))
                        Text("Progress: ${row.optString("completionPercentage")}%")
                        projectMoney(row, "currentBudget")?.let { Text("Budget: $it") }
                        projectMoney(row, "actualCost")?.let { Text("Spent: $it") }
                        row.optJSONObject("serviceAddress")?.let { address ->
                            Text("Primary location: " + addressKeys.map { address.optString(it) }.filter { it.isNotBlank() }.joinToString(", "))
                        }
                        row.optJSONArray("additionalLocations")?.let { sites ->
                            for (index in 0 until sites.length()) {
                                val site = sites.getJSONObject(index)
                                Text("Additional location ${index + 1}: " + addressKeys.map { site.optString(it) }
                                    .filter { it.isNotBlank() }.joinToString(", "))
                            }
                        }
                        row.optJSONArray("workers")?.takeIf { it.length() > 0 }?.let { workers ->
                            Text("Workers: " + (0 until workers.length()).joinToString(", ") { workers.getJSONObject(it).getString("name") })
                        }
                        listOf("description", "notes").forEach { key ->
                            row.optString(key).takeIf { it.isNotBlank() && it != "null" }?.let { Text(it) }
                        }
                    }
                }
                if (error != null) TextButton(onClick = { reload++ }, enabled = !busy) { Text("Reload project") }
            }
            if (!busy && detail == null) TextButton(onClick = { reload++ }) { Text("Retry") }
        } else if (selected == null && project) {
            OutlinedTextField(search, { search = it }, label = { Text("Search by name, number, or client") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            var statusesExpanded by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { statusesExpanded = true }) {
                    Text(if (filter == "all") "All statuses" else filter)
                }
                DropdownMenu(expanded = statusesExpanded, onDismissRequest = { statusesExpanded = false }) {
                    (listOf("all") + projectStatuses).forEach { value ->
                        DropdownMenuItem(text = { Text(if (value == "all") "All statuses" else value) }, onClick = {
                            filter = value
                            statusesExpanded = false
                        })
                    }
                }
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = showArchived, onCheckedChange = { showArchived = it })
                Text("Archived projects")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    appliedSearch = search
                    appliedFilter = filter
                    appliedArchive = showArchived
                    page = 1
                    reload++
                }, enabled = !busy && search.length <= 500) { Text("Apply filters") }
                TextButton(onClick = { reload++ }, enabled = !busy) { Text("Refresh / retry") }
            }
            if (canWriteProjects) Button(onClick = { loadCreationOptions(start = true) }, enabled = !busy) { Text("Create project") }
            rows.forEach { row ->
                WorkspaceRecord(row.optString("name"), listOf("projectNumber", "clientName", "status").joinToString(" · ") { row.optString(it) }) {
                    if (!busy) { message = null; detailId = row.getString("id") }
                }
            }
            if (rows.isEmpty() && !busy && error == null) Text("No projects found.")
            if (page > 1 || hasMore) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { page-- }, enabled = !busy && page > 1) { Text("Previous") }
                Text("Page $page")
                TextButton(onClick = { page++ }, enabled = !busy && hasMore) { Text("Next") }
            }
        } else if (selected == null) {
            TextButton(onClick = { reload++ }, enabled = !busy) { Text("Refresh / retry") }
            Button(onClick = { edit(JSONObject().put("id", UUID.randomUUID().toString()).put("data", JSONObject())) }, enabled = !busy) {
                Text("Create manual record")
            }
            rows.forEach { row ->
                WorkspaceRecord(row.optJSONObject("data")?.optString("invoice")?.takeIf { it.isNotBlank() } ?: row.optString("id"), row.optString("status", "")) { edit(row) }
            }
            if (rows.isEmpty() && !busy && error == null) Text("No records in this company.")
        } else {
            val row=selected!!
            val field: @Composable (String) -> Unit = { key ->
                OutlinedTextField(
                    value = values[key].orEmpty(),
                    onValueChange = { values = values + (key to it) },
                    label = { Text(if (key == "tags") "Tags (one per line)" else key.replace(Regex("([a-z])([A-Z])"),"$1 $2")) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                )
            }
            if (creating) {
                Text("Step ${creationStep + 1} of 3", style = MaterialTheme.typography.labelLarge)
                when (creationStep) {
                    0 -> {
                        Text("Add existing estimates", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(estimateSearch, { estimateSearch = it }, label = { Text("Search estimates") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                        Text("${selectedEstimates.size} selected · Select estimates for the same client.")
                        val matches = estimateOptions.filter {
                            "${it.optString("estimateNumber")} ${it.optString("clientName")}".contains(estimateSearch.trim(), ignoreCase = true)
                        }
                        if (matches.isEmpty()) Text(if (estimateSearch.isBlank()) "No available estimates." else "No matching estimates.")
                        matches.forEach { estimate ->
                            val id = estimate.optString("id")
                            ProjectOptionCheckbox(
                                "${estimate.optString("estimateNumber")} · ${estimate.optString("clientName")}",
                                id in selectedEstimates, !busy && (estimateClientId == null || estimateClientId == estimate.optString("clientId")),
                            ) { checked -> selectedEstimates = if (checked) selectedEstimates + id else selectedEstimates - id }
                        }
                        OutlinedButton(onClick = { showLocations(true) }, enabled = !busy) { Text("No existing estimates") }
                        TextButton(onClick = { loadCreationOptions() }, enabled = !busy) { Text("Refresh estimates") }
                        Button(onClick = { showLocations(false) }, enabled = !busy && selectedEstimates.isNotEmpty()) { Text("Continue") }
                    }
                    1 -> {
                        Text("Add workers and locations", style = MaterialTheme.typography.titleMedium)
                        Text("Who's working and where?")
                        Text("Workers (optional)", style = MaterialTheme.typography.titleSmall)
                        if (workerOptions.isEmpty()) Text("No active workers available.")
                        workerOptions.forEach { worker ->
                            val id = worker.optString("id")
                            ProjectOptionCheckbox(worker.optString("name"), id in selectedWorkers, !busy) { checked ->
                                selectedWorkers = if (checked) selectedWorkers + id else selectedWorkers - id
                            }
                        }
                        var clientMenu by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { clientMenu = true }, enabled = !busy && estimateClientId == null) {
                                Text(clients.firstOrNull { it.optString("id") == clientId }?.optString("name") ?: "Select a client")
                            }
                            DropdownMenu(expanded = clientMenu, onDismissRequest = { clientMenu = false }) {
                                clients.forEach { client ->
                                    DropdownMenuItem(text = { Text(client.optString("name")) }, onClick = {
                                        selectClient(client, true)
                                        clientMenu = false
                                    })
                                }
                            }
                        }
                        Text("Primary location", style = MaterialTheme.typography.titleSmall)
                        ProjectLocationFields(values, !busy) { key, value -> values = values + (key to value) }
                        additionalLocations.forEachIndexed { index, location ->
                            Text("Additional location ${index + 1}", style = MaterialTheme.typography.titleSmall)
                            ProjectLocationFields(location, !busy) { key, value ->
                                additionalLocations = additionalLocations.mapIndexed { position, site ->
                                    if (position == index) site + (key to value) else site
                                }
                            }
                            TextButton(onClick = {
                                additionalLocations = additionalLocations.filterIndexed { position, _ -> position != index }
                            }, enabled = !busy) { Text("Remove location") }
                        }
                        OutlinedButton(onClick = { additionalLocations = additionalLocations + listOf(emptyMap()) },
                            enabled = !busy && additionalLocations.size < 25) { Text("Add another location") }
                        Button(onClick = {
                            val required = addressKeys.filter { it != "address2" }
                            if (clientId.isBlank() || (listOf(values) + additionalLocations).any { site ->
                                    required.any { site[it].isNullOrBlank() }
                                }) {
                                error = "Select a client and complete each location."
                            } else {
                                error = null
                                creationStep = 2
                            }
                        }, enabled = !busy) { Text("Continue") }
                    }
                    else -> {
                        Text("Project details", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(values["name"].orEmpty(), { values = values + ("name" to it) },
                            label = { Text("Project name") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                        listOf("startDate" to "Start date", "estimatedEndDate" to "Estimated end date").forEach { (key, label) ->
                            val context = LocalContext.current
                            val date = values[key]?.takeIf { it.isNotEmpty() }
                            OutlinedButton(enabled = !busy, onClick = {
                                val initial = (date ?: values["startDate"]?.takeIf { it.isNotEmpty() })?.let(LocalDate::parse) ?: LocalDate.now()
                                DatePickerDialog(context, { _, year, month, day ->
                                    values = values + (key to LocalDate.of(year, month + 1, day).toString())
                                }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
                            }) { Text(if (date == null) "Set ${label.lowercase()}" else "$label: $date") }
                        }
                        OutlinedTextField(values["budget"].orEmpty(), { values = values + ("budget" to it) },
                            label = { Text("Budget (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                            enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        OutlinedTextField(values["description"].orEmpty(), { values = values + ("description" to it) },
                            label = { Text("Description (optional)") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                    }
                }
            } else if (project) {
                projectFormSections.forEachIndexed { index, (title, keys) ->
                    if (index > 0) HorizontalDivider()
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    keys.forEach { field(it) }
                    if (index == 0) {
                        Text("Client: " + clients.firstOrNull { it.optString("id") == clientId }?.optString("name").orEmpty())
                        clients.forEach { client ->
                            TextButton(onClick = { selectClient(client, !row.has("id")) }, enabled = !busy) { Text(client.optString("name")) }
                        }
                        Text("Status: $status")
                        projectStatuses.chunked(2).forEach { group ->
                            Row {
                                group.forEach { value ->
                                    TextButton(onClick = { status = value }, enabled = !busy) { Text(value) }
                                }
                            }
                        }
                    }
                }
            } else {
                val summary=row.optJSONObject("paymentSummary")
                if(summary!=null)Text("Ledger: "+summary.optString("paid")+" / "+summary.optString("total")+" · "+summary.optString("status"))
                Text("Manual record fields do not alter the invoice payment ledger. Record payments or refunds on the document.")
                financeKeys.forEach { field(it) }
            }
            if (!creating || creationStep == 2) Button(enabled=!busy,onClick={scope.launch{
                busy=true;error=null;message=null
                try {
                    if(project) {
                        val body=JSONObject();projectKeys.forEach{body.put(it,values[it].orEmpty())};body.put("clientId",clientId).put("status",status)
                        val address=JSONObject();addressKeys.forEach{address.put(it,values[it].orEmpty())};body.put("serviceAddress",address)
                        val actualEnd = values["actualEndDate"].orEmpty().trim()
                        body.put("actualEndDate", actualEnd.ifEmpty { null } ?: JSONObject.NULL)
                        val completion = values["completionPercentage"]?.toDoubleOrNull()
                        if (completion == null || completion !in 0.0..100.0) {
                            error = "Enter a completion percentage from 0 to 100."
                            return@launch
                        }
                        body.put("completionPercentage", completion)
                        val tagText = values["tags"].orEmpty()
                        if (tagText != projectTags(row).joinToString("\n")) {
                            body.put("tags", JSONArray(tagText.lines().map { it.trim() }.filter { it.isNotEmpty() }))
                        }
                        if (row.has("id")) body.put("version", row.getString("version"))
                        else {
                            val budgetText = values["budget"].orEmpty().trim()
                            val separator = DecimalFormatSymbols.getInstance().decimalSeparator
                            val budget = if (budgetText.isEmpty()) 0.0 else budgetText.replace(separator, '.').toDoubleOrNull()
                            if (budget == null || !budget.isFinite() || budget < 0) {
                                error = "Enter a valid budget."
                                return@launch
                            }
                            val start = values["startDate"].orEmpty()
                            val end = values["estimatedEndDate"].orEmpty()
                            if (values["name"].isNullOrBlank() || start.isEmpty() || end.isEmpty() || end < start) {
                                error = "Enter a project name and valid dates with the end on or after the start."
                                return@launch
                            }
                            body.put("creationRequestId", creationRequestId)
                                .put("linkEstimateIds", JSONArray(selectedEstimates))
                                .put("assignedEmployees", JSONArray(selectedWorkers.sorted()))
                                .put("additionalLocations", JSONArray(additionalLocations.map { JSONObject(it) }))
                                .put("originalBudget", budget)
                                .put("currentBudget", budget)
                        }
                        val result = model.operation(path+(if(row.has("id"))"/"+row.getString("id") else ""),if(row.has("id"))"PATCH" else "POST",body)
                        if (creating) detailId = (result as? JSONObject)?.optString("id")?.takeIf { it.isNotBlank() }
                    } else {
                        val data=JSONObject();financeKeys.forEach{data.put(it,values[it].orEmpty())}
                        if(row.has("version"))model.operation(path+"/"+row.getString("id"),"PUT",JSONObject().put("version",row.getInt("version")).put("data",data))
                        else model.operation(path,"POST",JSONObject().put("records",JSONArray().put(JSONObject().put("id",row.getString("id")).put("data",data))))
                    }
                    if (project && !row.has("id")) {
                        appliedArchive = false
                        showArchived = false
                        page = 1
                    }
                    message="Saved";reload++
                } catch (e: CancellationException) {
                    throw e
                } catch(e:Exception){error=e.message ?: "Save was not confirmed. Reload before retrying."} finally{busy=false}
            }}) {
                Text(if (!project) "Save" else if (row.has("id")) "Save Changes" else "Create Project")
            }
            if (!creating || creationStep > 0) {
                TextButton(onClick = {
                    if (creating) {
                        creationStep--
                        error = null
                    } else {
                        selected = null
                        reload++
                    }
                }, enabled = !busy) {
                    Text(if (creating) "Back" else if (project) "Cancel" else "Discard / reload")
                }
            }
        }
    }
}

@Composable
private fun ProjectOptionCheckbox(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label)
    }
}

@Composable
private fun ProjectLocationFields(location: Map<String, String>, enabled: Boolean, onChange: (String, String) -> Unit) {
    addressKeys.forEach { key ->
        OutlinedTextField(location[key].orEmpty(), { onChange(key, it) },
            label = { Text(locationLabels.getValue(key)) }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled)
    }
}

private fun projectMoney(row: JSONObject, key: String): String? =
    (row.opt(key) as? Number)?.let { NumberFormat.getCurrencyInstance(Locale.US).format(it) }

private fun projectTags(row: JSONObject): List<String> = row.optJSONArray("tags")?.let { tags ->
    (0 until tags.length()).map { tags.getString(it) }
}.orEmpty()
