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
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.flow.MutableStateFlow
import kr.smartfarm.android.SmartFarmApplication
import kr.smartfarm.android.data.ControlKind
import kr.smartfarm.android.data.ControlTarget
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
import kr.smartfarm.android.ui.theme.Accent
import kr.smartfarm.android.ui.theme.Amber
import kr.smartfarm.android.ui.theme.Background
import kr.smartfarm.android.ui.theme.Red
import kr.smartfarm.android.ui.theme.TextDim
import kr.smartfarm.core.Notice
import kr.smartfarm.core.format.Formats
import kr.smartfarm.core.textFor

private enum class Destination(val route: String, val label: String, val icon: ImageVector) {
    DASHBOARD("dashboard", "대시보드", Icons.Rounded.Home),
    CONTROL("control", "제어", Icons.Rounded.Tune),
    CHART("chart", "차트", Icons.AutoMirrored.Rounded.ShowChart),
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
    val busy by locator.controlStore.busy.collectAsStateWithLifecycle()
    val settings by locator.settings.collectAsStateWithLifecycle()
    ShowNotices(locator.notices, settings?.baseUrl, snackbarHostState)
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
        val contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)

        NavHost(
            navController = navController,
            startDestination = Destination.DASHBOARD.route,
            // 화면 전체를 상단/하단 바 안쪽에 둔다(제어 화면의 탭 줄이 가려지지 않도록).
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            composable(Destination.DASHBOARD.route) {
                val viewModel: DashboardViewModel = viewModel(factory = factory)

                DashboardStateHost(dashboardState, contentPadding, onRetry = viewModel::refresh) { shown ->
                    DashboardContent(
                        data = shown.data,
                        isBusy = { kind, id -> ControlTarget(shown.baseUrl, kind, id) in busy },
                        onControlDevice = { device, action ->
                            viewModel.controlDevice(shown.baseUrl, device, action)
                        },
                        contentPadding = contentPadding,
                    )
                }
            }

            composable(Destination.CONTROL.route) {
                val viewModel: ControlViewModel = viewModel(factory = factory)

                DashboardStateHost(dashboardState, contentPadding, onRetry = viewModel::refresh) { shown ->
                    ControlContent(
                        data = shown.data,
                        isBusy = { kind, id -> ControlTarget(shown.baseUrl, kind, id) in busy },
                        onControlDevice = { device, action ->
                            viewModel.controlDevice(shown.baseUrl, device, action)
                        },
                        onAutomationEnabled = { rule, enabled ->
                            viewModel.setAutomationEnabled(shown.baseUrl, rule, enabled)
                        },
                        onScheduleEnabled = { schedule, enabled ->
                            viewModel.setScheduleEnabled(shown.baseUrl, schedule, enabled)
                        },
                        contentPadding = contentPadding,
                    )
                }
            }

            composable(Destination.CHART.route) {
                val viewModel: ChartViewModel = viewModel(factory = factory)
                val chartState by viewModel.state.collectAsStateWithLifecycle()
                LaunchedEffect(dashboardState) {
                    (dashboardState as? DashboardUiState.Ready)?.let(viewModel::onDashboard)
                }

                DashboardStateHost(dashboardState, contentPadding, locator.dashboardStore::refresh) { shown ->
                    ChartContent(
                        state = chartState,
                        dashboardError = shown.staleError,
                        zone = Formats.zoneOf(shown.data.site?.timezone),
                        onSelectSensor = viewModel::selectSensor,
                        onSelectRange = viewModel::selectRange,
                        contentPadding = contentPadding,
                    )
                }
            }

            composable(Destination.ALARM.route) {
                val viewModel: AlarmViewModel = viewModel(factory = factory)

                DashboardStateHost(dashboardState, contentPadding, onRetry = viewModel::refresh) { shown ->
                    AlarmContent(
                        data = shown.data,
                        acknowledging = ControlTarget(shown.baseUrl, ControlKind.ALARMS) in busy,
                        onAcknowledgeAll = { viewModel.acknowledgeAll(shown.baseUrl) },
                        contentPadding = contentPadding,
                    )
                }
            }

            composable(Destination.SETTINGS.route) {
                val viewModel: DashboardViewModel = viewModel(factory = factory)
                val store = locator.settingsStore
                val testing by store.testing.collectAsStateWithLifecycle()
                val loggingIn by store.loggingIn.collectAsStateWithLifecycle()

                settings?.let { current ->
                    SettingsContent(
                        settings = current,
                        testing = testing,
                        loggingIn = loggingIn,
                        onSave = store::save,
                        onTestConnection = store::testConnection,
                        onLogin = store::login,
                        onLogout = store::logout,
                        engineRunning = ControlTarget(current.baseUrl, ControlKind.ENGINE) in busy,
                        onRunEngineTick = { viewModel.runEngineTick(current.baseUrl) },
                        contentPadding = contentPadding,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppBarTitle(state: DashboardUiState) {
    val ready = state as? DashboardUiState.Ready
    val data = ready?.data

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // 이름이 길어도 상태 배지가 찌그러지지 않게 한다.
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                text = data?.site?.name ?: "팜톡 관제",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = Formats.clock(data?.serverTime, Formats.zoneOf(data?.site?.timezone)),
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        val status = data?.status
        if (ready?.staleError != null) {
            // 마지막으로 받은 상태가 정상이었더라도 지금 상태는 알 수 없다.
            StatusPill(label = "갱신 실패", color = Red)
        } else if (status != null) {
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
    content: @Composable (DashboardUiState.Ready) -> Unit,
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

        is DashboardUiState.Ready -> Column(Modifier.fillMaxSize()) {
            state.staleError?.let { message ->
                WarningBanner(message, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp))
            }
            Box(Modifier.weight(1f)) { content(state) }
        }
    }
}

/** 제어와 설정의 결과를 스낵바로 띄운다. 띄우는 동안 새 결과가 나오거나 서버가 바뀌면 바로 바꾼다. */
@Composable
private fun ShowNotices(
    pending: MutableStateFlow<List<Notice>>,
    currentBaseUrl: String?,
    snackbarHostState: SnackbarHostState,
) {
    val notices = pending.collectAsStateWithLifecycle().value
    val text = notices.textFor(currentBaseUrl)
    LaunchedEffect(notices, text) {
        text?.let { snackbarHostState.showSnackbar(it) }
        pending.compareAndSet(notices, emptyList())
    }
}
