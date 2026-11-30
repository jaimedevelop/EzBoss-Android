package pro.ezboss.mobile

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

private enum class ProjectStockTab(val title: String) {
    Inventory("Inventory"), Purchasing("Purchasing"), Shipping("Shipping & Receiving")
}

private enum class ProjectStockEdit { Assignment, Order, Shipment }
private data class StockEdit(val row: JSONObject, val mode: ProjectStockEdit)

private val shipmentFields = listOf(
    "shippingContact" to "Shipping contact", "shipFrom" to "Ship from",
    "receivingContact" to "Receiving contact", "shipTo" to "Ship to",
)

private fun JSONObject.stockText(key: String): String = if (isNull(key)) "" else optString(key)
private fun JSONObject.stockRows(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).map { array.getJSONObject(it) }
}

@Composable
internal fun ProjectInventoryScreen(model: AuthViewModel, projectId: String, archived: Boolean, shipping: Boolean) {
    val projectPath = "projects/${Uri.encode(projectId)}"
    var tab by rememberSaveable(projectId, shipping) {
        mutableStateOf(if (shipping) ProjectStockTab.Shipping else ProjectStockTab.Inventory)
    }
    var search by rememberSaveable(projectId) { mutableStateOf("") }
    var page by rememberSaveable(projectId) { mutableIntStateOf(1) }
    var filter by rememberSaveable(projectId) { mutableStateOf<String?>(null) }
    var selected by rememberSaveable(projectId) { mutableStateOf<String?>(null) }
    var revision by remember(projectId) { mutableIntStateOf(0) }
    var result by remember(projectId) { mutableStateOf<JSONObject?>(null) }
    var error by remember(projectId) { mutableStateOf<String?>(null) }
    var editor by remember(projectId) { mutableStateOf<StockEdit?>(null) }

    val query = Uri.Builder()
    val path = if (tab == ProjectStockTab.Inventory) {
        query.appendQueryParameter("search", search).appendQueryParameter("page", page.toString())
        "$projectPath/inventory"
    } else {
        query.appendQueryParameter("projectId", projectId).appendQueryParameter("limit", "25")
            .appendQueryParameter("offset", ((page - 1) * 25).toString())
        filter?.let { query.appendQueryParameter("orderId", it) }
        "purchase-orders"
    }
    val request = path + query.build().toString()
    LaunchedEffect(request, revision) {
        result = null
        error = null
        try {
            result = model.operation(request) as JSONObject
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Could not load project records."
        }
    }
    fun openSection(section: ProjectStockTab, orderId: String? = null) {
        tab = section
        page = 1
        filter = orderId
    }
    val canManage = !archived && result?.optBoolean("canManage") == true
    selected?.let { id ->
        val close = { selected = null; revision += 1 }
        BackHandler(onBack = close)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OperationDetail(model, "purchase-orders", id, "purchasing", close, readOnlyPurchase = archived || result?.optBoolean("canChangeStatus") != true)
        }
        return
    }
    val inventory = tab == ProjectStockTab.Inventory
    val data = result
    val rows = data?.stockRows(if (inventory) "items" else "purchaseOrders").orEmpty()
    val hasMore = if (inventory) data?.optBoolean("hasMore") == true
        else page * 25 < (data?.optJSONObject("pagination")?.optInt("total") ?: 0)
    LazyColumn(
        modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(if (tab == ProjectStockTab.Shipping) tab.title else "Inventory & Purchasing",
                style = MaterialTheme.typography.headlineSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProjectStockTab.entries.forEach { section ->
                    FilterChip(selected = tab == section, onClick = { openSection(section) }, label = { Text(section.title) })
                }
            }
            if (inventory) OutlinedTextField(search, { search = it; page = 1 },
                label = { Text("Search name or SKU") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            else if (filter != null) TextButton(onClick = { openSection(tab) }) { Text("Show all purchase orders") }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { revision += 1 }) { Text("Retry") }
            }
            if (error == null && data == null) EzBossLoadingIndicator()
            if (data != null && rows.isEmpty()) Text(if (inventory) "No products found." else "No linked purchase orders.")
        }
        items(rows, key = { it.getString("id") }) { row ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (inventory) {
                        Text(row.getString("name"), style = MaterialTheme.typography.titleMedium)
                        val descriptor = listOf(row.stockText("sku"), row.stockText("unit")).filter { it.isNotEmpty() }.joinToString(" · ")
                        if (descriptor.isNotEmpty()) Text(descriptor)
                        Text("${row.stockText("available")} available · ${row.stockText("assignedQuantity")} assigned to this project")
                        val orders = row.stockRows("orders")
                        orders.forEach { order ->
                            TextButton(onClick = { openSection(ProjectStockTab.Purchasing, order.getString("id")) }) {
                                Text("${order.getString("poNumber")} · ${order.getString("status").replace('_', ' ')}")
                            }
                        }
                        if (!archived && data?.optBoolean("canAssign") == true &&
                            (row.optDouble("available", 0.0) > 0 || row.optDouble("assignedQuantity", 0.0) > 0)) {
                            TextButton(onClick = { editor = StockEdit(row, ProjectStockEdit.Assignment) }) { Text("Edit assignment") }
                        }
                        if (!archived && data?.optBoolean("canOrder") == true) {
                            TextButton(onClick = { editor = StockEdit(row, ProjectStockEdit.Order) }) {
                                Text(if (orders.isEmpty()) "Create purchase order" else "Create additional order")
                            }
                        }
                    } else {
                        Text(row.getString("poNumber"), style = MaterialTheme.typography.titleMedium)
                        Text(row.stockText("status").replace('_', ' ').replaceFirstChar { it.uppercase() })
                        StockDetail("Supplier", row.stockText("vendor"))
                        StockDetail("Cost", row.stockText("total").toDoubleOrNull()?.let {
                            NumberFormat.getCurrencyInstance(Locale.US).format(it)
                        }.orEmpty())
                        StockDetail("Order date", row.stockText("orderedAt").take(10))
                        StockDetail("Ordered by", row.stockText("orderedByName"))
                        StockDetail("Expected delivery", row.stockText("expectedDeliveryDate").take(10))
                        if (tab == ProjectStockTab.Shipping) {
                            shipmentFields.forEach { (key, label) -> StockDetail(label, row.stockText(key)) }
                            val receivers = row.optJSONArray("receivedByNames")?.let { names ->
                                (0 until names.length()).joinToString(", ") { names.getString(it) }
                            }.orEmpty()
                            StockDetail("Received by", receivers)
                            StockDetail("Received on", row.stockText("receivedAt").take(10))
                            if (canManage) TextButton(onClick = { editor = StockEdit(row, ProjectStockEdit.Shipment) }) {
                                Text("Edit shipping details")
                            }
                            TextButton(onClick = { openSection(ProjectStockTab.Purchasing, row.getString("id")) }) { Text("View in Purchasing") }
                        } else {
                            TextButton(onClick = { selected = row.getString("id") }) { Text("Manage purchase order") }
                            TextButton(onClick = { openSection(ProjectStockTab.Shipping, row.getString("id")) }) { Text("Shipping & Receiving") }
                        }
                    }
                }
            }
        }
        if (data != null && (page > 1 || hasMore)) item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { page -= 1 }, enabled = page > 1) { Text("Previous") }
                Text("Page $page", Modifier.align(androidx.compose.ui.Alignment.CenterVertically))
                TextButton(onClick = { page += 1 }, enabled = hasMore) { Text("Next") }
            }
        }
    }
    editor?.let { entry ->
        ProjectStockEditor(model, projectPath, entry, onClose = { editor = null }) {
            editor = null
            if (entry.mode == ProjectStockEdit.Assignment) page = 1
            revision += 1
        }
    }
}

