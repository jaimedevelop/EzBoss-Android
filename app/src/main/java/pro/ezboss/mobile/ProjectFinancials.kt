package pro.ezboss.mobile

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

private fun JSONObject.financialRows(key: String): List<JSONObject> {
    val array = getJSONArray(key)
    return List(array.length()) { array.getJSONObject(it) }
}

private fun financialMoney(amount: Double, code: String = "USD"): String {
    val currency = runCatching { Currency.getInstance(code) }.getOrNull()
        ?: return "${"%.2f".format(Locale.US, amount)} $code"
    return NumberFormat.getCurrencyInstance(Locale.US).apply { this.currency = currency }.format(amount)
}

@Composable
internal fun ProjectFinancialsScreen(model: AuthViewModel, projectId: String) {
    val path = "projects/${Uri.encode(projectId)}/financials"
    var report by remember(path) { mutableStateOf<JSONObject?>(null) }
    var failed by remember(path) { mutableStateOf(false) }
    var attempt by remember(path) { mutableIntStateOf(0) }

    LaunchedEffect(path, attempt) {
        failed = false
        try {
            report = model.operation(path) as JSONObject
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Financials", style = MaterialTheme.typography.headlineSmall) }
        val data = report
        if (data == null) {
            item {
                if (failed) {
                    Text("Could not load project financials. Check your access or try again.")
                    TextButton(onClick = { attempt++ }) { Text("Retry") }
                } else {
                    CircularProgressIndicator()
                }
            }
            return@LazyColumn
        }

        val totals = data.financialRows("documentedTotals")
        if (!data.getBoolean("available")) {
            item { Text("The linked estimates have no usable cost values.") }
        } else if (data.isNull("estimatedMaterials") && totals.isEmpty()) {
            item { Text("No priced receipts or labor costs have been recorded for this project.") }
        }
        if (!data.isNull("estimatedMaterials")) item {
            FinancialLine("Estimated materials", financialMoney(data.getDouble("estimatedMaterials")))
            Text("Linked estimate quantities at current catalog cost", style = MaterialTheme.typography.bodySmall)
        }

        items(totals, key = { "total:${it.getString("currency")}" }) {
            val currency = it.getString("currency")
            FinancialLine("Known cost · $currency", financialMoney(it.getDouble("amount"), currency))
        }

        val unpricedLines = data.getInt("unpricedEstimateLines")
        if (unpricedLines > 0) item { Text("$unpricedLines linked estimate line(s) have no usable estimated cost.") }

        val costs = data.financialRows("costs")
        if (costs.isNotEmpty()) {
            item { Text("Documented cost by category", style = MaterialTheme.typography.titleMedium) }
            for ((currency, categories) in costs.groupBy { it.getString("currency") }) {
                val maxAmount = categories.maxOf { it.getDouble("amount") }.coerceAtLeast(1.0)
                items(categories, key = { "cost:$currency:${it.getString("category")}" }) {
                    val amount = it.getDouble("amount")
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FinancialLine(it.getString("category"), financialMoney(amount, currency))
                        LinearProgressIndicator(progress = { (amount / maxAmount).toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        val days = data.financialRows("dailyLabor")
        if (days.isNotEmpty()) {
            item {
                Text("Daily labor cost", style = MaterialTheme.typography.titleMedium)
                Text("Closed workdays at the current hourly rate from linked estimate labor items.", style = MaterialTheme.typography.bodySmall)
            }
            items(days, key = { "day:${it.getString("date")}" }) { day ->
                val hours = "%.2f".format(Locale.US, day.getDouble("hours"))
                val amount = if (day.isNull("amount")) "Cost unavailable" else financialMoney(day.getDouble("amount"))
                FinancialLine("${day.getString("date")} · $hours hr", amount)
                val unpriced = day.getInt("unpriced")
                if (unpriced > 0) Text("$unpriced workday(s) without a clear rate", style = MaterialTheme.typography.bodySmall)
            }
        }

        val receipts = data.financialRows("receipts")
        val unpricedReceipts = data.getInt("unpricedReceipts")
        if (receipts.isNotEmpty() || unpricedReceipts > 0) {
            item {
                Text("Purchase receipt timeline", style = MaterialTheme.typography.titleMedium)
                if (unpricedReceipts > 0) Text("$unpricedReceipts receipt(s) have no recorded price.")
            }
            items(receipts, key = { "receipt:${it.getString("id")}" }) { receipt ->
                FinancialLine(receipt.getString("name"), financialMoney(receipt.getDouble("amount"), receipt.getString("currency")))
                Text("${receipt.getString("date").take(10)} · ${receipt.getString("orderNumber")} · ${receipt.getString("category")}",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun FinancialLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f))
        Text(value)
    }
}
