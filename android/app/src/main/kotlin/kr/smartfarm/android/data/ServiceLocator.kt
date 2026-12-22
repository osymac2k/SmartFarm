package kr.smartfarm.android.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kr.smartfarm.core.SmartFarmRepository
import kr.smartfarm.core.net.ApiClient
import kr.smartfarm.core.net.BaseUrlProvider
import kr.smartfarm.core.net.DEFAULT_BASE_URL
import kr.smartfarm.core.net.normalizedBaseUrl

/**
 * 의존성 조립(수동 DI).
 *
 * 서버 주소는 설정에서 바뀔 수 있으므로 인터셉터가 매 요청마다 최신 값을 읽는다.
 */
class ServiceLocator(context: Context, enableLogging: Boolean) {

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settingsRepository: SettingsRepository = SettingsRepository(context.applicationContext)

    @Volatile
    private var currentBaseUrl: String = DEFAULT_BASE_URL

    /** 구독자에게 설정이 전달되기 전에 서버 주소부터 바꾼다(첫 요청이 기본 주소로 나가지 않도록). */
    private val appliedSettings = settingsRepository.settings
        .onEach { currentBaseUrl = it.baseUrl.normalizedBaseUrl() }

    val repository: SmartFarmRepository = SmartFarmRepository(
        ApiClient.create(BaseUrlProvider { currentBaseUrl }, enableLogging = enableLogging)
    )

    val dashboardStore: DashboardStore = DashboardStore(repository, appliedSettings, appScope)

    init {
        // 대시보드를 구독하지 않는 동안(연결 테스트 등)에도 주소 변경을 반영한다.
        appliedSettings.launchIn(appScope)
    }
}
