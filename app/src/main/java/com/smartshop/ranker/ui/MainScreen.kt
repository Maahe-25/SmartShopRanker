package com.smartshop.ranker.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartshop.ranker.domain.DeviceSpecItem
import com.smartshop.ranker.domain.HardFilters
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.RankingResult
import com.smartshop.ranker.domain.ScoredProduct
import com.smartshop.ranker.domain.ScoringWeights
import com.smartshop.ranker.launcher.MarketplaceLauncher
import com.smartshop.ranker.service.ScanCoordinator
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val keyword by viewModel.keyword.collectAsState()
    val marketplace by viewModel.marketplace.collectAsState()
    val amazonDomain by viewModel.amazonDomain.collectAsState()
    val weights by viewModel.weights.collectAsState()
    val filters by viewModel.filters.collectAsState()
    val ranking by viewModel.rankingResult.collectAsState()
    val groupedTop10 by viewModel.groupedTop10ByDevice.collectAsState()
    val feedback by viewModel.feedbackBanner.collectAsState()
    val serviceConnected by ScanCoordinator.serviceConnected.collectAsState()
    val serviceStatus by ScanCoordinator.statusMessage.collectAsState()
    val deviceQueue by ScanCoordinator.deviceQueue.collectAsState()
    val queueIndex by ScanCoordinator.queueIndex.collectAsState()

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importDeviceListFromUri(uri)
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }

    val totalCount = ranking.ranked.size + ranking.rejected.size

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SmartShop Ranker v2.1") },
                actions = {
                    if (selectedTab == 1 && totalCount > 0) {
                        IconButton(onClick = { viewModel.clearAllProducts() }) {
                            Icon(Icons.Default.Delete, contentDescription = "Clear all")
                        }
                    }
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Add real listing")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("Scan & Queue") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Check, contentDescription = null) },
                    label = { Text("Top 10 ($totalCount)") }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (feedback != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = feedback.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.dismissBanner() }) {
                            Text("OK")
                        }
                    }
                }
            }

            if (selectedTab == 0) {
                ScanAndConfigTab(
                    context = context,
                    serviceConnected = serviceConnected,
                    serviceStatus = serviceStatus,
                    keyword = keyword,
                    marketplace = marketplace,
                    amazonDomain = amazonDomain,
                    weights = weights,
                    filters = filters,
                    deviceQueue = deviceQueue,
                    queueIndex = queueIndex,
                    onKeywordChange = viewModel::setKeyword,
                    onMarketplaceChange = viewModel::setMarketplace,
                    onAmazonDomainChange = viewModel::setAmazonDomain,
                    onImportList = { filePicker.launch(arrayOf("text/*", "text/csv", "text/comma-separated-values")) },
                    onClearQueue = viewModel::clearQueue,
                    onStartQueue = {
                        val item = ScanCoordinator.currentQueueItem() ?: return@ScanAndConfigTab
                        ScanCoordinator.prepareSession(marketplace, item.name)
                        MarketplaceLauncher.openSearch(context, marketplace, item.searchQuery(), amazonDomain)
                    },
                    onLaunchScan = {
                        ScanCoordinator.prepareSession(marketplace, keyword)
                        MarketplaceLauncher.openSearch(context, marketplace, keyword, amazonDomain)
                    },
                    onUpdateFilters = viewModel::updateFilters,
                    onUpdateWeights = viewModel::updateWeights,
                    onResetWeights = viewModel::resetWeights
                )
            } else {
                GroupedTop10Tab(
                    context = context,
                    grouped = groupedTop10,
                    onDelete = viewModel::deleteProduct,
                    onOpenAddDialog = { showAddDialog = true }
                )
            }
        }
    }

    if (showAddDialog) {
        AddRealListingDialog(
            defaultMarketplace = marketplace,
            defaultKeyword = keyword,
            onDismiss = { showAddDialog = false },
            onSave = { candidate ->
                viewModel.saveManualListing(candidate)
                showAddDialog = false
                selectedTab = 1
            }
        )
    }
}

