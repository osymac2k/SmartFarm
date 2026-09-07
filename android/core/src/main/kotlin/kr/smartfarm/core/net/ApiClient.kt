package kr.smartfarm.core.net

import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.ExperimentalSerializationApi
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory

/** 앱 설정에서 바뀌는 서버 주소를 알려준다. */
fun interface BaseUrlProvider {
    fun baseUrl(): String
}

/**
 * 요청 URL 의 호스트/포트를 현재 설정된 서버 주소로 바꾼다.
 *
 * 서버 주소가 바뀌어도 Retrofit/OkHttp 인스턴스를 다시 만들 필요가 없다.
 */
class DynamicBaseUrlInterceptor(private val provider: BaseUrlProvider) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val target = provider.baseUrl().normalizedBaseUrl().toHttpUrlOrNull()
            ?: return chain.proceed(request)

        val rewritten = request.url.newBuilder()
            .scheme(target.scheme)
            .host(target.host)
            .port(target.port)
            .build()
        return chain.proceed(request.newBuilder().url(rewritten).build())
    }
}

/** "192.168.0.10:8000" 처럼 입력해도 동작하도록 보정한다. */
fun String.normalizedBaseUrl(): String {
    val trimmed = trim().ifEmpty { DEFAULT_BASE_URL }
    val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        trimmed
    } else {
        "http://$trimmed"
    }
    return if (withScheme.endsWith("/")) withScheme else "$withScheme/"
}

/** 안드로이드 에뮬레이터에서 개발 PC 의 서버를 가리키는 기본 주소. */
const val DEFAULT_BASE_URL: String = "http://10.0.2.2:8000/"

object ApiClient {

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun create(
        provider: BaseUrlProvider,
        enableLogging: Boolean = false,
        timeoutSeconds: Long = 10,
    ): SmartFarmApi {
        val builder = OkHttpClient.Builder()
            .addInterceptor(DynamicBaseUrlInterceptor(provider))
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .callTimeout(timeoutSeconds * 2, TimeUnit.SECONDS)

        if (enableLogging) {
            builder.addInterceptor(
                HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC }
            )
        }

        return Retrofit.Builder()
            // 실제 호스트는 인터셉터가 교체하므로 자리표시자다.
            .baseUrl(DEFAULT_BASE_URL)
            .client(builder.build())
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(SmartFarmApi::class.java)
    }
}
