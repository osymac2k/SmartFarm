package kr.smartfarm.android.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kr.smartfarm.android.data.AppSettings
import kr.smartfarm.android.data.DashboardUiState
import kr.smartfarm.android.data.ServiceLocator

/**
 * 제어 동작을 공유하는 화면들의 공통 뷰모델.
 *
 * 제어에 성공하면 바로 대시보드를 다시 조회해 화면 상태를 맞춘다.
 */
abstract class BaseControlViewModel(protected val locator: ServiceLocator) : ViewModel() {

    val state: StateFlow<DashboardUiState> = locator.dashboardStore.state

    val settings: StateFlow<AppSettings> = locator.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    private val _busyIds = MutableStateFlow<Set<Long>>(emptySet())

    /** 제어 요청 중인 항목(중복 탭 방지 및 로딩 표시). */
    val busyIds: StateFlow<Set<Long>> = _busyIds.asStateFlow()

    fun refresh() = locator.dashboardStore.refresh()

    fun toggleDevice(deviceId: Long) = runControl(deviceId) {
        locator.repository.toggleDevice(deviceId, settings.value.username)
            .map { "${it.deviceName} → ${it.nextStateLabel}" }
    }

    fun controlDevice(deviceId: Long, action: String) = runControl(deviceId) {
        locator.repository.controlDevice(deviceId, action, settings.value.username)
            .map { if (it.changed) "${it.deviceName} → ${it.nextStateLabel}" else it.message }
    }

    fun setAutomationEnabled(ruleId: Long, name: String, enabled: Boolean) = runControl(ruleId) {
        locator.repository.setAutomationEnabled(ruleId, enabled)
            .map { "$name ${if (it) "사용" else "미사용"}" }
    }

    fun setScheduleEnabled(scheduleId: Long, name: String, enabled: Boolean) = runControl(scheduleId) {
        locator.repository.setScheduleEnabled(scheduleId, enabled)
            .map { "$name ${if (it) "사용" else "미사용"}" }
    }

    protected fun runControl(busyId: Long?, block: suspend () -> Result<String>) {
        viewModelScope.launch {
            busyId?.let { id -> _busyIds.update { it + id } }
            val result = block()
            busyId?.let { id -> _busyIds.update { it - id } }

            result
                .onSuccess { message ->
                    messageChannel.trySend(message)
                    locator.dashboardStore.refresh()
                }
                .onFailure { error ->
                    messageChannel.trySend(error.message ?: "요청이 실패했습니다.")
                }
        }
    }
}
