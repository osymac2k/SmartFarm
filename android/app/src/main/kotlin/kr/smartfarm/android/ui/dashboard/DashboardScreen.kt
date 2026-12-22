package kr.smartfarm.android.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kr.smartfarm.android.data.ControlKind
import kr.smartfarm.android.ui.common.EmptyState
import kr.smartfarm.android.ui.common.SectionCard
import kr.smartfarm.android.ui.common.Tag
import kr.smartfarm.android.ui.common.WarningBanner
import kr.smartfarm.android.ui.common.deviceIcon
import kr.smartfarm.android.ui.common.sensorIcon
import kr.smartfarm.android.ui.common.weatherIcon
import kr.smartfarm.android.ui.theme.Accent
import kr.smartfarm.android.ui.theme.Amber
import kr.smartfarm.android.ui.theme.Blue
import kr.smartfarm.android.ui.theme.Elevated
import kr.smartfarm.android.ui.theme.Line
import kr.smartfarm.android.ui.theme.Purple
import kr.smartfarm.android.ui.theme.Red
import kr.smartfarm.android.ui.theme.TextDim
import kr.smartfarm.android.ui.theme.TextFaint
import kr.smartfarm.android.ui.theme.actionColor
import kr.smartfarm.android.ui.theme.sensorColor
import kr.smartfarm.android.ui.theme.sourceColor
import kr.smartfarm.core.format.Formats
import kr.smartfarm.core.model.DashboardDto
import kr.smartfarm.core.model.DeviceDto
import kr.smartfarm.core.model.LogDto
import kr.smartfarm.core.model.SensorDto
import java.time.ZoneId

/** 대시보드 - 기상, 빠른 제어, 센서 현황, 금일 요약. */
@Composable
fun DashboardContent(
    data: DashboardDto,
    isBusy: (ControlKind, Long) -> Boolean,
    onControlDevice: (DeviceDto, String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val zone = Formats.zoneOf(data.site?.timezone)

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (data.status.staleSensors.isNotEmpty()) {
            item { WarningBanner("값이 들어오지 않는 센서: " + data.status.staleSensors.joinToString(", ")) }
        }
        item { WeatherCard(data, zone) }
        item { QuickControlCard(data.quickControls, isBusy, onControlDevice) }
        item { ExternalSensorCard(data.sensors.external) }
        items(data.sensors.internal, key = { it.houseId }) { house ->
            SectionCard(title = "내부 센서", subtitle = house.houseName + (house.crop?.let { " · $it" } ?: "")) {
                SensorRow(house.sensors)
            }
        }
        item { TodayCard(data) }
        item { SummaryCard(data) }
        item { LogCard(data.logs, zone) }
    }
}

