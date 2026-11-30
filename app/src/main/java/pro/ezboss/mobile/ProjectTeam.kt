package pro.ezboss.mobile

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
fun ProjectTeamScreen(model: AuthViewModel, projectId: String, canAdd: Boolean, openOrder: (String) -> Unit) {
    val path = "projects/${Uri.encode(projectId)}/team"
    val scope = rememberCoroutineScope()
    var team by remember(path) { mutableStateOf<JSONObject?>(null) }
    var revision by remember(path) { mutableIntStateOf(0) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var saving by remember(path) { mutableStateOf(false) }
    var adding by remember(path) { mutableStateOf(false) }
    var contact by remember(path) { mutableStateOf("") }

    LaunchedEffect(path, revision) {
        error = null
        try {
            team = model.operation(path) as JSONObject
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            error = failure.message ?: "Could not load the team."
        }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Team", style = MaterialTheme.typography.headlineSmall) }
        error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
        val data = team
        if (data == null) {
            item {
                if (error == null) CircularProgressIndicator()
                else TextButton(onClick = { revision++ }) { Text("Retry") }
            }
            return@LazyColumn
        }

        val members = teamRows(data, "members")
        val workOrdersVisible = data.optBoolean("workOrdersVisible")
        item {
            if (members.isEmpty()) Text("This project has no team members yet.")
            if (canAdd && !adding) {
                Button(onClick = { adding = true }) {
                    Text(if (members.isEmpty()) "Add members to the team!" else "Add team member")
                }
            }
            if (canAdd && adding) {
                OutlinedTextField(contact, { contact = it }, singleLine = true, enabled = !saving,
                    label = { Text("Employee email or phone number") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = contact.isNotBlank() && !saving, onClick = {
                        saving = true
                        error = null
                        scope.launch {
                            try {
                                model.operation(path, "POST", JSONObject().put("contact", contact))
                                adding = false
                                contact = ""
                                revision++
                            } catch (failure: CancellationException) {
                                throw failure
                            } catch (failure: Exception) {
                                error = failure.message ?: "Could not add the team member."
                            } finally {
                                saving = false
                            }
                        }
                    }) { Text(if (saving) "Adding…" else "Add member") }
                    TextButton(enabled = !saving, onClick = { adding = false; error = null }) { Text("Cancel") }
                }
            }
            if (!workOrdersVisible) Text("Work order details require work order access.")
            TextButton(onClick = { revision++ }, enabled = !saving) { Text("Refresh team") }
        }

        items(members, key = { it.getString("id") }) { member ->
            var expanded by remember { mutableStateOf(false) }
            OutlinedCard(Modifier.fillMaxWidth()) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(member.optString("name") + if (expanded) " ▾" else " ▸")
                }
                if (expanded) Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val assignments = teamRows(member, "assignments")
                    if (workOrdersVisible && assignments.isEmpty()) Text("No linked work order assignments.")
                    for (assignment in assignments) {
                        TextButton(onClick = { openOrder(assignment.getString("workOrderId")) }) {
                            Text("Work order ${assignment.optString("workOrderNumber")}")
                        }
                        Text("Assigned tasks", style = MaterialTheme.typography.titleSmall)
                        val tasks = teamRows(assignment, "tasks")
                        if (tasks.isEmpty()) Text("No tasks assigned.")
                        for (task in tasks) {
                            Text(task.optString("name") + if (task.optBoolean("completed")) " (completed)" else "")
                        }
                        Text("Recent workdays", style = MaterialTheme.typography.titleSmall)
                        val days = teamRows(assignment, "days")
                        if (days.isEmpty()) Text("No workdays recorded.")
                        for (day in days) {
                            val location = day.optJSONObject("location")
                            Text(day.optString("localDate"), style = MaterialTheme.typography.labelLarge)
                            Text("${teamTime(day, "clockInAt")} to ${teamTime(day, "clockOutAt")} · Worked ${teamDuration(day, "netWorkedMs")}")
                            Text("Break ${teamDuration(day, "breakDurationMs")} · Lunch ${teamDuration(day, "lunchDurationMs")}")
                            Text(if (location == null) "Clock-in GPS unavailable"
                                else String.format(Locale.ROOT, "Clock-in GPS %.5f, %.5f", location.getDouble("latitude"), location.getDouble("longitude")))
                        }
                    }
                }
            }
        }
    }
}

private fun teamRows(row: JSONObject, key: String): List<JSONObject> =
    row.optJSONArray(key)?.let { rows -> (0 until rows.length()).mapNotNull { rows.optJSONObject(it) } }.orEmpty()

private fun teamDuration(day: JSONObject, key: String): String {
    val minutes = day.optLong(key) / 60_000
    return "${minutes / 60}h ${minutes % 60}m"
}

private fun teamTime(day: JSONObject, key: String): String {
    if (day.isNull(key)) return "in progress"
    return runCatching {
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
            .withZone(ZoneId.of(day.getString("timezone")))
            .format(Instant.parse(day.getString(key)))
    }.getOrDefault(day.optString(key))
}
