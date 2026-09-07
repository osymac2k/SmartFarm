package kr.smartfarm.android.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import kr.smartfarm.android.ui.common.SectionCard
import kr.smartfarm.android.ui.theme.TextDim
import kr.smartfarm.android.ui.theme.TextFaint
import kr.smartfarm.android.data.AppSettings

/** 설정 - 서버 주소, 사용자, 새로고침 주기. */
@Composable
fun SettingsContent(
    settings: AppSettings,
    testing: Boolean,
    onSave: (String, String, Int) -> Unit,
    onTestConnection: () -> Unit,
    onRunEngineTick: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var username by remember(settings.username) { mutableStateOf(settings.username) }
    var refreshSeconds by remember(settings.refreshSeconds) {
        mutableFloatStateOf(settings.refreshSeconds.toFloat())
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionCard(title = "서버 연결") {
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("서버 주소") },
                supportingText = {
                    Text(
                        "예) http://192.168.0.10:8000  ·  에뮬레이터는 http://10.0.2.2:8000",
                        style = MaterialTheme.typography.labelSmall,
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("사용자 아이디") },
                supportingText = {
                    Text("제어 이력에 남는 이름입니다.", style = MaterialTheme.typography.labelSmall)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )

            Column {
                Text(
                    "자동 새로고침 주기: ${refreshSeconds.toInt()}초",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = refreshSeconds,
                    onValueChange = { refreshSeconds = it },
                    valueRange = 5f..60f,
                    steps = 10,
                )
                Text(
                    "짧을수록 최신 상태를 빨리 보지만 배터리와 서버 부하가 늘어납니다.",
                    color = TextFaint,
                    style = MaterialTheme.typography.labelSmall,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { onSave(baseUrl, username, refreshSeconds.toInt()) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("저장")
                }
                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = !testing,
                    modifier = Modifier.weight(1f),
                ) {
                    if (testing) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    } else {
                        Text("연결 테스트")
                    }
                }
            }
        }

        SectionCard(title = "서버 제어 엔진") {
            Text(
                "센서 수집 → 알람 → 자동 제어 → 일정 제어를 서버에서 즉시 한 번 실행합니다.",
                color = TextDim,
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = onRunEngineTick, modifier = Modifier.fillMaxWidth()) {
                Text("엔진 즉시 실행")
            }
        }

        SectionCard(title = "앱 정보") {
            InfoRow("앱", "팜톡 관제 (Android)")
            InfoRow("연동 서버", "스마트팜 관제 시스템 REST API")
            InfoRow("데모 계정", "evk0402 / smartfarm")
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = TextFaint, style = MaterialTheme.typography.labelMedium)
        Text(value, color = TextDim, style = MaterialTheme.typography.bodySmall)
    }
}
