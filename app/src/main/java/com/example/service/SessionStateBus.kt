package com.example.service

import com.example.capture.NormalizedRect
import com.example.model.ConnectionStatus
import com.example.model.LiveSessionMetrics
import com.example.model.OverlayTranslationItem
import com.example.model.ServiceStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed interface OverlayCommand {
    data class ManualTranslate(val text: String) : OverlayCommand
    data class SetFocusRegion(val rect: NormalizedRect?) : OverlayCommand
    data object ForceScan : OverlayCommand
    data object ClearMemoryCache : OverlayCommand
    data object TogglePause : OverlayCommand
    data object ToggleVisibility : OverlayCommand
    data object StopService : OverlayCommand
}

/**
 * Lightweight in-process state bus connecting TranslationForegroundService and UI ViewModel
 * with zero binder IPC overhead.
 */
object SessionStateBus {
    private val _metrics = MutableStateFlow(LiveSessionMetrics())
    val metrics: StateFlow<LiveSessionMetrics> = _metrics.asStateFlow()

    private val _commands = MutableSharedFlow<OverlayCommand>(extraBufferCapacity = 16)
    val commands: SharedFlow<OverlayCommand> = _commands.asSharedFlow()

    fun update(transform: (LiveSessionMetrics) -> LiveSessionMetrics) {
        _metrics.update(transform)
    }

    fun sendCommand(command: OverlayCommand) {
        _commands.tryEmit(command)
    }

    fun resetToStopped() {
        _metrics.value = LiveSessionMetrics(
            serviceStatus = ServiceStatus.STOPPED,
            connectionStatus = ConnectionStatus.IDLE,
            activeTranslations = emptyList()
        )
    }

    fun updateTranslations(items: List<OverlayTranslationItem>) {
        _metrics.update { it.copy(activeTranslations = items) }
    }
}
