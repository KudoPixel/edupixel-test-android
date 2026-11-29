package com.example

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.edupixel.EduPixelRuntime
import com.example.edupixel.EduPixelServerInfo
import com.example.edupixel.HotspotIpResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class StartupPhase {
  PREPARING_ASSETS,
  STARTING_SERVER,
  REPLACING_DATABASE,
}

sealed interface EduPixelUiState {
  data class Starting(val phase: StartupPhase) : EduPixelUiState

  data class Running(
    val serverInfo: EduPixelServerInfo,
    val hostIp: String = HotspotIpResolver.LOOPBACK_IP,
    val isHotspotIp: Boolean = false,
    val reloadNonce: Int = 0,
    val serverGeneration: Int = 0,
  ) : EduPixelUiState

  data class Error(val message: String) : EduPixelUiState
}

class EduPixelViewModel(application: Application) : AndroidViewModel(application) {
  private val _uiState = MutableStateFlow<EduPixelUiState>(
    EduPixelUiState.Starting(StartupPhase.PREPARING_ASSETS),
  )
  val uiState: StateFlow<EduPixelUiState> = _uiState.asStateFlow()

  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
  val events: SharedFlow<String> = _events.asSharedFlow()

  private var generationCounter = 0

  init {
    startServer()
  }

  fun startServer() {
    _uiState.value = EduPixelUiState.Starting(StartupPhase.PREPARING_ASSETS)
    EduPixelRuntime.start(
      context = getApplication(),
      onPhaseChange = { phase ->
        val next = if (phase == "server") {
          StartupPhase.STARTING_SERVER
        } else {
          StartupPhase.PREPARING_ASSETS
        }
        if (_uiState.value is EduPixelUiState.Starting) {
          _uiState.value = EduPixelUiState.Starting(next)
        }
      },
    ).whenComplete { info, failure ->
      if (failure != null) {
        val message = failure.cause?.message ?: failure.message ?: "Unknown startup failure"
        _uiState.value = EduPixelUiState.Error(message)
      } else {
        generationCounter += 1
        val resolvedIp = HotspotIpResolver.resolve(getApplication())
        _uiState.value = EduPixelUiState.Running(
          serverInfo = info,
          hostIp = resolvedIp.address,
          isHotspotIp = resolvedIp.isHotspot,
          serverGeneration = generationCounter,
        )
      }
    }
  }

  fun restartServer() {
    _uiState.value = EduPixelUiState.Starting(StartupPhase.STARTING_SERVER)
    EduPixelRuntime.restart(getApplication()).whenComplete { info, failure ->
      if (failure != null) {
        val message = failure.cause?.message ?: failure.message ?: "Unable to restart server"
        _uiState.value = EduPixelUiState.Error(message)
      } else {
        generationCounter += 1
        val resolvedIp = HotspotIpResolver.resolve(getApplication())
        _uiState.value = EduPixelUiState.Running(
          serverInfo = info,
          hostIp = resolvedIp.address,
          isHotspotIp = resolvedIp.isHotspot,
          serverGeneration = generationCounter,
        )
      }
    }
  }

  fun replaceDatabase(sourceUri: Uri) {
    val previousRunning = _uiState.value as? EduPixelUiState.Running
    _uiState.value = EduPixelUiState.Starting(StartupPhase.REPLACING_DATABASE)
    EduPixelRuntime.replaceDatabase(
      context = getApplication(),
      sourceUri = sourceUri,
    ).whenComplete { info, failure ->
      if (failure != null) {
        val message = failure.cause?.message ?: failure.message ?: "خطا در جایگزینی دیتابیس"
        if (previousRunning != null && failure.cause is IllegalArgumentException) {
          _uiState.value = previousRunning
          _events.tryEmit(message)
        } else {
          _uiState.value = EduPixelUiState.Error(message)
        }
      } else {
        generationCounter += 1
        val resolvedIp = HotspotIpResolver.resolve(getApplication())
        _uiState.value = EduPixelUiState.Running(
          serverInfo = info,
          hostIp = resolvedIp.address,
          isHotspotIp = resolvedIp.isHotspot,
          serverGeneration = generationCounter,
        )
        _events.tryEmit(getApplication<Application>().getString(R.string.msg_database_replaced))
      }
    }
  }

  fun refreshHostIp() {
    viewModelScope.launch(Dispatchers.IO) {
      val resolvedIp = HotspotIpResolver.resolve(getApplication())
      _uiState.update { current ->
        if (current is EduPixelUiState.Running) {
          current.copy(
            hostIp = resolvedIp.address,
            isHotspotIp = resolvedIp.isHotspot,
          )
        } else {
          current
        }
      }
    }
  }

  fun reloadWorkspace() {
    val current = _uiState.value
    if (current is EduPixelUiState.Running) {
      _uiState.value = current.copy(reloadNonce = current.reloadNonce + 1)
    }
  }

  override fun onCleared() {
    EduPixelRuntime.stop()
    super.onCleared()
  }
}
