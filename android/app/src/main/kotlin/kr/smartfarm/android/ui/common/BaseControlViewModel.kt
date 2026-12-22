package kr.smartfarm.android.ui.common

import androidx.lifecycle.ViewModel
import kr.smartfarm.android.data.ControlKind
import kr.smartfarm.android.data.ControlTarget
import kr.smartfarm.android.data.ServiceLocator
import kr.smartfarm.core.model.AutomationDto
import kr.smartfarm.core.model.DeviceDto
import kr.smartfarm.core.model.ScheduleDto

/**
 * 제어 동작을 공유하는 화면들의 공통 뷰모델.
 *
 * baseUrl 은 사용자가 누를 때 화면에 보이던 서버의 주소다.
 */
abstract class BaseControlViewModel(protected val locator: ServiceLocator) : ViewModel() {

    fun refresh() = locator.dashboardStore.refresh()

    fun controlDevice(baseUrl: String, device: DeviceDto, action: String) =
        locator.controlStore.run(ControlTarget(baseUrl, ControlKind.DEVICE, device.id), device.fullName) { server ->
            locator.repository.controlDevice(server, device.id, action)
                .map { device.fullName + if (it.changed) " → ${it.nextStateLabel}" else ": ${it.message}" }
        }

    fun setAutomationEnabled(baseUrl: String, rule: AutomationDto, enabled: Boolean) =
        locator.controlStore.run(ControlTarget(baseUrl, ControlKind.AUTOMATION, rule.id), rule.fullName) { server ->
            locator.repository.setAutomationEnabled(server, rule.id, enabled)
                .map { "${rule.fullName} ${if (it) "사용" else "미사용"}" }
        }

    fun setScheduleEnabled(baseUrl: String, schedule: ScheduleDto, enabled: Boolean) =
        locator.controlStore.run(ControlTarget(baseUrl, ControlKind.SCHEDULE, schedule.id), schedule.fullName) { server ->
            locator.repository.setScheduleEnabled(server, schedule.id, enabled)
                .map { "${schedule.fullName} ${if (it) "사용" else "미사용"}" }
        }
}
