package kr.smartfarm.android.ui.alarm

import kr.smartfarm.android.data.ControlKind
import kr.smartfarm.android.data.ControlTarget
import kr.smartfarm.android.data.ServiceLocator
import kr.smartfarm.android.ui.common.BaseControlViewModel

class AlarmViewModel(locator: ServiceLocator) : BaseControlViewModel(locator) {

    fun acknowledgeAll(baseUrl: String) =
        locator.controlStore.run(ControlTarget(baseUrl, ControlKind.ALARMS), "알람 일괄 확인") { server ->
            locator.repository.acknowledgeAllAlarms(server).map { "알람 ${it.acknowledged}건을 확인 처리했습니다." }
        }
}
