package com.example.service.lens

import com.example.domain.model.LensErrorAction
import com.example.domain.model.LensRuntimeStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide reactive state holder syncing FloatingLensService, LensSettingsActivity,
 * and MainActivity without binding overhead.
 */
object LensControllerState {
  private val _isServiceRunning = MutableStateFlow(false)
  val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

  private val _isPaused = MutableStateFlow(false)
  val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

  private val _status = MutableStateFlow<LensRuntimeStatus>(LensRuntimeStatus.Inactive)
  val status: StateFlow<LensRuntimeStatus> = _status.asStateFlow()

  private val _lastCaptureInfo = MutableStateFlow("")
  val lastCaptureInfo: StateFlow<String> = _lastCaptureInfo.asStateFlow()

  fun setRunning(running: Boolean) {
    _isServiceRunning.value = running
    if (!running) {
      _isPaused.value = false
      if (_status.value !is LensRuntimeStatus.Error) {
        _status.value = LensRuntimeStatus.Inactive
      }
    }
  }

  fun setPaused(paused: Boolean) {
    _isPaused.value = paused
    if (paused && _isServiceRunning.value) {
      _status.value = LensRuntimeStatus.Paused
    }
  }

  fun updateStatus(status: LensRuntimeStatus) {
    _status.value = status
  }

  fun reportPermissionError(titleAr: String, messageAr: String, action: LensErrorAction) {
    _status.value = LensRuntimeStatus.Error(titleAr, messageAr, action)
  }

  fun updateLastCaptureInfo(info: String) {
    _lastCaptureInfo.value = info
  }
}
