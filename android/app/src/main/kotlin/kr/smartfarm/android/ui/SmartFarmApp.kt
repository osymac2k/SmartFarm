package kr.smartfarm.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.flow.Flow
import kr.smartfarm.android.SmartFarmApplication
import kr.smartfarm.android.data.DashboardUiState
import kr.smartfarm.android.data.ServiceLocator
import kr.smartfarm.android.ui.alarm.AlarmContent
import kr.smartfarm.android.ui.alarm.AlarmViewModel
import kr.smartfarm.android.ui.chart.ChartContent
import kr.smartfarm.android.ui.chart.ChartViewModel
import kr.smartfarm.android.ui.common.LoadingState
import kr.smartfarm.android.ui.common.SmartFarmViewModelFactory
import kr.smartfarm.android.ui.common.StatusPill
import kr.smartfarm.android.ui.common.WarningBanner
import kr.smartfarm.android.ui.control.ControlContent
import kr.smartfarm.android.ui.control.ControlViewModel
import kr.smartfarm.android.ui.dashboard.DashboardContent
import kr.smartfarm.android.ui.dashboard.DashboardViewModel
import kr.smartfarm.android.ui.settings.SettingsContent
import kr.smartfarm.android.ui.settings.SettingsViewModel
import kr.smartfarm.android.ui.theme.Accent
import kr.smartfarm.android.ui.theme.Amber
import kr.smartfarm.android.ui.theme.Background
import kr.smartfarm.android.ui.theme.Red
import kr.smartfarm.android.ui.theme.TextDim
import kr.smartfarm.core.format.Formats
import kr.smartfarm.core.model.DashboardDto

private enum class Destination(val route: String, val label: String, val icon: ImageVector) {
    DASHBOARD("dashboard", "대시보드", Icons.Rounded.Home),
    CONTROL("control", "제어", Icons.Rounded.Tune),
    CHART("chart", "차트", Icons.Rounded.ShowChart),
    ALARM("alarm", "알람", Icons.Rounded.Notifications),
    SETTINGS("settings", "설정", Icons.Rounded.Settings),
}

