package kr.smartfarm.android.ui.chart

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
    val loading: Boolean = false,
    val error: String? = null,
)

class ChartViewModel(private val locator: ServiceLocator) : ViewModel() {

    private val _state = MutableStateFlow(ChartUiState())
    private var loadJob: Job? = null
    val state: StateFlow<ChartUiState> = _state.asStateFlow()

    /** 센서 목록은 대시보드 폴링 결과를 그대로 쓴다. */
    val sensorSource: StateFlow<List<SensorDto>> = locator.dashboardStore.state
        .map { state -> (state as? DashboardUiState.Ready)?.data?.sensors?.all.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun onSensorsLoaded(sensors: List<SensorDto>) {
        if (sensors.isEmpty()) return
        val current = _state.value
        _state.update { it.copy(sensors = sensors) }
        if (current.selectedSensorId == null) {
            selectSensor(sensors.first().sensorId)
        }
    }

    fun selectSensor(sensorId: Long) {
        _state.update { it.copy(selectedSensorId = sensorId) }
        load()
    }

    fun selectRange(range: String) {
        _state.update { it.copy(range = range) }
        load()
    }

    fun load() {
        val sensorId = _state.value.selectedSensorId ?: return
        val range = _state.value.range
        // 이전 센서의 응답이 늦게 도착해 새 선택을 덮어쓰지 않게 한다.
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            locator.repository.readings(sensorId, range)
                .onSuccess { readings -> _state.update { it.copy(readings = readings, loading = false) } }
                .onFailure { error ->
                    _state.update { it.copy(loading = false, error = error.message ?: "조회에 실패했습니다.") }
                }
        }
    }

    companion object {
        val RANGES = listOf("6h" to "6시간", "12h" to "12시간", "24h" to "24시간", "7d" to "7일")
    }
}
