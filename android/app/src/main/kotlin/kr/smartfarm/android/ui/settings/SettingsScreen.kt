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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import kr.smartfarm.android.ui.common.SectionCard
import kr.smartfarm.android.ui.theme.TextDim
import kr.smartfarm.android.ui.theme.TextFaint
import kr.smartfarm.android.data.AppSettings
import kr.smartfarm.core.net.normalizedBaseUrl
import kotlin.math.roundToInt

/** 설정 - 서버 주소, 로그인, 새로고침 주기. */
@Composable
fun SettingsContent(
    settings: AppSettings,
    testing: Boolean,
    loggingIn: Boolean,
    engineRunning: Boolean,
    onSave: (String, Int) -> Unit,
    onTestConnection: (String) -> Unit,
    onLogin: (String, String, String) -> Unit,
    onLogout: () -> Unit,
    onRunEngineTick: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    // 저장하기 전에 다른 탭을 보고 와도 입력한 내용을 남겨 둔다.
    var baseUrl by rememberSaveable(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var username by rememberSaveable(settings.username) { mutableStateOf(settings.username) }
    // 비밀번호는 어디에도 남기지 않고, 로그인하거나 로그아웃하면 비운다.
    var password by remember(settings.token) { mutableStateOf("") }
    var refreshSeconds by rememberSaveable(settings.refreshSeconds) {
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

            // 다른 주소를 입력하면 그 서버에 새로 로그인할 수 있게 한다.
            if (settings.token != null && baseUrl.normalizedBaseUrl() == settings.baseUrl) {
                LoggedInRow(settings.username, onLogout)
            } else {
                LoginForm(
                    username = username,
                    onUsername = { username = it },
                    password = password,
                    onPassword = { password = it },
                    loggingIn = loggingIn,
                    onLogin = { onLogin(baseUrl, username, password) },
                )
            }

            Column {
                Text(
                    "자동 새로고침 주기: ${refreshSeconds.roundToInt()}초",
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
                    onClick = { onSave(baseUrl, refreshSeconds.roundToInt()) },
                    enabled = !loggingIn,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("저장")
                }
                OutlinedButton(
                    onClick = { onTestConnection(baseUrl) },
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
                "센서 수집 → 알람 → 자동 제어 → 일정 제어를 저장된 서버(${settings.baseUrl})에서 즉시 한 번 실행합니다.",
                color = TextDim,
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = onRunEngineTick, enabled = !engineRunning, modifier = Modifier.fillMaxWidth()) {
                if (engineRunning) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                } else {
                    Text("엔진 즉시 실행")
                }
            }
        }

        SectionCard(title = "앱 정보") {
            InfoRow("앱", "팜톡 관제 (Android)")
            InfoRow("연동 서버", "스마트팜 관제 시스템 REST API")
        }
    }
}

@Composable
private fun LoginForm(
    username: String,
    onUsername: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    loggingIn: Boolean,
    onLogin: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val canLogin = !loggingIn && username.isNotBlank() && password.isNotEmpty()
    val submit = {
        focusManager.clearFocus() // 키보드가 결과 안내를 가리지 않게 닫는다.
        onLogin()
    }

    OutlinedTextField(
        value = username,
        onValueChange = onUsername,
        label = { Text("아이디") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Next,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = password,
        onValueChange = onPassword,
        label = { Text("비밀번호") },
        supportingText = {
            Text("장비를 제어하려면 로그인하세요. 조회는 로그인 없이 됩니다.", style = MaterialTheme.typography.labelSmall)
        },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (canLogin) submit() }),
        modifier = Modifier.fillMaxWidth(),
    )
    Button(onClick = submit, enabled = canLogin, modifier = Modifier.fillMaxWidth()) {
        if (loggingIn) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        } else {
            Text("로그인")
        }
    }
}

@Composable
private fun LoggedInRow(username: String, onLogout: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 아이디가 길어도 로그아웃 버튼이 찌그러지지 않게 한다.
        Column(Modifier.weight(1f)) {
            Text("$username 로그인됨", style = MaterialTheme.typography.titleSmall)
            Text(
                "이 아이디로 제어 이력이 남습니다.",
                color = TextFaint,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        OutlinedButton(onClick = onLogout) { Text("로그아웃") }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = TextFaint, style = MaterialTheme.typography.labelMedium)
        Text(value, color = TextDim, style = MaterialTheme.typography.bodySmall)
    }
}
