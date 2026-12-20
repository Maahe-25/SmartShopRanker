package com.smartshop.ranker.service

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
