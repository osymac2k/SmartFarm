package kr.smartfarm.android.ui.dashboard

import kr.smartfarm.android.data.ControlKind
import kr.smartfarm.android.data.ControlTarget
import kr.smartfarm.android.data.ServiceLocator
import kr.smartfarm.android.ui.common.BaseControlViewModel

class DashboardViewModel(locator: ServiceLocator) : BaseControlViewModel(locator) {

    /** 서버의 제어 엔진을 즉시 한 번 실행한다(현장에서 반영을 바로 보고 싶을 때). */
    fun runEngineTick(baseUrl: String) =
        locator.controlStore.run(ControlTarget(baseUrl, ControlKind.ENGINE), "엔진 즉시 실행") { server ->
            locator.repository.engineTick(server).map { tick ->
                val automations = tick.automation.count { it.error == null }
                val schedules = tick.schedule.count { it.error == null }
                "엔진 실행: 자동 ${automations}건 / 일정 ${schedules}건"
            }
        }
}
