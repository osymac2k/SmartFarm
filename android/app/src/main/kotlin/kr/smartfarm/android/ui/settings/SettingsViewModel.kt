package kr.smartfarm.android.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kr.smartfarm.android.data.AppSettings
import kr.smartfarm.android.data.ServiceLocator
import kr.smartfarm.core.net.normalizedBaseUrl

class SettingsViewModel(private val locator: ServiceLocator) : ViewModel() {

    val settings: StateFlow<AppSettings> = locator.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    private val _testing = MutableStateFlow(false)
    val testing: StateFlow<Boolean> = _testing.asStateFlow()

    fun save(baseUrl: String, username: String, refreshSeconds: Int) {
        viewModelScope.launch {
            locator.settingsRepository.update(baseUrl.normalizedBaseUrl(), username, refreshSeconds)
            messageChannel.trySend("설정을 저장했습니다.")
            locator.dashboardStore.refresh()
        }
    }

    /** 저장된 주소로 실제 연결을 확인한다. */
    fun testConnection() {
        viewModelScope.launch {
            _testing.value = true
            locator.repository.health()
                .onSuccess { health ->
                    messageChannel.trySend(
                        "연결 성공 · 상태 ${health.label} · 미확인 알람 ${health.unacknowledgedAlarms}건"
                    )
                }
                .onFailure { error -> messageChannel.trySend(error.message ?: "연결에 실패했습니다.") }
            _testing.value = false
        }
    }
}