@Composable
private fun StockDetail(label: String, value: String) {
    Text("$label: ${value.ifEmpty { "—" }}", style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ProjectStockEditor(model: AuthViewModel, path: String, entry: StockEdit, onClose: () -> Unit, onSaved: () -> Unit) {
    val row = entry.row
    val mode = entry.mode
    val scope = rememberCoroutineScope()
    var quantity by remember { mutableStateOf(if (mode == ProjectStockEdit.Assignment) row.stockText("assignedQuantity") else "1") }
    var vendor by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(row.stockText("expectedDeliveryDate").take(10)) }
    val shipping = remember { mutableStateMapOf(*shipmentFields.map { (key, _) -> key to row.stockText(key) }.toTypedArray()) }
    val requestId = remember { UUID.randomUUID().toString() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(onDismissRequest = { if (!busy) onClose() },
        title = { Text(when (mode) {
            ProjectStockEdit.Assignment -> "Project assignment"
            ProjectStockEdit.Order -> "New purchase order"
            ProjectStockEdit.Shipment -> "Shipment details"
        }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.stockText("name").ifEmpty { row.stockText("poNumber") })
                if (mode != ProjectStockEdit.Shipment) OutlinedTextField(quantity, { quantity = it }, enabled = !busy,
                    label = { Text("Quantity") }, singleLine = true)
                if (mode == ProjectStockEdit.Order) OutlinedTextField(vendor, { vendor = it }, enabled = !busy,
                    label = { Text("Supplier") }, singleLine = true)
                if (mode == ProjectStockEdit.Shipment) shipmentFields.forEach { (key, title) ->
                    OutlinedTextField(shipping[key].orEmpty(), { shipping[key] = it }, enabled = !busy, label = { Text(title) })
                }
                if (mode != ProjectStockEdit.Assignment) OutlinedTextField(date, { date = it }, enabled = !busy,
                    label = { Text("Expected delivery (YYYY-MM-DD)") }, singleLine = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(onClick = onClose, enabled = !busy) { Text("Cancel") } },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                val amount = quantity.toDoubleOrNull()
                if (mode != ProjectStockEdit.Shipment &&
                    (amount == null || !amount.isFinite() || amount < (if (mode == ProjectStockEdit.Assignment) 0.0 else 0.01))) {
                    error = "Enter a valid quantity."
                    return@Button
                }
                val expected: Any = date.trim().ifEmpty { null } ?: JSONObject.NULL
                val body = JSONObject()
                val (endpoint, method) = when (mode) {
                    ProjectStockEdit.Assignment -> {
                        body.put("quantity", amount).put("previousQuantity", row.getDouble("assignedQuantity"))
                        "$path/inventory/${row.getInt("id")}" to "PUT"
                    }
                    ProjectStockEdit.Order -> {
                        body.put("quantity", amount).put("productId", row.getInt("id")).put("vendor", vendor)
                            .put("expectedDeliveryDate", expected).put("requestId", requestId)
                        "$path/inventory/orders" to "POST"
                    }
                    ProjectStockEdit.Shipment -> {
                        shipping.forEach { (key, text) -> body.put(key, text) }
                        body.put("version", row.getInt("version")).put("expectedDeliveryDate", expected)
                        "$path/shipments/${Uri.encode(row.getString("id"))}" to "PATCH"
                    }
                }
                busy = true
                error = null
                scope.launch {
                    try {
                        model.operation(endpoint, method, body)
                        onSaved()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "Save could not be confirmed. Check the details and retry."
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "Saving…" else if (mode == ProjectStockEdit.Order) "Create draft" else "Save") }
        },
    )
}
