package pro.ezboss.mobile

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material3.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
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
    var canOrder by remember(projectId) { mutableStateOf(false) }
    var showCatalog by rememberSaveable(projectId) { mutableStateOf(false) }
    var draftId by rememberSaveable(projectId) { mutableStateOf<String?>(null) }
    var orderBusy by remember(projectId) { mutableStateOf(false) }
    var orderError by remember(projectId) { mutableStateOf<String?>(null) }
    var toast by remember(projectId) { mutableStateOf<String?>(null) }
    var toastRevision by remember(projectId) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(toastRevision) {
        if (toast != null) {
            delay(1500)
            toast = null
        }
    }
    var picker by remember(projectId) { mutableStateOf<String?>(null) }
    val pendingRequests = remember(projectId) { mutableMapOf<String, String>() }
    suspend fun addInventory(lines: JSONArray) {
        val quantities = sortedMapOf<Int, Long>()
        for (index in 0 until lines.length()) {
            val line = lines.getJSONObject(index)
            val id = line.getInt("productId")
            val cents = kotlin.math.round(line.getDouble("quantity") * 100).toLong()
            quantities[id] = (quantities[id] ?: 0) + cents
        }
        val items = JSONArray(quantities.map { (id, cents) ->
            JSONObject().put("productId", id).put("quantity", cents / 100.0)
        })
        val key = items.toString()
        val requestId = pendingRequests.getOrPut(key) { UUID.randomUUID().toString() }
        model.operation("$projectPath/inventory/assignments", "POST",
            JSONObject().put("requestId", requestId).put("items", items))
        pendingRequests.remove(key)
        showCatalog = false
        picker = null
        search = ""
        page = 1
        revision += 1
    }
    var editor by remember(projectId) { mutableStateOf<StockEdit?>(null) }

    val query = Uri.Builder()
    val path = if (tab == ProjectStockTab.Inventory) {
        query.appendQueryParameter("search", search).appendQueryParameter("page", page.toString())
            .appendQueryParameter("assignedOnly", (!showCatalog).toString())
            .appendQueryParameter("grouped", "true")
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
            val loaded = model.operation(request) as JSONObject
            if (tab == ProjectStockTab.Inventory) canOrder = loaded.optBoolean("canOrder")
            result = loaded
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
    fun addToOrder(row: JSONObject) {
        if (orderBusy) return
        orderBusy = true
        orderError = null
        val currentDraft = draftId
        val type = row.getString("itemType")
        val id = row.getInt("id")
        val key = "order:$currentDraft:$type:$id"
        val requestId = pendingRequests.getOrPut(key) { UUID.randomUUID().toString() }
        val body = JSONObject().put("requestId", requestId).put("productId", id)
            .put("itemType", type).put("orderId", currentDraft).put("quantity", 1)
            .put("vendor", "").put("expectedDeliveryDate", JSONObject.NULL)
        scope.launch {
            try {
                val order = model.operation("$projectPath/inventory/orders", "POST", body) as JSONObject
                pendingRequests.remove(key)
                val newDraft = order.getString("id")
                draftId = newDraft
                openSection(ProjectStockTab.Purchasing, newDraft)
                revision += 1
                toast = "${row.getString("name")} added to purchase order"
                toastRevision += 1
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                orderError = e.message ?: "The item could not be added."
            } finally {
                orderBusy = false
            }
        }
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
    Box(Modifier.fillMaxSize()) {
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
                if (inventory) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (showCatalog) "Inventory catalog" else "Inventory", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (!showCatalog && !archived && data?.optBoolean("canAssign") == true) {
                            TextButton(onClick = { picker = "inventory" }) { Text("Add Items") }
                            if (data.optBoolean("canImport")) {
                                TextButton(onClick = { picker = "collection" }) { Text("Import Collection") }
                            }
                        }
                    }
                    if (canOrder && !archived) {
                        TextButton(onClick = { showCatalog = !showCatalog; search = ""; page = 1 }) {
                            Text(if (showCatalog) "Show project inventory" else "Browse inventory for purchasing")
                        }
                    }
                    OutlinedTextField(search, { search = it; page = 1 },
                        label = { Text("Search name or SKU") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                else {
                    if (filter != null) TextButton(onClick = { draftId = null; openSection(tab) }) { Text("Show all purchase orders") }
                }
                orderError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { revision += 1 }) { Text("Retry") }
                }
                if (error == null && data == null) EzBossLoadingIndicator()
                if (data != null && rows.isEmpty()) Text(when {
                    !inventory -> "No linked purchase orders."
                    search.isNotEmpty() || showCatalog -> "No matching inventory items."
                    else -> """There are no items in this project's inventory, select "Add Items" or "Import Collection" to add some."""
                })
            }
            if (inventory && data != null) item {
                ProjectStockTable(
                    rows = rows,
                    canAssign = !archived && data.optBoolean("canAssign"),
                    canOrder = !archived && canOrder,
                    orderBusy = orderBusy,
                    onAssign = { editor = StockEdit(it, ProjectStockEdit.Assignment) },
                    onOrder = ::addToOrder,
                    onViewOrder = { openSection(ProjectStockTab.Purchasing, it) },
                )
            }
            if (!inventory) items(rows, key = { it.getString("id") }) { row ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            if (filter != null) row.stockRows("lineItems").forEach { line ->
                                Text("${line.stockText("nameSnapshot")} × ${line.stockText("quantity")}")
                            }
                            TextButton(onClick = { selected = row.getString("id") }) { Text("Manage purchase order") }
                            TextButton(onClick = { openSection(ProjectStockTab.Shipping, row.getString("id")) }) { Text("Shipping & Receiving") }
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
        toast?.let { message ->
            Snackbar(Modifier.align(Alignment.BottomCenter).padding(16.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }) { Text(message) }
        }
    }
    if (picker != null) {
        Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Surface(shape = MaterialTheme.shapes.large) {
                if (picker == "collection") {
                    CollectionImportPicker(model, { picker = null }, productsOnly = true, add = ::addInventory)
                } else {
                    ProjectInventoryPicker(model, "$projectPath/inventory", { picker = null }, ::addInventory)
                }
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
private fun ProjectStockTable(
    rows: List<JSONObject>,
    canAssign: Boolean,
    canOrder: Boolean,
    orderBusy: Boolean,
    onAssign: (JSONObject) -> Unit,
    onOrder: (JSONObject) -> Unit,
    onViewOrder: (String) -> Unit,
) {
    val groups = listOf(
        Triple("product", "Products", Color(0xFFF59E0B)),
        Triple("labor", "Labor", Color(0xFF3B82F6)),
        Triple("tool", "Tools", Color(0xFF10B981)),
        Triple("equipment", "Equipment", Color(0xFF8B5CF6)),
        Triple("estimate-only", "Other estimate items", Color.Gray),
    )
    val money = remember { NumberFormat.getCurrencyInstance(Locale.US) }
    Column(Modifier.horizontalScroll(rememberScrollState()).width(390.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("Title" to 124, "Price" to 78, "Available" to 70, "Assigned" to 70).forEach { (label, width) ->
                Text(label, Modifier.width(width.dp).padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
        }
        groups.filter { (type) -> type != "estimate-only" || rows.any { it.stockText("itemType") == type } }
            .forEach { (type, label, tint) ->
            Text(label, Modifier.fillMaxWidth().background(tint.copy(alpha = 0.12f)).padding(8.dp),
                style = MaterialTheme.typography.labelLarge)
            rows.filter { it.stockText("itemType") == type }.forEach { row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(124.dp).padding(4.dp)) {
                        Text(row.stockText("name"), style = MaterialTheme.typography.bodyMedium)
                        row.stockText("estimatedQuantity").takeIf { it.isNotEmpty() }?.let { quantity ->
                            Text("Estimated: $quantity", style = MaterialTheme.typography.bodySmall)
                        }
                        row.stockText("sku").takeIf { it.isNotEmpty() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                        row.stockRows("orders").forEach { order ->
                            TextButton(onClick = { onViewOrder(order.getString("id")) },
                                contentPadding = PaddingValues(0.dp)) { Text(order.stockText("poNumber")) }
                        }
                    }
                    Text(row.stockText("price").toDoubleOrNull()?.let { money.format(it) } ?: "—",
                        Modifier.width(78.dp).padding(4.dp), style = MaterialTheme.typography.bodySmall)
                    Text(row.stockText("available").ifEmpty { "—" }, Modifier.width(70.dp).padding(4.dp),
                        style = MaterialTheme.typography.bodySmall)
                    if (type == "product" && canAssign &&
                        (row.optDouble("available", 0.0) > 0 || row.optDouble("assignedQuantity", 0.0) > 0)) {
                        TextButton(onClick = { onAssign(row) }, modifier = Modifier.width(70.dp)) {
                            Text(row.stockText("assignedQuantity"))
                        }
                    } else {
                        Text(row.stockText("assignedQuantity").ifEmpty { "—" }, Modifier.width(70.dp).padding(4.dp),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (canOrder && (type == "product" || type == "tool" || type == "equipment")) {
                        IconButton(onClick = { onOrder(row) }, enabled = !orderBusy) {
                            Icon(Icons.Outlined.LocalShipping, contentDescription = "Add ${row.stockText("name")} to purchase order")
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun ProjectInventoryPicker(
    model: AuthViewModel, path: String, close: () -> Unit, add: suspend (JSONArray) -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(1) }
    var result by remember { mutableStateOf<JSONObject?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val quantities = remember { mutableStateMapOf<Int, String>() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(search, page) {
        loading = true
        error = null
        try {
            val query = Uri.Builder().appendQueryParameter("search", search)
                .appendQueryParameter("page", page.toString()).build()
            result = model.operation(path + query.toString()) as JSONObject
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            result = null
            error = e.message ?: "Could not load inventory."
        } finally {
            loading = false
        }
    }
    val rows = result?.stockRows("items").orEmpty().filter { it.optDouble("available", 0.0) > 0 }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Add From Inventory", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = close, enabled = !busy) { Text("Cancel") }
            OutlinedTextField(search, { search = it; page = 1 }, label = { Text("Search name or SKU") },
                singleLine = true, enabled = !busy)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (loading || busy) EzBossLoadingIndicator()
            if (!loading && error == null && rows.isEmpty()) {
                Text("No products with available stock found on this page.")
            }
        }
        if (!loading) items(rows, key = { it.getInt("id") }) { row ->
            val id = row.getInt("id")
            Text(row.getString("name"), style = MaterialTheme.typography.titleMedium)
            Text("${row.stockText("available")} available")
            OutlinedTextField(quantities[id].orEmpty(), {
                if (it.isEmpty()) quantities.remove(id) else quantities[id] = it
            }, label = { Text("Quantity to add") }, singleLine = true, enabled = !busy)
        }
        item {
            val more = result?.optBoolean("hasMore") == true
            if (page > 1 || more) Row {
                TextButton(onClick = { page -= 1 }, enabled = page > 1 && !loading && !busy) { Text("Previous") }
                TextButton(onClick = { page += 1 }, enabled = more && !loading && !busy) { Text("Next") }
            }
            Button(enabled = quantities.isNotEmpty() && !busy, onClick = {
                val lines = JSONArray()
                for ((id, text) in quantities) {
                    val quantity = text.toDoubleOrNull()
                    if (quantity == null || !quantity.isFinite() || quantity <= 0 ||
                        kotlin.math.abs(quantity * 100 - kotlin.math.round(quantity * 100)) >= 0.002) {
                        error = "Enter a positive quantity with up to two decimal places for each product."
                        return@Button
                    }
                    lines.put(JSONObject().put("productId", id).put("quantity", quantity))
                }
                busy = true
                error = null
                scope.launch {
                    try { add(lines) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Could not add inventory." }
                    finally { busy = false }
                }
            }) { Text("Add Items") }
        }
    }
}

@Composable
private fun ProjectShippingStatusRow(order: JSONObject) {
    var showsStatus by remember { mutableStateOf(false) }
    val status = when (order.stockText("status")) {
        "draft" -> "Not ordered"
        "shipped" -> "Shipped"
        "received" -> "Delivered"
        "cancelled" -> "Cancelled"
        else -> "Ordered"
    }
    TextButton(onClick = { showsStatus = true }, modifier = Modifier.fillMaxWidth()) {
        Text(order.getString("poNumber"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text(status)
    }
    if (showsStatus) {
        AlertDialog(
            onDismissRequest = { showsStatus = false },
            title = { Text("Status") },
            text = { Text(status) },
            confirmButton = { TextButton(onClick = { showsStatus = false }) { Text("Close") } },
        )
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
