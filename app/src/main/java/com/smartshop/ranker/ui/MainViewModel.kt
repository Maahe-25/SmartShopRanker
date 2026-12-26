package com.smartshop.ranker.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.smartshop.ranker.data.AppDatabase
import com.smartshop.ranker.data.ProductRepository
import com.smartshop.ranker.domain.DeviceListParser
import com.smartshop.ranker.domain.HardFilters
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.ProductScoringEngine
import com.smartshop.ranker.domain.RankingResult
import com.smartshop.ranker.domain.ScoringWeights
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.service.ScanCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val repository = ProductRepository(db.productDao(), db.queueDao())

    private val _keyword = MutableStateFlow("")
    val keyword: StateFlow<String> = _keyword.asStateFlow()

    private val _marketplace = MutableStateFlow(Marketplace.TAOBAO)
    val marketplace: StateFlow<Marketplace> = _marketplace.asStateFlow()

    private val _amazonDomain = MutableStateFlow("www.amazon.com")
    val amazonDomain: StateFlow<String> = _amazonDomain.asStateFlow()

    private val _weights = MutableStateFlow(ScoringWeights())
    val weights: StateFlow<ScoringWeights> = _weights.asStateFlow()

    private val _filters = MutableStateFlow(HardFilters())
    val filters: StateFlow<HardFilters> = _filters.asStateFlow()

    private val _feedbackBanner = MutableStateFlow<String?>(null)
    val feedbackBanner: StateFlow<String?> = _feedbackBanner.asStateFlow()

    init {
        // Restore persistent queue from Room DB so progress survives app restarts
        viewModelScope.launch(Dispatchers.IO) {
            val saved = repository.getSavedQueue()
            if (saved.isNotEmpty()) {
                ScanCoordinator.setQueue(saved)
                val firstPending = saved.firstOrNull { !it.completed } ?: saved.first()
                _keyword.value = firstPending.name
            }
        }
    }

    val rankingResult: StateFlow<RankingResult> = combine(
        repository.allProducts,
        _weights,
        _filters
    ) { products, w, f ->
        ProductScoringEngine.rank(products, w, f)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = RankingResult(emptyList(), emptyList())
    )

    val groupedTop10ByDevice: StateFlow<Map<String, RankingResult>> = combine(
        repository.allProducts,
        _weights,
        _filters,
        ScanCoordinator.deviceQueue
    ) { products, w, f, queue ->
        val specsByDevice = queue.associateBy { it.name.lowercase() }
        products.groupBy { it.keyword.ifBlank { "General" } }
            .mapValues { (deviceName, list) ->
                val specTokens = specsByDevice[deviceName.lowercase()]?.specTokens().orEmpty()
                val full = ProductScoringEngine.rank(list, w, f, requiredSpecTokens = specTokens)
                full.copy(ranked = full.ranked.take(10))
            }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyMap()
    )

    fun setKeyword(value: String) {
        _keyword.value = value
    }

    fun setMarketplace(mp: Marketplace) {
        _marketplace.value = mp
    }

    fun setAmazonDomain(domain: String) {
        _amazonDomain.value = domain
    }

    fun updateWeights(transform: (ScoringWeights) -> ScoringWeights) {
        _weights.value = transform(_weights.value)
    }

    fun resetWeights() {
        _weights.value = ScoringWeights()
    }

    fun updateFilters(transform: (HardFilters) -> HardFilters) {
        _filters.value = transform(_filters.value)
    }

    fun dismissBanner() {
        _feedbackBanner.value = null
    }

    fun importDeviceListFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val text = getApplication<Application>().contentResolver
                    .openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    .orEmpty()
                DeviceListParser.parseTextOrCsv(text)
            }.onSuccess { items ->
                if (items.isEmpty()) {
                    _feedbackBanner.value = "No devices found in file. Use CSV (name, specs, maxPrice, minSales) or 1 item per line."
                } else {
                    repository.replaceQueue(items)
                    val saved = repository.getSavedQueue()
                    ScanCoordinator.setQueue(saved, startIndex = 0)
                    _keyword.value = saved.first().name
                    _feedbackBanner.value = "Saved ${saved.size} devices to queue (persists across restarts)!"
                }
            }.onFailure {
                _feedbackBanner.value = "Could not read file. Choose a .csv or .txt file."
            }
        }
    }

    fun clearQueue() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.clearQueue()
            ScanCoordinator.clearQueue()
            _feedbackBanner.value = "Queue cleared"
        }
    }

    fun saveManualListing(candidate: ProductCandidate) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveOrMerge(candidate)
            _feedbackBanner.value = "Saved \"${candidate.title.take(36)}\""
        }
    }

    fun importSharedText(sharedText: String) {
        val parsed = ProductParser.parseSharedText(sharedText, _keyword.value)
        if (parsed == null) {
            _feedbackBanner.value = "Could not detect a valid price in shared text. Add it manually in Results."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveOrMerge(parsed)
            _feedbackBanner.value = "Imported ${parsed.marketplace.displayName} listing (${parsed.currencySymbol}${parsed.totalPrice})"
        }
    }

    fun deleteProduct(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.delete(id)
        }
    }

    fun clearAllProducts() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.clearAll()
            _feedbackBanner.value = "Cleared all scanned listings"
        }
    }
}
