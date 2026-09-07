package kr.smartfarm.android.ui.alarm

import kr.smartfarm.android.data.ServiceLocator
import kr.smartfarm.android.ui.common.BaseControlViewModel

class AlarmViewModel(locator: ServiceLocator) : BaseControlViewModel(locator) {

    fun acknowledgeAll() = runControl(null) {
        locator.repository.acknowledgeAllAlarms().map { "알람 ${it.acknowledged}건을 확인 처리했습니다." }
    }
}
