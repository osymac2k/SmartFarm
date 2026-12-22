package kr.smartfarm.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kr.smartfarm.core.SmartFarmRepository
import kr.smartfarm.core.model.DashboardDto

/** 대시보드 화면 상태. */
sealed interface DashboardUiState {
    /** 몇 번째 새로고침의 결과인지. 결과가 없으면 0. */
    val refreshId: Long

    data object Loading : DashboardUiState {
        override val refreshId: Long get() = 0
    }

    data class Ready(
        override val refreshId: Long,
        val baseUrl: String,
        val data: DashboardDto,
        val staleError: String? = null,
    ) : DashboardUiState

    data class Failed(override val refreshId: Long, val message: String) : DashboardUiState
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
    private val clearToken: suspend (String) -> Unit,
    scope: CoroutineScope,
) {

    private val lastRefreshId = MutableStateFlow(0L)

    /** 마지막으로 받은 화면. 새로고침으로 폴링이 다시 시작돼도 유지한다. */
    @Volatile
    private var last: Snapshot? = null

    val state: StateFlow<DashboardUiState> =
        combine(settings, lastRefreshId, ::pollingFlow)
            .flatMapLatest { it }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), DashboardUiState.Loading)

    private fun pollingFlow(settings: AppSettings, refreshId: Long) = flow {
        // 이전 서버의 화면을 보면서 새 서버의 장비를 제어하지 않도록 바로 지운다.
        if (last?.baseUrl != settings.baseUrl) emit(DashboardUiState.Loading)
        while (true) {
            repository.dashboard(settings.connection)
                .onSuccess { data ->
                    last = Snapshot(settings.baseUrl, data)
                    emit(DashboardUiState.Ready(refreshId, settings.baseUrl, data))
                    // 토큰을 보냈는데 사용자가 없으면 서버에서 만료된 것이다.
                    if (settings.token != null && data.user == null) clearToken(settings.token)
                }
                .onFailure { error ->
                    val message = error.message ?: "데이터를 불러오지 못했습니다."
                    // 같은 서버에서 받아둔 값이 있으면 화면을 비우지 않고 경고만 띄운다.
                    val snapshot = last?.takeIf { it.baseUrl == settings.baseUrl }
                    emit(
                        if (snapshot != null) DashboardUiState.Ready(refreshId, snapshot.baseUrl, snapshot.data, message)
                        else DashboardUiState.Failed(refreshId, message)
                    )
                }
            delay(settings.refreshSeconds.coerceIn(5, 120) * 1_000L)
        }
    }

    /** 진행 중인 조회를 버리고 즉시 다시 조회한다. */
    fun refresh() {
        lastRefreshId.update { it + 1 }
    }

    /** 지금부터 시작한 조회의 결과가 화면에 나올 때까지 기다린다. */
    suspend fun refreshAndWait() {
        val id = lastRefreshId.updateAndGet { it + 1 }
        state.first { it.refreshId >= id }
    }

    private data class Snapshot(val baseUrl: String, val data: DashboardDto)
}
