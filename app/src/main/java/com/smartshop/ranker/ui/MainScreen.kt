package com.smartshop.ranker.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import com.smartshop.ranker.domain.HardFilters
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.RejectedProduct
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
    val feedback by viewModel.feedbackBanner.collectAsState()
    val serviceConnected by ScanCoordinator.serviceConnected.collectAsState()
    val serviceStatus by ScanCoordinator.statusMessage.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }

    val totalCount = ranking.ranked.size + ranking.rejected.size

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SmartShop Ranker") },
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
                    label = { Text("Scan & Weights") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Check, contentDescription = null) },
                    label = { Text("Ranked ($totalCount)") }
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
                    onKeywordChange = viewModel::setKeyword,
                    onMarketplaceChange = viewModel::setMarketplace,
                    onAmazonDomainChange = viewModel::setAmazonDomain,
                    onLaunchScan = {
                        ScanCoordinator.prepareSession(marketplace, keyword)
                        MarketplaceLauncher.openSearch(context, marketplace, keyword, amazonDomain)
                    },
                    onUpdateFilters = viewModel::updateFilters,
                    onUpdateWeights = viewModel::updateWeights,
                    onResetWeights = viewModel::resetWeights
                )
            } else {
                RankedResultsTab(
                    context = context,
                    ranked = ranking.ranked,
                    rejected = ranking.rejected,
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
    onKeywordChange: (String) -> Unit,
    onMarketplaceChange: (Marketplace) -> Unit,
    onAmazonDomainChange: (String) -> Unit,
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
                        "Android 13–16 blocks sideloaded Accessibility services until unlocked: (1) Tap Accessibility and try toggling SmartShop Ranker once to trigger the block, (2) Tap App Info -> three dots -> Allow restricted settings, (3) Return and toggle ON."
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
                Text("1. Launch Marketplace Scan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                        label = { Text("Amazon Store Domain (e.g. www.amazon.com / www.amazon.in)") },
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
private fun RankedResultsTab(
    context: Context,
    ranked: List<ScoredProduct>,
    rejected: List<RejectedProduct>,
    onDelete: (Long) -> Unit,
    onOpenAddDialog: () -> Unit
) {
    if (ranked.isEmpty() && rejected.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "No Scanned Products Yet",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Zero dummy listings are bundled. Launch a live scan from the Scan tab, share a product from Taobao/Amazon/Flipkart, or add a real listing manually.",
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

        itemsIndexed(ranked, key = { _, item -> item.candidate.id }) { index, item ->
            RankedProductCard(
                rankPosition = index + 1,
                scored = item,
                onOpenApp = { MarketplaceLauncher.openProduct(context, item.candidate) },
                onDelete = { onDelete(item.candidate.id) }
            )
        }

        if (rejected.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Filtered Out by Hard Cutoffs (${rejected.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold
                )
            }
            itemsIndexed(rejected, key = { _, rej -> "rej_${rej.candidate.id}" }) { _, rej ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rej.candidate.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text(
                                text = "${rej.candidate.currencySymbol}${rej.candidate.totalPrice} • ${rej.reasons.joinToString(", ")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        IconButton(onClick = { onDelete(rej.candidate.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete")
                        }
                    }
                }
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
