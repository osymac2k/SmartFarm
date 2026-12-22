package kr.smartfarm.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kr.smartfarm.core.ApiException
import kr.smartfarm.core.Notice
import kr.smartfarm.core.net.ServerConnection
import kr.smartfarm.core.withNotice

enum class ControlKind { DEVICE, AUTOMATION, SCHEDULE, ALARMS, ENGINE }

/** 제어 대상. id 는 서버끼리도, 장비·자동 제어·일정 제어끼리도 겹치므로 서버와 종류까지 구분한다. */
data class ControlTarget(val baseUrl: String, val kind: ControlKind, val id: Long = 0)

/**
 * 제어 요청을 보내고 결과를 알린다.
 *
 * 모든 화면이 하나를 나눠 쓰므로 다른 화면에서 누른 장비도 요청 중으로 보이고, 화면을 떠나도 요청이 취소되지 않는다.
 */
class ControlStore(
    private val settings: StateFlow<AppSettings?>,
    private val dashboardStore: DashboardStore,
    private val clearToken: suspend (String) -> Unit,
    private val notices: MutableStateFlow<List<Notice>>,
    private val scope: CoroutineScope,
) {

    private val _busy = MutableStateFlow<Set<ControlTarget>>(emptySet())

    /** 제어 요청 중인 항목(중복 탭 방지 및 로딩 표시). */
    val busy: StateFlow<Set<ControlTarget>> = _busy.asStateFlow()

    /**
     * 누를 때 화면에 보이던 서버([ControlTarget.baseUrl])로 [request] 를 보낸다. 실패하면 [name] 이 실패했다고 알린다.
     *
     * 실패한 것처럼 보여도 서버에서는 실행됐을 수 있으므로 항상 다시 조회하고, 그 결과가 나올 때까지 요청 중으로 둔다.
     */
    fun run(target: ControlTarget, name: String, request: suspend (ServerConnection) -> Result<String>) {
        // 화면이 다시 그려지기 전에 한 번 더 눌러도 요청을 두 번 보내지 않는다.
        if (target in _busy.value) return
        val server = settings.value?.connection
        if (server?.baseUrl != target.baseUrl) {
            notify(target, "서버 주소가 바뀌어 실행하지 않았습니다.", failedName = name)
            return
        }

        _busy.update { it + target }
        scope.launch {
            val result = request(server)
            result.onFailure { notify(target, failureMessage(it, server), failedName = name) }
            // 그사이 서버를 바꿨으면 지금 보는 농장의 결과가 아니므로 실패만 알린다.
            if (settings.value?.baseUrl == server.baseUrl) {
                result.onSuccess { notify(target, it) }
                dashboardStore.refreshAndWait()
            }
            _busy.update { it - target }
        }
    }

    private fun notify(target: ControlTarget, text: String, failedName: String? = null) =
        notices.update { it.withNotice(Notice(target, text, failedName, target.baseUrl)) }

    private suspend fun failureMessage(error: Throwable, server: ServerConnection): String {
        val message = error.message ?: "요청이 실패했습니다."
        if ((error as? ApiException)?.statusCode != 401) return message
        server.token?.let { clearToken(it) }
        return "$message 설정에서 로그인하세요."
    }
}
