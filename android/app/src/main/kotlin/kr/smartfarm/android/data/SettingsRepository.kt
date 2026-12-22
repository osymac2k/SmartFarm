package kr.smartfarm.android.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kr.smartfarm.core.net.DEFAULT_BASE_URL
import kr.smartfarm.core.net.ServerConnection
import kr.smartfarm.core.net.normalizedBaseUrl

/** 앱 설정. */
data class AppSettings(
    val baseUrl: String = DEFAULT_BASE_URL,
    /** 마지막으로 로그인한 아이디. */
    val username: String = "",
    val refreshSeconds: Int = 10,
    /** [baseUrl] 서버의 로그인 토큰. 로그인하지 않았으면 null. */
    val token: String? = null,
) {
    val connection: ServerConnection get() = ServerConnection(baseUrl, token)
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "smartfarm_settings")

/** 서버 주소·아이디·새로고침 주기와 로그인 토큰을 저장한다. 비밀번호는 저장하지 않는다. */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val BASE_URL = stringPreferencesKey("base_url")
        val USERNAME = stringPreferencesKey("username")
        val REFRESH_SECONDS = intPreferencesKey("refresh_seconds")
        val TOKEN = stringPreferencesKey("token")
        val TOKEN_BASE_URL = stringPreferencesKey("token_base_url")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { preferences ->
        val baseUrl = (preferences[Keys.BASE_URL] ?: DEFAULT_BASE_URL).normalizedBaseUrl()
        AppSettings(
            baseUrl = baseUrl,
            username = preferences[Keys.USERNAME].orEmpty(),
            refreshSeconds = preferences[Keys.REFRESH_SECONDS] ?: 10,
            // 다른 서버에서 받은 토큰은 쓰지 않는다.
            token = preferences[Keys.TOKEN].takeIf { preferences[Keys.TOKEN_BASE_URL] == baseUrl },
        )
    }

    suspend fun update(baseUrl: String, refreshSeconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[Keys.BASE_URL] = baseUrl.normalizedBaseUrl()
            preferences[Keys.REFRESH_SECONDS] = refreshSeconds.coerceIn(5, 120)
        }
    }

    /** 로그인한 서버를 현재 서버로 바꾸면서 토큰을 함께 저장한다. */
    suspend fun saveLogin(baseUrl: String, username: String, token: String) {
        context.dataStore.edit { preferences ->
            preferences[Keys.BASE_URL] = baseUrl.normalizedBaseUrl()
            preferences[Keys.USERNAME] = username
            preferences[Keys.TOKEN] = token
            preferences[Keys.TOKEN_BASE_URL] = baseUrl.normalizedBaseUrl()
        }
    }

    /** [token] 을 지운다. 그 사이 새로 로그인해 토큰이 바뀌었으면 그대로 둔다. */
    suspend fun clearToken(token: String) {
        context.dataStore.edit { preferences ->
            if (preferences[Keys.TOKEN] == token) {
                preferences.remove(Keys.TOKEN)
                preferences.remove(Keys.TOKEN_BASE_URL)
            }
        }
    }
}
