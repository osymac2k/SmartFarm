package kr.smartfarm.android.ui.chart

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kr.smartfarm.android.data.DashboardUiState
import kr.smartfarm.android.data.ServiceLocator
import kr.smartfarm.core.model.ReadingsDto
import kr.smartfarm.core.model.SensorDto

/** 차트 화면 상태. */
data class ChartUiState(
    val sensors: List<SensorDto> = emptyList(),
    val selectedSensorId: Long? = null,
    val range: String = "24h",
    val readings: ReadingsDto? = null,
    val loading: Boolean = true,
    val error: String? = null,
)

class ChartViewModel(private val locator: ServiceLocator) : ViewModel() {

    private val _state = MutableStateFlow(ChartUiState())
    private var loadJob: Job? = null
    val state: StateFlow<ChartUiState> = _state.asStateFlow()

    init {
        // 센서 번호는 서버마다 다르므로 서버가 바뀌면 선택과 차트를 모두 지운다(다른 탭에 있을 때도).
        viewModelScope.launch {
            locator.settings.map { it?.baseUrl }.distinctUntilChanged().collect {
                loadJob?.cancel()
                _state.value = ChartUiState()
            }
        }
    }

    /** 화면에 들어올 때와 대시보드가 갱신될 때마다 센서 목록과 차트를 새로 고친다. */
    fun onDashboard(dashboard: DashboardUiState.Ready) {
        // 서버를 바꾼 직후 아직 화면에 남아 있는 이전 서버의 결과는 쓰지 않는다.
        if (dashboard.baseUrl != locator.settings.value?.baseUrl) return
        val sensors = dashboard.data.sensors.all
        if (sensors.isEmpty()) {
            _state.update { it.copy(loading = false) }
            return
        }
        _state.update {
            it.copy(sensors = sensors, selectedSensorId = it.selectedSensorId ?: sensors.first().sensorId)
        }
        // 응답이 새로고침 주기보다 느릴 때 계속 취소되지 않도록, 조회 중이면 끝날 때까지 둔다.
        if (loadJob?.isActive != true) load()
    }

    fun selectSensor(sensorId: Long) {
        _state.update { it.copy(selectedSensorId = sensorId, error = null) }
        load()
    }

    fun selectRange(range: String) {
        _state.update { it.copy(range = range, error = null) }
        load()
    }

    private fun load() {
        val server = locator.settings.value?.connection ?: return
        val sensorId = _state.value.selectedSensorId ?: return
        val range = _state.value.range
        // 이전 센서의 응답이 늦게 도착해 새 선택을 덮어쓰지 않게 한다.
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            locator.repository.readings(server, sensorId, range)
                .onSuccess { readings ->
                    _state.update { it.copy(readings = readings, loading = false, error = null) }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            // 새로고침에 실패하면 보던 차트를 두고, 다른 센서나 구간의 차트는 지운다.
                            readings = it.readings?.takeIf { old -> old.sensor.id == sensorId && old.range == range },
                            loading = false,
                            error = error.message ?: "조회에 실패했습니다.",
                        )
                    }
                }
        }
    }

    companion object {
        val RANGES = listOf("6h" to "6시간", "12h" to "12시간", "24h" to "24시간", "7d" to "7일")
    }
}
