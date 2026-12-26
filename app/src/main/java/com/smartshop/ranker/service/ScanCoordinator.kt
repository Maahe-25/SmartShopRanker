package com.smartshop.ranker.service

import com.smartshop.ranker.domain.DeviceSpecItem
import com.smartshop.ranker.domain.Marketplace
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CoPilotState {
    IDLE,
    SCANNING,
    PAUSED_MANUAL,
    PAUSED_CAPTCHA
}

enum class ScanCommand {
    START_AUTO_SCAN,
    CAPTURE_CURRENT_SCREEN,
    PAUSE,
    NEXT_DEVICE,
    STOP_AND_RETURN
}

object ScanCoordinator {
    private val _serviceConnected = MutableStateFlow(false)
    val serviceConnected: StateFlow<Boolean> = _serviceConnected.asStateFlow()

    private val _coPilotState = MutableStateFlow(CoPilotState.IDLE)
    val coPilotState: StateFlow<CoPilotState> = _coPilotState.asStateFlow()

    private val _activeKeyword = MutableStateFlow("")
    val activeKeyword: StateFlow<String> = _activeKeyword.asStateFlow()

    private val _activeMarketplace = MutableStateFlow(Marketplace.TAOBAO)
    val activeMarketplace: StateFlow<Marketplace> = _activeMarketplace.asStateFlow()

    private val _deviceQueue = MutableStateFlow<List<DeviceSpecItem>>(emptyList())
    val deviceQueue: StateFlow<List<DeviceSpecItem>> = _deviceQueue.asStateFlow()

    private val _queueIndex = MutableStateFlow(0)
    val queueIndex: StateFlow<Int> = _queueIndex.asStateFlow()

    private val _sessionCapturedCount = MutableStateFlow(0)
    val sessionCapturedCount: StateFlow<Int> = _sessionCapturedCount.asStateFlow()

    private val _statusMessage = MutableStateFlow("Ready")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _commands = MutableSharedFlow<ScanCommand>(extraBufferCapacity = 8)
    val commands: SharedFlow<ScanCommand> = _commands.asSharedFlow()

    fun setServiceConnected(connected: Boolean) {
        _serviceConnected.value = connected
        if (!connected) {
            _coPilotState.value = CoPilotState.IDLE
            _statusMessage.value = "Accessibility Service disconnected"
        }
    }

    fun setQueue(items: List<DeviceSpecItem>, startIndex: Int? = null) {
        _deviceQueue.value = items
        val resumeIdx = startIndex ?: items.indexOfFirst { !it.completed }.takeIf { it >= 0 } ?: 0
        _queueIndex.value = resumeIdx.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        if (items.isNotEmpty()) {
            _activeKeyword.value = items[_queueIndex.value].name
        }
    }

    fun clearQueue() {
        _deviceQueue.value = emptyList()
        _queueIndex.value = 0
    }

    fun currentQueueItem(): DeviceSpecItem? {
        val list = _deviceQueue.value
        val idx = _queueIndex.value
        return if (idx in list.indices) list[idx] else null
    }

    fun advanceQueue(): Pair<DeviceSpecItem?, DeviceSpecItem?> {
        val list = _deviceQueue.value
        val current = currentQueueItem()
        val nextIdx = _queueIndex.value + 1
        return if (nextIdx in list.indices) {
            _queueIndex.value = nextIdx
            val next = list[nextIdx]
            _activeKeyword.value = next.name
            _sessionCapturedCount.value = 0
            _coPilotState.value = CoPilotState.PAUSED_MANUAL
            _statusMessage.value = "Queue ${nextIdx + 1}/${list.size}: ${next.name}"
            current to next
        } else {
            current to null
        }
    }

    fun prepareSession(marketplace: Marketplace, keyword: String) {
        _activeMarketplace.value = marketplace
        _activeKeyword.value = keyword.trim()
        _sessionCapturedCount.value = 0
        _coPilotState.value = CoPilotState.PAUSED_MANUAL
        _statusMessage.value = "Waiting on ${marketplace.displayName} — tap Capture or Auto"
    }

    fun updateState(state: CoPilotState, message: String) {
        _coPilotState.value = state
        _statusMessage.value = message
    }

    fun incrementCaptured(delta: Int) {
        if (delta > 0) {
            _sessionCapturedCount.value += delta
        }
    }

    fun sendCommand(command: ScanCommand) {
        _commands.tryEmit(command)
    }
}
