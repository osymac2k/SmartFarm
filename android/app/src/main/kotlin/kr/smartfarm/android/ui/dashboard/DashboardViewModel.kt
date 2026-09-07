package kr.smartfarm.android.ui.dashboard

import kr.smartfarm.android.data.ServiceLocator
import kr.smartfarm.android.ui.common.BaseControlViewModel

class DashboardViewModel(locator: ServiceLocator) : BaseControlViewModel(locator) {

    /** 서버의 제어 엔진을 즉시 한 번 실행한다(현장에서 반영을 바로 보고 싶을 때). */
    fun runEngineTick() = runControl(null) {
        locator.repository.engineTick().map { tick ->
            "엔진 실행: 자동 ${tick.automation.size}건 / 일정 ${tick.schedule.size}건"
        }
    }
}