@Composable
private fun ScanAndConfigTab(
    context: Context,
    serviceConnected: Boolean,
    serviceStatus: String,
    keyword: String,
    marketplace: Marketplace,
    amazonDomain: String,
    weights: ScoringWeights,
    filters: HardFilters,
    deviceQueue: List<DeviceSpecItem>,
    queueIndex: Int,
    onKeywordChange: (String) -> Unit,
    onMarketplaceChange: (Marketplace) -> Unit,
    onAmazonDomainChange: (String) -> Unit,
    onImportList: () -> Unit,
    onClearQueue: () -> Unit,
    onStartQueue: () -> Unit,
    onLaunchScan: () -> Unit,
    onUpdateFilters: ((HardFilters) -> HardFilters) -> Unit,
    onUpdateWeights: ((ScoringWeights) -> ScoringWeights) -> Unit,
    onResetWeights: () -> Unit
) {
    var maxPriceText by remember(filters.maxPrice) { mutableStateOf(filters.maxPrice?.toString() ?: "") }
    var minSalesText by remember(filters.minSales) { mutableStateOf(filters.minSales.toString()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (serviceConnected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.errorContainer
                }
            )
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (serviceConnected) Icons.Default.Check else Icons.Default.Warning,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (serviceConnected) "Co-Pilot Bound & Ready" else "Accessibility Service Not Bound",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = if (serviceConnected) {
                        serviceStatus
                    } else {
                        "Android 13–16 blocks sideloaded Accessibility services until unlocked: (1) Tap Accessibility and try toggling SmartShop Ranker once, (2) Tap App Info -> three dots -> Allow restricted settings, (3) Return and toggle ON."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                if (!serviceConnected) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }) {
                            Icon(Icons.Default.Settings, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Accessibility")
                        }
                        OutlinedButton(onClick = {
                            val appInfo = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)
                            )
                            context.startActivity(appInfo)
                        }) {
                            Text("App Info")
                        }
                    }
                }
            }
        }

        ElevatedCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Batch Device Queue (Saved)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (deviceQueue.isNotEmpty()) {
                        TextButton(onClick = onClearQueue) { Text("Clear") }
                    }
                }
                Text(
                    text = "Format: device_name, specs, max_price, min_sales. Progress is saved in Room DB.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onImportList, modifier = Modifier.weight(1f)) {
                        Text("Import List")
                    }
                    Button(
                        onClick = onStartQueue,
                        enabled = deviceQueue.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            if (deviceQueue.isEmpty()) "Start Queue"
                            else "Resume (${queueIndex + 1}/${deviceQueue.size})"
                        )
                    }
                }
                if (deviceQueue.isNotEmpty()) {
                    val current = deviceQueue.getOrNull(queueIndex)
                    val doneCount = deviceQueue.count { it.completed }
                    Text(
                        text = "Next: ${current?.name ?: "Done"} ($doneCount completed)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        ElevatedCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("1. Single Marketplace Scan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Marketplace.entries.forEach { mp ->
                        FilterChip(
                            selected = marketplace == mp,
                            onClick = { onMarketplaceChange(mp) },
                            label = { Text(mp.displayName) }
                        )
                    }
                }
                if (marketplace == Marketplace.AMAZON) {
                    OutlinedTextField(
                        value = amazonDomain,
                        onValueChange = onAmazonDomainChange,
                        label = { Text("Amazon Store Domain") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = keyword,
                    onValueChange = onKeywordChange,
                    label = { Text("Product Keyword (CN or EN)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = onLaunchScan,
                    enabled = keyword.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Open ${marketplace.displayName} & Start Co-Pilot")
                }
            }
        }

        ElevatedCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("2. Hard Quality Cutoffs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = maxPriceText,
                        onValueChange = { input ->
                            maxPriceText = input
                            onUpdateFilters { it.copy(maxPrice = input.toDoubleOrNull()) }
                        },
                        label = { Text("Max Price (Optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = minSalesText,
                        onValueChange = { input ->
                            minSalesText = input
                            onUpdateFilters { it.copy(minSales = input.toIntOrNull() ?: 0) }
                        },
                        label = { Text("Min Sales") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Bait-Price Guard (<40% median)", style = MaterialTheme.typography.bodySmall)
                    Switch(
                        checked = filters.enableBaitPriceFilter,
                        onCheckedChange = { checked -> onUpdateFilters { it.copy(enableBaitPriceFilter = checked) } }
                    )
                }
                Text("Min Rating: ${String.format(Locale.US, "%.1f", filters.minRating)} ★")
                Slider(
                    value = filters.minRating.toFloat(),
                    onValueChange = { v -> onUpdateFilters { it.copy(minRating = (v * 10).toInt() / 10.0) } },
                    valueRange = 3.0f..4.9f
                )
            }
        }

        ElevatedCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("3. MCDA Criterion Weights", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onResetWeights) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Reset")
                    }
                }
                WeightSliderRow("Price Value", weights.price) { v -> onUpdateWeights { it.copy(price = v) } }
                WeightSliderRow("Bayesian Rating", weights.rating) { v -> onUpdateWeights { it.copy(rating = v) } }
                WeightSliderRow("Sales Volume (Log)", weights.sales) { v -> onUpdateWeights { it.copy(sales = v) } }
                WeightSliderRow("Review Count (Log)", weights.reviews) { v -> onUpdateWeights { it.copy(reviews = v) } }
                WeightSliderRow("Seller DSR", weights.sellerDsr) { v -> onUpdateWeights { it.copy(sellerDsr = v) } }
                WeightSliderRow("Shipping Speed", weights.shipping) { v -> onUpdateWeights { it.copy(shipping = v) } }
                WeightSliderRow("Refund / 运费险", weights.refundPolicy) { v -> onUpdateWeights { it.copy(refundPolicy = v) } }
            }
        }
    }
}

