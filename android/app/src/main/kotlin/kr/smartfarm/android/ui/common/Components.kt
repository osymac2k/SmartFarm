package kr.smartfarm.android.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kr.smartfarm.android.ui.theme.Amber
import kr.smartfarm.android.ui.theme.CardSurface
import kr.smartfarm.android.ui.theme.Line
import kr.smartfarm.android.ui.theme.Red
import kr.smartfarm.android.ui.theme.TextDim
import kr.smartfarm.android.ui.theme.TextFaint

/** 카드 한 장(제목 + 내용). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    action: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CardSurface, RoundedCornerShape(12.dp))
            .border(1.dp, Line, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // 장비 이름이 길면 온실 이름을 다음 줄로 내린다.
            FlowRow(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = TextFaint,
                        modifier = Modifier.align(Alignment.Bottom),
                    )
                }
            }
            action?.invoke()
        }
        content()
    }
}

/** 상태 배지(정상/수신지연 등). */
@Composable
fun StatusPill(label: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
            .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).background(color, RoundedCornerShape(999.dp)))
        Text(label, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** 작은 태그(공지 분류, 알람 등급, 제어 주체). */
@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = TextFaint, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun LoadingState(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(strokeWidth = 2.dp)
    }
}

/** 조회 실패/지연 안내 줄. */
@Composable
fun WarningBanner(message: String, modifier: Modifier = Modifier, error: Boolean = false) {
    val color = if (error) Red else Amber
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.10f), RoundedCornerShape(10.dp))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
            imageVector = Icons.Rounded.NotificationsActive,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(16.dp),
        )
        Text(message, color = TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

/** 센서 유형 아이콘(웹 화면과 같은 의미). */
fun sensorIcon(sensorType: String): ImageVector = when (sensorType) {
    "temperature", "soil_temperature" -> Icons.Rounded.Thermostat
    "humidity", "soil_moisture" -> Icons.Rounded.WaterDrop
    "rain" -> Icons.Rounded.Grain
    "ec", "ph" -> Icons.Rounded.Science
    "wind_speed", "co2" -> Icons.Rounded.Air
    "wind_direction" -> Icons.Rounded.Explore
    "solar" -> Icons.Rounded.WbSunny
    else -> Icons.Rounded.Sensors
}

/** 장비 유형 아이콘. */
fun deviceIcon(deviceType: String): ImageVector = when (deviceType) {
    "light" -> Icons.Rounded.Lightbulb
    "fan" -> Icons.Rounded.Air
    "alarm" -> Icons.Rounded.NotificationsActive
    "pc" -> Icons.Rounded.Tv
    else -> Icons.Rounded.PowerSettingsNew
}

/** 기상 상태 아이콘. */
fun weatherIcon(condition: String?): ImageVector = when (condition) {
    "비", "눈" -> Icons.Rounded.Grain
    "흐림", "구름많음" -> Icons.Rounded.Cloud
    else -> Icons.Rounded.WbSunny
}
