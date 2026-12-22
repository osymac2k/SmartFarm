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

/** 앱 설정. */
data class AppSettings(
    val baseUrl: String = DEFAULT_BASE_URL,
    val username: String = "evk0402",
    val refreshSeconds: Int = 10,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "smartfarm_settings")

/** 서버 주소·사용자·새로고침 주기를 저장한다. */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val BASE_URL = stringPreferencesKey("base_url")
        val USERNAME = stringPreferencesKey("username")
        val REFRESH_SECONDS = intPreferencesKey("refresh_seconds")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { preferences ->
        AppSettings(
            baseUrl = preferences[Keys.BASE_URL] ?: DEFAULT_BASE_URL,
            username = preferences[Keys.USERNAME] ?: "evk0402",
            refreshSeconds = preferences[Keys.REFRESH_SECONDS] ?: 10,
        )
    }

    suspend fun update(baseUrl: String, username: String, refreshSeconds: Int) {
        context.dataStore.edit { preferences ->
            preferences[Keys.BASE_URL] = baseUrl.trim()
            preferences[Keys.USERNAME] = username.trim()
            preferences[Keys.REFRESH_SECONDS] = refreshSeconds.coerceIn(5, 120)
        }
    }
}