@Composable
private fun WeatherCard(data: DashboardDto, zone: ZoneId) {
    val current = data.weather.current
    SectionCard(
        title = "현재 기상 정보",
        subtitle = Formats.hourMinute(current?.observedAt, zone).takeIf { it != "-" }?.let { "$it 기준" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(
                imageVector = weatherIcon(current?.condition),
                contentDescription = current?.condition,
                tint = Amber,
                modifier = Modifier.size(44.dp),
            )
            Column {
                Text(
                    text = current?.temperature?.let { "${it.toInt()}°C" } ?: "--°C",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(current?.condition ?: "-", color = TextDim, style = MaterialTheme.typography.bodySmall)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            WeatherMetric(Icons.Rounded.WaterDrop, "습도", current?.humidity?.let { "${it.toInt()}%" } ?: "-", Modifier.weight(1f))
            WeatherMetric(Icons.Rounded.Grain, "강수", current?.precipitation ?: "-", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            WeatherMetric(Icons.Rounded.Air, "풍속", current?.windSpeed?.let { "${it}m/s" } ?: "-", Modifier.weight(1f))
            WeatherMetric(Icons.Rounded.Explore, "풍향", current?.windDir ?: "-", Modifier.weight(1f))
        }

        if (data.weather.forecast.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                data.weather.forecast.forEach { day ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .background(Elevated, RoundedCornerShape(8.dp))
                            .border(1.dp, Line, RoundedCornerShape(8.dp))
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(day.dayLabel ?: day.forecastDate, color = TextFaint, style = MaterialTheme.typography.labelSmall)
                        Icon(weatherIcon(day.condition), contentDescription = null, tint = TextDim, modifier = Modifier.size(16.dp))
                        Text(
                            text = "${day.tempMin?.let { "$it°" } ?: "-"} / ${day.tempMax?.let { "$it°" } ?: "-"}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WeatherMetric(icon: ImageVector, label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Elevated, RoundedCornerShape(8.dp))
            .border(1.dp, Line, RoundedCornerShape(8.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Blue, modifier = Modifier.size(17.dp))
        Column {
            Text(label, color = TextFaint, style = MaterialTheme.typography.labelSmall)
            Text(value, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun QuickControlCard(
    devices: List<DeviceDto>,
    isBusy: (ControlKind, Long) -> Boolean,
    onControl: (DeviceDto, String) -> Unit,
) {
    SectionCard(title = "빠른 제어", subtitle = "탭하면 상태가 전환됩니다") {
        if (devices.isEmpty()) {
            EmptyState("빠른 제어 장비가 없습니다")
            return@SectionCard
        }
        devices.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { device ->
                    QuickControlTile(device, isBusy(ControlKind.DEVICE, device.id), onControl, Modifier.weight(1f))
                }
                if (row.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun QuickControlTile(
    device: DeviceDto,
    busy: Boolean,
    onControl: (DeviceDto, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = device.active
    val borderColor = if (active) Red.copy(alpha = 0.55f) else Line
    val background = if (active) Red.copy(alpha = 0.07f) else Elevated

    Column(
        modifier = modifier
            .background(background, RoundedCornerShape(10.dp))
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(enabled = !busy) { onControl(device, device.oppositeAction) }
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (busy) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        } else {
            Icon(
                imageVector = deviceIcon(device.deviceType),
                contentDescription = device.name,
                tint = if (active) Red else TextDim,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(device.name, style = MaterialTheme.typography.titleSmall)
        Text(
            text = device.stateLabel,
            color = if (active) Red else TextFaint,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun ExternalSensorCard(sensors: List<SensorDto>) {
    SectionCard(title = "외부 센서") {
        if (sensors.isEmpty()) EmptyState("외부 센서가 없습니다") else SensorRow(sensors)
    }
}

@Composable
private fun SensorRow(sensors: List<SensorDto>) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(sensors, key = { it.sensorId }) { sensor -> SensorTile(sensor) }
    }
}

@Composable
private fun SensorTile(sensor: SensorDto) {
    Column(
        modifier = Modifier
            .width(104.dp)
            .background(Elevated, RoundedCornerShape(10.dp))
            .border(1.dp, Line, RoundedCornerShape(10.dp))
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = sensorIcon(sensor.sensorType),
            contentDescription = null,
            tint = sensorColor(sensor.sensorType),
            modifier = Modifier.size(19.dp),
        )
        Text(sensor.name, color = TextFaint, style = MaterialTheme.typography.labelSmall)
        Text(
            text = Formats.sensorValue(sensor.display, sensor.value, sensor.unit),
            color = sensorColor(sensor.sensorType),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun TodayCard(data: DashboardDto) {
    val today = data.today
    SectionCard(title = "금일 요약") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            TodayTile(
                label = "평균 기온",
                value = today.avgTemperature?.let { "$it°C" } ?: "-",
                suffix = Formats.trendSymbol(today.temperatureTrend),
                color = Red,
                modifier = Modifier.weight(1f),
            )
            TodayTile(
                label = "평균 습도",
                value = today.avgHumidity?.let { "$it%" } ?: "-",
                suffix = Formats.trendSymbol(today.humidityTrend),
                color = Accent,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            TodayTile("총 강수량", today.precipitationLabel, "", Blue, Modifier.weight(1f))
            TodayTile("일사량", today.solarLabel, "", Blue, Modifier.weight(1f))
        }
    }
}

@Composable
private fun TodayTile(
    label: String,
    value: String,
    suffix: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(Elevated, RoundedCornerShape(10.dp))
            .border(1.dp, Line, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = TextFaint, style = MaterialTheme.typography.labelSmall)
        Text("$value $suffix".trim(), color = color, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun SummaryCard(data: DashboardDto) {
    val summary = data.summary
    SectionCard(title = "주요 요약") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            SummaryTile("온실", summary.houses, Accent, Modifier.weight(1f))
            SummaryTile("센서", summary.sensors, Blue, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            SummaryTile("자동제어", summary.automations, Amber, Modifier.weight(1f))
            SummaryTile("일정제어", summary.schedules, Purple, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SummaryTile(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Elevated, RoundedCornerShape(10.dp))
            .border(1.dp, Line, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = TextFaint, style = MaterialTheme.typography.labelMedium)
        Text("$value", color = color, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun LogCard(logs: List<LogDto>, zone: ZoneId) {
    SectionCard(title = "제어 로그", subtitle = "오늘 최근 5건") {
        val visible = logs.filter { it.result != "skipped" }.take(5)
        if (visible.isEmpty()) {
            EmptyState("오늘 제어 이력 없음")
            return@SectionCard
        }
        visible.forEach { log ->
            val failed = log.result == "failed"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    Formats.hourMinute(log.createdAt, zone),
                    color = TextFaint,
                    style = MaterialTheme.typography.labelMedium,
                )
                Tag(log.sourceLabel, sourceColor(log.source))
                Text(
                    text = "${log.deviceName} · ${log.actionLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (failed) TextDim else actionColor(log.action),
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (failed) Tag("실행 안 됨", Amber)
            }
            if (failed && !log.message.isNullOrBlank()) {
                Text(log.message.orEmpty(), color = TextFaint, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
