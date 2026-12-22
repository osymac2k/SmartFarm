package kr.smartfarm.android.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kr.smartfarm.core.Notice
import kr.smartfarm.core.SmartFarmRepository
import kr.smartfarm.core.net.ApiClient

/** 의존성 조립(수동 DI). */
class ServiceLocator(context: Context, enableLogging: Boolean) {

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settingsRepository: SettingsRepository = SettingsRepository(context.applicationContext)

    /** 현재 설정. 저장소에서 읽어 오기 전에는 null 이다. */
    val settings: StateFlow<AppSettings?> = settingsRepository.settings
        .stateIn(appScope, SharingStarted.Eagerly, null)

    val repository: SmartFarmRepository = SmartFarmRepository(ApiClient.create(enableLogging = enableLogging))

    val dashboardStore: DashboardStore =
        DashboardStore(repository, settings.filterNotNull(), settingsRepository::clearToken, appScope)

    /** 어느 화면에 있든 띄울 안내. 다 띄우면 비운다. */
    val notices: MutableStateFlow<List<Notice>> = MutableStateFlow(emptyList())

    val controlStore: ControlStore =
        ControlStore(settings, dashboardStore, settingsRepository::clearToken, notices, appScope)

    val settingsStore: SettingsStore =
        SettingsStore(settings, settingsRepository, repository, dashboardStore, notices, appScope)
}