@Composable
private fun WeightSliderRow(label: String, value: Double, onChange: (Double) -> Unit) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text("${(value * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toDouble()) },
            valueRange = 0f..0.5f
        )
    }
}

@Composable
private fun GroupedTop10Tab(
    context: Context,
    grouped: Map<String, RankingResult>,
    onDelete: (Long) -> Unit,
    onOpenAddDialog: () -> Unit
) {
    if (grouped.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("No Scanned Products Yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Import a CSV/TXT device list or run a single scan to see your Top 10 ranked listings per device.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onOpenAddDialog) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Add Real Listing")
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Spacer(Modifier.height(6.dp)) }

        grouped.forEach { (deviceName, result) ->
            item(key = "header_$deviceName") {
                Text(
                    text = "Device: $deviceName — Top ${result.ranked.size}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                )
            }
            itemsIndexed(result.ranked, key = { _, item -> "ranked_${deviceName}_${item.candidate.id}" }) { index, item ->
                RankedProductCard(
                    rankPosition = index + 1,
                    scored = item,
                    onOpenApp = { MarketplaceLauncher.openProduct(context, item.candidate) },
                    onDelete = { onDelete(item.candidate.id) }
                )
            }
        }

        item { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
private fun RankedProductCard(
    rankPosition: Int,
    scored: ScoredProduct,
    onOpenApp: () -> Unit,
    onDelete: () -> Unit
) {
    val c = scored.candidate
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "#$rankPosition • ${c.marketplace.displayName}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Score ${String.format(Locale.US, "%.2f", scored.finalScore)} / 100",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            if (scored.isBaitPriceSuspect || scored.specMatchPercent != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (scored.isBaitPriceSuspect) {
                        Text(
                            text = "⚠ Low/Bait-Price Suspect",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    scored.specMatchPercent?.let { pct ->
                        Text(
                            text = "Spec Match: $pct%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Text(
                text = c.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            LinearProgressIndicator(
                progress = { (scored.finalScore / 100.0).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )

            val metaParts = buildList {
                add("${c.currencySymbol}${String.format(Locale.US, "%.2f", c.totalPrice)}")
                c.rating?.let { add("${String.format(Locale.US, "%.1f", it)}★") }
                c.salesVolume?.let { add("$it sold") }
                c.reviewCount?.let { add("$it reviews") }
                c.sellerDsr?.let { add("DSR ${String.format(Locale.US, "%.1f", it)}") }
                c.shippingHours?.let { add("${it.toInt()}h ship") }
                c.refundProtection?.let { add("Refund ${(it * 100).toInt()}%") }
            }
            Text(text = metaParts.joinToString("  •  "), style = MaterialTheme.typography.bodySmall)

            val observedSummary = scored.breakdown.entries.joinToString(" | ") { (k, v) ->
                if (v != null) "$k:${(v * 100).toInt()}" else "$k:N/A"
            }
            Text(
                text = "Data Coverage ${scored.coveragePercent}% — $observedSummary",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onOpenApp) {
                    Text("Open in ${c.marketplace.displayName}")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete listing")
                }
            }
        }
    }
}

@Composable
private fun AddRealListingDialog(
    defaultMarketplace: Marketplace,
    defaultKeyword: String,
    onDismiss: () -> Unit,
    onSave: (ProductCandidate) -> Unit
) {
    var mp by remember { mutableStateOf(defaultMarketplace) }
    var title by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var rating by remember { mutableStateOf("") }
    var sales by remember { mutableStateOf("") }
    var reviews by remember { mutableStateOf("") }
    var dsr by remember { mutableStateOf("") }
    var shipHours by remember { mutableStateOf("") }
    var refund by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Observed Listing") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Leave unknown fields blank — SmartShop Ranker never inserts dummy values.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Marketplace.entries.forEach { option ->
                        FilterChip(
                            selected = mp == option,
                            onClick = { mp = option },
                            label = { Text(option.displayName) }
                        )
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title *") }, singleLine = true)
                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it },
                    label = { Text("Total Price * (${mp.defaultCurrency})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(
                    value = rating,
                    onValueChange = { rating = it },
                    label = { Text("Rating 0..5 (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(
                    value = sales,
                    onValueChange = { sales = it },
                    label = { Text("Sales Volume (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                OutlinedTextField(
                    value = reviews,
                    onValueChange = { reviews = it },
                    label = { Text("Review Count (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                OutlinedTextField(
                    value = dsr,
                    onValueChange = { dsr = it },
                    label = { Text("Seller DSR 0..5 (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(
                    value = shipHours,
                    onValueChange = { shipHours = it },
                    label = { Text("Shipping Hours e.g. 24 (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(
                    value = refund,
                    onValueChange = { refund = it },
                    label = { Text("Refund 0.0 / 0.5 / 1.0 (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Product URL (optional)") }, singleLine = true)
            }
        },
        confirmButton = {
            val parsedPrice = price.toDoubleOrNull()
            Button(
                enabled = title.isNotBlank() && parsedPrice != null && parsedPrice > 0.0,
                onClick = {
                    val validPrice = parsedPrice ?: return@Button
                    onSave(
                        ProductCandidate(
                            keyword = defaultKeyword.ifBlank { "Manual" },
                            marketplace = mp,
                            title = title.trim(),
                            currencySymbol = mp.defaultCurrency,
                            totalPrice = validPrice,
                            rating = rating.toDoubleOrNull(),
                            salesVolume = sales.toIntOrNull(),
                            reviewCount = reviews.toIntOrNull(),
                            sellerDsr = dsr.toDoubleOrNull(),
                            shippingHours = shipHours.toDoubleOrNull(),
                            refundProtection = refund.toDoubleOrNull(),
                            productUrl = url.trim().ifBlank { null }
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
