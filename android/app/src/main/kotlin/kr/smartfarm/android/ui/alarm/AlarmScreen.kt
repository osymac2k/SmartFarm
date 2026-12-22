package kr.smartfarm.android.ui.alarm

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kr.smartfarm.android.ui.common.EmptyState
import kr.smartfarm.android.ui.common.SectionCard
import kr.smartfarm.android.ui.common.Tag
import kr.smartfarm.android.ui.theme.Accent
import kr.smartfarm.android.ui.theme.Blue
import kr.smartfarm.android.ui.theme.Elevated
import kr.smartfarm.android.ui.theme.Line
import kr.smartfarm.android.ui.theme.TextDim
import kr.smartfarm.android.ui.theme.TextFaint
import kr.smartfarm.android.ui.theme.levelColor
import kr.smartfarm.core.format.Formats
import kr.smartfarm.core.model.DashboardDto
import java.time.ZoneId

/** 알람 요약과 공지사항. */
@Composable
fun AlarmContent(
    data: DashboardDto,
    acknowledging: Boolean,
    onAcknowledgeAll: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val zone = Formats.zoneOf(data.site?.timezone)

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard(
                title = "알람 요약",
                subtitle = "미확인 ${data.status.unacknowledgedAlarms}건",
                action = {
                    TextButton(
                        onClick = onAcknowledgeAll,
                        enabled = !acknowledging && data.status.unacknowledgedAlarms > 0,
                    ) {
                        Text("일괄 확인", style = MaterialTheme.typography.labelMedium)
                    }
                },
            ) {
                if (data.alarms.isEmpty()) EmptyState("발생한 알람이 없습니다")
            }
        }

        items(data.alarms, key = { it.id }) { alarm ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Elevated, RoundedCornerShape(10.dp))
                    .border(1.dp, Line, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tag(alarm.levelLabel, levelColor(alarm.level))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = buildString {
                            append(alarm.sensorName)
                            alarm.value?.let { append(" %.1f%s".format(it, alarm.unit)) }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(alarm.message, color = TextFaint, style = MaterialTheme.typography.labelSmall)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        Formats.shortStamp(alarm.occurredAt, zone),
                        color = TextDim,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    if (alarm.acknowledged) {
                        Text("확인됨", color = Accent, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        item { NoticeCard(data, zone) }
    }
}

@Composable
private fun NoticeCard(data: DashboardDto, zone: ZoneId) {
    SectionCard(title = "공지사항") {
        if (data.notices.isEmpty()) {
            EmptyState("등록된 공지가 없습니다")
            return@SectionCard
        }
        data.notices.forEach { notice ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tag(notice.category, if (notice.category == "안내") Accent else Blue)
                    Text(notice.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(
                        Formats.date(notice.publishedAt, zone),
                        color = TextFaint,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                notice.body?.takeIf { it.isNotBlank() }?.let { body ->
                    Text(body, color = TextDim, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
