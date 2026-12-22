package kr.smartfarm.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kr.smartfarm.core.SmartFarmRepository
import kr.smartfarm.core.model.DashboardDto

/** 대시보드 화면 상태. */
sealed interface DashboardUiState {
    data object Loading : DashboardUiState

    data class Ready(
        val data: DashboardDto,
        val staleError: String? = null,
    ) : DashboardUiState

    data class Failed(val message: String) : DashboardUiState
}

/**
 * 대시보드 데이터를 한 번만 폴링해서 여러 화면이 나눠 쓴다.
 *
 * 화면이 하나라도 구독 중일 때만 주기적으로 조회하고, 구독이 끊기면 잠시 뒤 멈춘다.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DashboardStore(
    private val repository: SmartFarmRepository,
    settings: Flow<AppSettings>,
    scope: CoroutineScope,
) {

    private val refreshSignal = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** 마지막으로 받은 화면. 새로고침으로 폴링이 다시 시작돼도 유지한다. */
    @Volatile
    private var last: Snapshot? = null

    val state: StateFlow<DashboardUiState> =
        combine(settings, refreshSignal.onStart { emit(Unit) }) { current, _ -> current }
            .flatMapLatest { current -> pollingFlow(current) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), DashboardUiState.Loading)

    private fun pollingFlow(settings: AppSettings) = flow {
        while (true) {
            repository.dashboard(settings.username)
                .onSuccess { data ->
                    last = Snapshot(settings.baseUrl, data)
                    emit(DashboardUiState.Ready(data))
                }
                .onFailure { error ->
                    val message = error.message ?: "데이터를 불러오지 못했습니다."
                    // 같은 서버에서 받아둔 값이 있으면 화면을 비우지 않고 경고만 띄운다.
                    val snapshot = last?.takeIf { it.baseUrl == settings.baseUrl }
                    emit(
                        if (snapshot != null) DashboardUiState.Ready(snapshot.data, staleError = message)
                        else DashboardUiState.Failed(message)
                    )
                }
            delay(settings.refreshSeconds.coerceIn(5, 120) * 1_000L)
        }
    }

    /** 수동 새로고침 또는 제어 직후 즉시 다시 조회한다. */
    fun refresh() {
        refreshSignal.tryEmit(Unit)
    }

    private data class Snapshot(val baseUrl: String, val data: DashboardDto)
}
