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
import kr.smartfarm.android.data.ControlKind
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
    isBusy: (ControlKind, Long) -> Boolean,
    onControlDevice: (DeviceDto, String) -> Unit,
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
            0 -> DeviceList(data.devices, isBusy, onControlDevice, contentPadding, zone)
            1 -> AutomationList(data.automations, isBusy, onAutomationEnabled, contentPadding)
            else -> ScheduleList(data.schedules, isBusy, onScheduleEnabled, contentPadding, zone)
        }
    }
}

@Composable
private fun DeviceList(
    devices: List<DeviceDto>,
    isBusy: (ControlKind, Long) -> Boolean,
    onControlDevice: (DeviceDto, String) -> Unit,
    contentPadding: PaddingValues,
    zone: ZoneId,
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
            DeviceRow(device, isBusy(ControlKind.DEVICE, device.id), onControlDevice, zone)
        }
    }
}

@Composable
private fun DeviceRow(
    device: DeviceDto,
    busy: Boolean,
    onControlDevice: (DeviceDto, String) -> Unit,
    zone: ZoneId,
) {
    val openClose = device.controlKind == "openclose"
    val buttons = listOf(
        if (openClose) "열림" to "open" else "켜기" to "on",
        if (openClose) "닫힘" to "close" else "끄기" to "off",
        "전환" to device.oppositeAction,
    )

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
                        text = "마지막 변경 " + Formats.hourMinute(device.updatedAt, zone),
                        color = TextFaint,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            if (busy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            buttons.forEach { (label, action) ->
                // 요청 중에도 자리를 지켜, 아래 장비의 버튼이 손가락 밑으로 올라오지 않게 한다.
                OutlinedButton(
                    onClick = { onControlDevice(device, action) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(label, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun AutomationList(
    rules: List<AutomationDto>,
    isBusy: (ControlKind, Long) -> Boolean,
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
                busy = isBusy(ControlKind.AUTOMATION, rule.id),
                onEnabled = { onEnabled(rule, it) },
            )
        }
    }
}

@Composable
private fun ScheduleList(
    schedules: List<ScheduleDto>,
    isBusy: (ControlKind, Long) -> Boolean,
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
                busy = isBusy(ControlKind.SCHEDULE, schedule.id),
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
                // 이름이 길어도 열림/닫힘이 찌그러지지 않게 한다.
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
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
