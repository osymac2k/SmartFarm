package kr.smartfarm.core.net

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.ExperimentalSerializationApi
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.logging.HttpLoggingInterceptor
import okio.BufferedSink
import retrofit2.Retrofit
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory

/** 요청을 보낼 서버 주소와, 그 서버에서 로그인해 받은 토큰(로그인 전이면 null). */
data class ServerConnection(val baseUrl: String, val token: String? = null)

/** 서버 주소가 잘못돼 요청을 보내지 않았다. [message] 는 사용자에게 그대로 보여준다. */
class InvalidBaseUrlException(override val message: String) : IOException(message)

/**
 * 요청 URL 의 호스트/포트를 [ServerConnection] 태그로 지정한 서버 주소로 바꾸고 그 서버의 로그인 토큰을 붙인다.
 *
 * 보내는 시점의 설정을 읽으면 대기하던 제어 요청이 그사이 바꾼 다른 농장으로 갈 수 있으므로,
 * 요청을 만들 때 대상을 정한다. 서버 주소가 바뀌어도 Retrofit/OkHttp 인스턴스를 다시 만들 필요가 없다.
 */
class ServerConnectionInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val connection = checkNotNull(request.tag(ServerConnection::class.java)) { "대상 서버가 없는 요청: ${request.url}" }
        connection.baseUrl.baseUrlError()?.let { throw InvalidBaseUrlException(it) }
        val target = connection.baseUrl.normalizedBaseUrl().toHttpUrl()

        val rewritten = request.url.newBuilder()
            .scheme(target.scheme)
            .host(target.host)
            .port(target.port)
            .build()
        val builder = request.newBuilder().url(rewritten)
        connection.token?.let { builder.header("Authorization", "Bearer $it") }
        request.body?.let { builder.method(request.method, OneShotBody(it)) }
        return chain.proceed(builder.build())
    }
}

/**
 * 한 번만 보내는 요청 본문.
 *
 * 서버 주소가 여러 개(IPv4 와 IPv6 등)면 OkHttp 는 응답을 받지 못한 요청을 다음 주소로 조용히 다시 보낸다.
 * 이미 실행된 제어가 한 번 더 전달되면 그사이 자동 제어가 닫은 장비를 다시 열 수 있다.
 */
private class OneShotBody(private val body: RequestBody) : RequestBody() {
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    override fun isOneShot() = true
}

/** "192.168.0.10:8000" 처럼 입력해도 동작하도록 보정한다. */
fun String.normalizedBaseUrl(): String {
    val trimmed = trim()
    val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        trimmed
    } else {
        "http://$trimmed"
    }
    return if (withScheme.endsWith("/")) withScheme else "$withScheme/"
}

/** 서버 주소로 쓸 수 없는 이유. 쓸 수 있으면 null. */
fun String.baseUrlError(): String? {
    if (isBlank()) return "서버 주소를 입력하세요."
    val url = normalizedBaseUrl().toHttpUrlOrNull()
        ?: return "서버 주소가 올바르지 않습니다. 예) http://192.168.0.10:8000"
    // 경로를 조용히 버리면 같은 호스트에 있는 다른 농장으로 요청이 갈 수 있다.
    if (url != url.resolve("/")) return "경로가 있는 서버 주소는 쓸 수 없습니다. 예) http://192.168.0.10:8000"
    return null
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
        enableLogging: Boolean = false,
        timeoutSeconds: Long = 10,
    ): SmartFarmApi {
        // 모든 요청의 호스트가 자리표시자로 같아서, 호스트별 제한(5건)을 두면 응답 없는 서버가
        // 다른 서버의 요청까지 막고 제어 요청이 한참 뒤에 나간다.
        val dispatcher = Dispatcher().apply { maxRequestsPerHost = maxRequests }
        val builder = OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .addInterceptor(ServerConnectionInterceptor())
            // 따라가면 POST 가 GET 으로 바뀌어 로그인과 제어만 실패하므로, 넘겨받은 주소를 사용자에게 알려준다.
            .followRedirects(false)
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .callTimeout(timeoutSeconds * 2, TimeUnit.SECONDS)

        if (enableLogging) {
            builder.addInterceptor(
                HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC }
            )
        }
        val client = builder.build()

        return Retrofit.Builder()
            // 실제 호스트는 인터셉터가 교체하므로 자리표시자다.
            .baseUrl(DEFAULT_BASE_URL)
            .callFactory { request -> (if (request.method == "GET") client else client.forCommand()).newCall(request) }
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(SmartFarmApi::class.java)
    }

    /**
     * 상태를 바꾸는 요청 하나를 보낼 클라이언트.
     *
     * 서버가 이미 닫은 연결로 보낸 요청은 실패하는데, 상태를 바꾸는 요청은 다시 보내지 않는다([OneShotBody]).
     * 그래서 조회하던 연결을 이어 쓰지 않고 요청마다 새로 연결한다. 남겨 두지 않는 연결은 본문을 다 읽자마자 닫히는데,
     * HTTP/2 는 그 뒤에 끝 표시가 따로 올 수 있어 받은 응답까지 실패로 처리하므로 HTTP/1.1 로 보낸다.
     */
    internal fun OkHttpClient.forCommand(): OkHttpClient = newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .build()
}
