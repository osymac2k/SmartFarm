package kr.smartfarm.android.ui.chart

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kr.smartfarm.android.ui.common.EmptyState
import kr.smartfarm.android.ui.common.LoadingState
import kr.smartfarm.android.ui.common.SectionCard
import kr.smartfarm.android.ui.common.WarningBanner
import kr.smartfarm.android.ui.theme.TextDim
import kr.smartfarm.android.ui.theme.TextFaint
import kr.smartfarm.android.ui.theme.sensorColor
import kr.smartfarm.core.format.Formats
import java.time.ZoneId

/** 센서 데이터 차트 화면. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChartContent(
    state: ChartUiState,
    /** 화면 위쪽에 이미 보이는 조회 오류. 같은 내용을 차트에서 되풀이하지 않는다. */
    dashboardError: String?,
    zone: ZoneId,
    onSelectSensor: (Long) -> Unit,
    onSelectRange: (String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard(title = "센서 선택") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.sensors, key = { it.sensorId }) { sensor ->
                    FilterChip(
                        selected = sensor.sensorId == state.selectedSensorId,
                        onClick = { onSelectSensor(sensor.sensorId) },
                        label = {
                            val prefix = sensor.houseName?.let { "$it " } ?: ""
                            Text("$prefix${sensor.name}", style = MaterialTheme.typography.labelMedium)
                        },
                    )
                }
            }
        }

        SectionCard(title = "조회 구간") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChartViewModel.RANGES.forEach { (key, label) ->
                    FilterChip(
                        selected = state.range == key,
                        onClick = { onSelectRange(key) },
                        label = { Text("최근 $label", style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        }

        val readings = state.readings
        val error = state.error?.takeIf { it != dashboardError }
        SectionCard(
            title = readings?.sensor?.name ?: "센서 데이터",
            subtitle = readings?.sensor?.let { meta ->
                listOfNotNull(meta.houseName, meta.unit.takeIf { it.isNotBlank() }).joinToString(" · ")
            },
        ) {
            error?.let { WarningBanner(it, error = true) }
            when {
                readings == null && error != null -> Unit
                readings == null && state.loading -> LoadingState()
                readings == null || readings.points.size < 2 -> EmptyState("표시할 데이터가 없습니다")
                else -> {
                    val points = readings.points.mapNotNull { point ->
                        val value = point.value ?: return@mapNotNull null
                        val time = Formats.parse(point.measuredAt) ?: return@mapNotNull null
                        ChartPoint(
                            timeMillis = time.toInstant().toEpochMilli(),
                            value = value.toFloat(),
                            label = Formats.hourMinute(point.measuredAt, zone),
                        )
                    }
                    SensorLineChart(
                        points = points,
                        modifier = Modifier.fillMaxWidth().height(220.dp),
                        lineColor = sensorColor(readings.sensor.sensorType),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        StatText("평균", readings.stats.avgValue, readings.sensor.unit)
                        StatText("최저", readings.stats.minValue, readings.sensor.unit)
                        StatText("최고", readings.stats.maxValue, readings.sensor.unit)
                        StatText("표본", readings.stats.samples, "건")
                    }
                }
            }
        }
    }
}

@Composable
private fun StatText(label: String, value: Number?, unit: String) {
    Column {
        Text(label, color = TextFaint, style = MaterialTheme.typography.labelSmall)
        Text(
            text = value?.let { "${it}${unit}" } ?: "-",
            color = TextDim,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
