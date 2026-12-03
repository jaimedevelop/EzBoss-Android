package pro.ezboss.mobile

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.json.JSONObject

private const val MaxAttachmentBytes = 10 * 1024 * 1024

@Composable
fun ProjectDocumentationScreen(model: AuthViewModel, projectId: String, canUpload: Boolean) {
    val path = "projects/${Uri.encode(projectId)}/attachments"
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rows by remember(path) { mutableStateOf<List<JSONObject>?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var status by remember(path) { mutableStateOf<String?>(null) }
    var busy by remember(path) { mutableStateOf(true) }
    var revision by remember(path) { mutableIntStateOf(0) }
    var kind by rememberSaveable(path) { mutableStateOf("documents") }

    LaunchedEffect(path, revision) {
        error = null
        busy = true
        try {
            rows = operationRows(model.operation(path))
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            error = failure.message ?: "Could not load attachments."
        } finally {
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && canUpload) {
            val selectedKind = kind
            scope.launch {
                busy = true
                error = null
                status = null
                try {
                    val (name, bytes) = withContext(Dispatchers.IO) {
                        val resolver = context.contentResolver
                        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        } ?: uri.lastPathSegment ?: "attachment"
                        val bytes = resolver.openInputStream(uri)?.use { input ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                require(output.size() + count <= MaxAttachmentBytes) { "Choose a file no larger than 10 MB." }
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        } ?: throw IOException("Could not read the selected file.")
                        require(bytes.isNotEmpty()) { "Choose a nonempty file." }
                        name to bytes
                    }
                    val saved = model.uploadProjectAttachment("$path/$selectedKind", name, bytes)
                    rows = listOf(saved) + rows.orEmpty()
                    status = "Uploaded ${saved.getString("name")}."
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    error = failure.message ?: "Could not upload the attachment."
                } finally {
                    busy = false
                }
            }
        }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Documentation", style = MaterialTheme.typography.headlineSmall) }
        error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
        status?.let { message -> item { Text(message) } }
        if (busy) item { CircularProgressIndicator() }
        if (rows == null && !busy) item { TextButton(onClick = { revision++ }) { Text("Retry") } }
        listOf("documents" to "Documents", "files" to "Files").forEach { (section, title) ->
            item {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (canUpload) Button(onClick = { kind = section; picker.launch(arrayOf("*/*")) }, enabled = !busy && rows != null) {
                    Text(if (section == "documents") "Upload document" else "Upload file")
                }
            }
            val attachments = rows?.filter { it.optString("kind") == section }
            if (attachments?.isEmpty() == true) item { Text("No $section uploaded yet.") }
            items(attachments.orEmpty(), key = { it.getString("id") }) { attachment ->
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            val grant = model.operation("$path/${attachment.getString("id")}/download") as JSONObject
                            val url = Uri.parse(grant.getString("url"))
                            require(url.scheme == "https")
                            context.startActivity(Intent(Intent.ACTION_VIEW, url))
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            error = failure.message ?: "Could not download the attachment."
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Download ${attachment.getString("name")}") }
            }
        }
    }
}
