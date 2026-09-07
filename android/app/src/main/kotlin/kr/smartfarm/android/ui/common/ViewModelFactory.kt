package kr.smartfarm.android.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kr.smartfarm.android.data.ServiceLocator
import kr.smartfarm.android.ui.alarm.AlarmViewModel
import kr.smartfarm.android.ui.chart.ChartViewModel
import kr.smartfarm.android.ui.control.ControlViewModel
import kr.smartfarm.android.ui.dashboard.DashboardViewModel
import kr.smartfarm.android.ui.settings.SettingsViewModel

/** 수동 DI 용 뷰모델 팩토리. */
class SmartFarmViewModelFactory(private val locator: ServiceLocator) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val viewModel: ViewModel = when {
            modelClass.isAssignableFrom(DashboardViewModel::class.java) -> DashboardViewModel(locator)
            modelClass.isAssignableFrom(ControlViewModel::class.java) -> ControlViewModel(locator)
            modelClass.isAssignableFrom(ChartViewModel::class.java) -> ChartViewModel(locator)
            modelClass.isAssignableFrom(AlarmViewModel::class.java) -> AlarmViewModel(locator)
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(locator)
            else -> throw IllegalArgumentException("알 수 없는 뷰모델: ${modelClass.name}")
        }
        return viewModel as T
    }
}
