package kr.smartfarm.android.ui.control

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kr.smartfarm.android.ui.common.EmptyState
import kr.smartfarm.android.ui.common.SectionCard
import kr.smartfarm.android.ui.common.deviceIcon
import kr.smartfarm.android.ui.theme.Background
import kr.smartfarm.android.ui.theme.Elevated
import kr.smartfarm.android.ui.theme.Line
import kr.smartfarm.android.ui.theme.Red
import kr.smartfarm.android.ui.theme.TextDim
import kr.smartfarm.android.ui.theme.TextFaint
import kr.smartfarm.android.ui.theme.actionColor
import kr.smartfarm.core.format.Formats
import kr.smartfarm.core.model.AutomationDto
import kr.smartfarm.core.model.DashboardDto
import kr.smartfarm.core.model.DeviceDto
import kr.smartfarm.core.model.ScheduleDto
import java.time.ZoneId

private val TABS = listOf("장비", "자동 제어", "일정 제어")

/** 제어 화면 - 장비 수동 제어와 자동/일정 규칙 사용여부. */
@Composable
fun ControlContent(
    data: DashboardDto,
    busyIds: Set<Long>,
    onControlDevice: (Long, String) -> Unit,
    onToggleDevice: (Long) -> Unit,
    onAutomationEnabled: (AutomationDto, Boolean) -> Unit,
    onScheduleEnabled: (ScheduleDto, Boolean) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val zone = Formats.zoneOf(data.site?.timezone)

    Column(modifier = modifier.fillMaxWidth()) {
        TabRow(selectedTabIndex = selectedTab, containerColor = Background) {
            TABS.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = { Text(title, style = MaterialTheme.typography.bodyMedium) },
                )
            }
        }

        when (selectedTab) {
            0 -> DeviceList(data.devices, busyIds, onControlDevice, onToggleDevice, contentPadding)
            1 -> AutomationList(data.automations, busyIds, onAutomationEnabled, contentPadding)
            else -> ScheduleList(data.schedules, busyIds, onScheduleEnabled, contentPadding, zone)
        }
    }
}

@Composable
private fun DeviceList(
    devices: List<DeviceDto>,
    busyIds: Set<Long>,
    onControlDevice: (Long, String) -> Unit,
    onToggleDevice: (Long) -> Unit,
    contentPadding: PaddingValues,
) {
    if (devices.isEmpty()) {
        EmptyState("등록된 장비가 없습니다")
        return
    }
    LazyColumn(
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(devices, key = { it.id }) { device ->
            DeviceRow(device, busyIds.contains(device.id), onControlDevice, onToggleDevice)
        }
    }
}

@Composable
private fun DeviceRow(
    device: DeviceDto,
    busy: Boolean,
    onControlDevice: (Long, String) -> Unit,
    onToggleDevice: (Long) -> Unit,
) {
    val openClose = device.controlKind == "openclose"
    val onLabel = if (openClose) "열림" else "켜기"
    val offLabel = if (openClose) "닫힘" else "끄기"

    SectionCard(title = device.name, subtitle = device.houseName) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = deviceIcon(device.deviceType),
                    contentDescription = null,
                    tint = if (device.active) Red else TextDim,
                    modifier = Modifier.size(20.dp),
                )
                Column {
                    Text(device.stateLabel, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "마지막 변경 " + Formats.hourMinute(device.updatedAt),
                        color = TextFaint,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            if (busy) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { onControlDevice(device.id, if (openClose) "open" else "on") }) {
                        Text(onLabel, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(onClick = { onControlDevice(device.id, if (openClose) "close" else "off") }) {
                        Text(offLabel, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(onClick = { onToggleDevice(device.id) }) {
                        Text("전환", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun AutomationList(
    rules: List<AutomationDto>,
    busyIds: Set<Long>,
    onEnabled: (AutomationDto, Boolean) -> Unit,
    contentPadding: PaddingValues,
) {
    if (rules.isEmpty()) {
        EmptyState("등록된 자동 제어가 없습니다")
        return
    }
    LazyColumn(contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(rules, key = { it.id }) { rule ->
            RuleRow(
                title = rule.name,
                subtitle = "${rule.houseName} · ${rule.deviceName}",
                detail = rule.conditionText,
                action = rule.actionLabel,
                actionKey = rule.action,
                enabled = rule.enabled,
                busy = busyIds.contains(rule.id),
                onEnabled = { onEnabled(rule, it) },
            )
        }
    }
}

@Composable
private fun ScheduleList(
    schedules: List<ScheduleDto>,
    busyIds: Set<Long>,
    onEnabled: (ScheduleDto, Boolean) -> Unit,
    contentPadding: PaddingValues,
    zone: ZoneId,
) {
    if (schedules.isEmpty()) {
        EmptyState("등록된 일정 제어가 없습니다")
        return
    }
    LazyColumn(contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(schedules, key = { it.id }) { schedule ->
            val next = Formats.shortStamp(schedule.nextRunAt, zone)
            RuleRow(
                title = schedule.name,
                subtitle = "${schedule.houseName} · ${schedule.deviceName}",
                detail = schedule.scheduleLabel + if (next != "-") "   다음 $next" else "",
                action = schedule.actionLabel,
                actionKey = schedule.action,
                enabled = schedule.enabled,
                busy = busyIds.contains(schedule.id),
                onEnabled = { onEnabled(schedule, it) },
            )
        }
    }
}

@Composable
private fun RuleRow(
    title: String,
    subtitle: String,
    detail: String,
    action: String,
    actionKey: String,
    enabled: Boolean,
    busy: Boolean,
    onEnabled: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Elevated, RoundedCornerShape(10.dp))
            .border(1.dp, Line, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(action, color = actionColor(actionKey), style = MaterialTheme.typography.labelMedium)
            }
            Text(subtitle, color = TextFaint, style = MaterialTheme.typography.labelSmall)
            Text(detail, color = TextDim, style = MaterialTheme.typography.bodySmall)
        }

        Box(contentAlignment = Alignment.Center) {
            if (busy) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Switch(checked = enabled, onCheckedChange = onEnabled)
            }
        }
    }
}
