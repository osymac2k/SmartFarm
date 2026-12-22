package kr.smartfarm.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kr.smartfarm.core.Notice
import kr.smartfarm.core.SmartFarmRepository
import kr.smartfarm.core.net.baseUrlError
import kr.smartfarm.core.withNotice

/**
 * 설정 저장, 로그인, 연결 테스트를 처리하고 결과를 알린다.
 *
 * 화면을 떠나도 취소되지 않는다. 로그인을 도중에 취소하면 서버에는 세션이 생겼는데 앱은 로그인되지 않는다.
 */
class SettingsStore(
    private val settings: StateFlow<AppSettings?>,
    private val settingsRepository: SettingsRepository,
    private val repository: SmartFarmRepository,
    private val dashboardStore: DashboardStore,
    private val notices: MutableStateFlow<List<Notice>>,
    private val scope: CoroutineScope,
) {

    private val _testing = MutableStateFlow(false)
    val testing: StateFlow<Boolean> = _testing.asStateFlow()

    private val _loggingIn = MutableStateFlow(false)
    val loggingIn: StateFlow<Boolean> = _loggingIn.asStateFlow()

    fun save(baseUrl: String, refreshSeconds: Int) {
        baseUrl.baseUrlError()?.let { error ->
            notify("저장", error, failed = true)
            return
        }
        scope.launch {
            settingsRepository.update(baseUrl, refreshSeconds)
            notify("저장", "설정을 저장했습니다.")
            dashboardStore.refresh()
        }
    }

    /** 입력한 주소의 서버에 로그인하고, 성공하면 그 주소를 저장한다. */
    fun login(baseUrl: String, username: String, password: String) {
        if (_loggingIn.value) return
        _loggingIn.value = true
        scope.launch {
            repository.login(baseUrl, username.trim(), password)
                .onSuccess { session ->
                    settingsRepository.saveLogin(baseUrl, session.username, session.token)
                    notify("로그인", "${session.displayName}님, 로그인했습니다.")
                }
                .onFailure { error -> notify("로그인", error.message ?: "로그인하지 못했습니다.", failed = true) }
            _loggingIn.value = false
        }
    }

    /** 서버에 연결되지 않아도 이 기기에서는 로그아웃한다. */
    fun logout() {
        val current = settings.value ?: return
        val token = current.token ?: return
        scope.launch {
            settingsRepository.clearToken(token)
            notify("로그인", "로그아웃했습니다.")
            repository.logout(current.connection)
        }
    }

    /** 저장하지 않았더라도 입력한 주소로 실제 연결을 확인한다. */
    fun testConnection(baseUrl: String) {
        _testing.value = true
        scope.launch {
            repository.health(baseUrl)
                .onSuccess { health ->
                    notify("연결 테스트", "연결 성공 · 상태 ${health.label} · 미확인 알람 ${health.unacknowledgedAlarms}건")
                }
                .onFailure { error -> notify("연결 테스트", error.message ?: "연결에 실패했습니다.", failed = true) }
            _testing.value = false
        }
    }

    /** 로그인 실패가 연결 테스트 결과에 가려지지 않도록 [task] 마다 따로 안내한다. */
    private fun notify(task: String, text: String, failed: Boolean = false) =
        notices.update { it.withNotice(Notice(task, text, failedName = task.takeIf { failed })) }
}