@Composable
fun rememberLocator(): ServiceLocator {
    val context = LocalContext.current
    return remember(context) {
        (context.applicationContext as SmartFarmApplication).locator
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartFarmApp() {
    val locator = rememberLocator()
    val factory = remember(locator) { SmartFarmViewModelFactory(locator) }
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val dashboardState by locator.dashboardStore.state.collectAsStateWithLifecycle()
    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route

    Scaffold(
        containerColor = Background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Background),
                title = { AppBarTitle(dashboardState) },
                actions = {
                    IconButton(onClick = { locator.dashboardStore.refresh() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "새로고침", tint = TextDim)
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Background) {
                val unread = (dashboardState as? DashboardUiState.Ready)
                    ?.data?.status?.unacknowledgedAlarms ?: 0

                Destination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = currentRoute == destination.route,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            if (destination == Destination.ALARM && unread > 0) {
                                BadgedBox(badge = { Badge { Text(if (unread > 99) "99+" else "$unread") } }) {
                                    Icon(destination.icon, contentDescription = destination.label)
                                }
                            } else {
                                Icon(destination.icon, contentDescription = destination.label)
                            }
                        },
                        label = { Text(destination.label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = padding.calculateTopPadding() + 4.dp,
            bottom = padding.calculateBottomPadding() + 12.dp,
        )

        NavHost(
            navController = navController,
            startDestination = Destination.DASHBOARD.route,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(Destination.DASHBOARD.route) {
                val viewModel: DashboardViewModel = viewModel(factory = factory)
                ShowMessages(viewModel.messages, snackbarHostState)
                val busyIds by viewModel.busyIds.collectAsStateWithLifecycle()

                DashboardStateHost(dashboardState, contentPadding, onRetry = viewModel::refresh) { data ->
                    DashboardContent(
                        data = data,
                        busyIds = busyIds,
                        onToggleDevice = viewModel::toggleDevice,
                        contentPadding = contentPadding,
                    )
                }
            }

            composable(Destination.CONTROL.route) {
                val viewModel: ControlViewModel = viewModel(factory = factory)
                ShowMessages(viewModel.messages, snackbarHostState)
                val busyIds by viewModel.busyIds.collectAsStateWithLifecycle()

                DashboardStateHost(dashboardState, contentPadding, onRetry = viewModel::refresh) { data ->
                    ControlContent(
                        data = data,
                        busyIds = busyIds,
                        onControlDevice = viewModel::controlDevice,
                        onToggleDevice = viewModel::toggleDevice,
                        onAutomationEnabled = { rule, enabled ->
                            viewModel.setAutomationEnabled(rule.id, rule.name, enabled)
                        },
                        onScheduleEnabled = { schedule, enabled ->
                            viewModel.setScheduleEnabled(schedule.id, schedule.name, enabled)
                        },
                        contentPadding = contentPadding,
                    )
                }
            }

            composable(Destination.CHART.route) {
                val viewModel: ChartViewModel = viewModel(factory = factory)
                val chartState by viewModel.state.collectAsStateWithLifecycle()
                val sensors by viewModel.sensorSource.collectAsStateWithLifecycle()
                LaunchedEffect(sensors) { viewModel.onSensorsLoaded(sensors) }

                val timezone = (dashboardState as? DashboardUiState.Ready)?.data?.site?.timezone
                ChartContent(
                    state = chartState,
                    zone = Formats.zoneOf(timezone),
                    onSelectSensor = viewModel::selectSensor,
                    onSelectRange = viewModel::selectRange,
                    contentPadding = contentPadding,
                )
            }

            composable(Destination.ALARM.route) {
                val viewModel: AlarmViewModel = viewModel(factory = factory)
                ShowMessages(viewModel.messages, snackbarHostState)

                DashboardStateHost(dashboardState, contentPadding, onRetry = viewModel::refresh) { data ->
                    AlarmContent(
                        data = data,
                        onAcknowledgeAll = viewModel::acknowledgeAll,
                        contentPadding = contentPadding,
                    )
                }
            }

            composable(Destination.SETTINGS.route) {
                val viewModel: SettingsViewModel = viewModel(factory = factory)
                val dashboardViewModel: DashboardViewModel = viewModel(factory = factory)
                ShowMessages(viewModel.messages, snackbarHostState)
                ShowMessages(dashboardViewModel.messages, snackbarHostState)

                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val testing by viewModel.testing.collectAsStateWithLifecycle()

                SettingsContent(
                    settings = settings,
                    testing = testing,
                    onSave = viewModel::save,
                    onTestConnection = viewModel::testConnection,
                    onRunEngineTick = dashboardViewModel::runEngineTick,
                    contentPadding = contentPadding,
                )
            }
        }
    }
}

@Composable
private fun AppBarTitle(state: DashboardUiState) {
    val ready = state as? DashboardUiState.Ready
    val data = ready?.data

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            Text(
                text = data?.site?.name ?: "팜톡 관제",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = Formats.clock(data?.serverTime, Formats.zoneOf(data?.site?.timezone)),
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        val status = data?.status
        if (status != null) {
            StatusPill(
                label = status.label,
                color = when (status.state) {
                    "normal" -> Accent
                    "stale" -> Amber
                    else -> Red
                },
            )
        }
    }
}

/** 로딩/실패/정상 상태를 공통 처리한다. */
@Composable
private fun DashboardStateHost(
    state: DashboardUiState,
    contentPadding: PaddingValues,
    onRetry: () -> Unit,
    content: @Composable (DashboardDto) -> Unit,
) {
    when (state) {
        is DashboardUiState.Loading -> LoadingState(Modifier.fillMaxSize())

        is DashboardUiState.Failed -> Column(
            modifier = Modifier.fillMaxSize().padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WarningBanner(state.message, error = true)
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("다시 시도") }
            Text(
                "설정 탭에서 서버 주소를 확인하세요.",
                color = TextDim,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        is DashboardUiState.Ready -> Box(Modifier.fillMaxSize()) {
            content(state.data)
            state.staleError?.let { message ->
                Box(Modifier.fillMaxWidth().padding(contentPadding), contentAlignment = Alignment.TopCenter) {
                    WarningBanner(message)
                }
            }
        }
    }
}

/** 뷰모델이 보낸 안내 메시지를 스낵바로 띄운다. */
@Composable
private fun ShowMessages(messages: Flow<String>, snackbarHostState: SnackbarHostState) {
    LaunchedEffect(messages) {
        messages.collect { message -> snackbarHostState.showSnackbar(message) }
    }
}
