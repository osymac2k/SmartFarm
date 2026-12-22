package kr.smartfarm.core

import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kr.smartfarm.core.net.ApiClient
import kr.smartfarm.core.net.ServerConnection
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test

/** MockWebServer 로 실제 HTTP 요청/응답 경로까지 확인한다. */
class SmartFarmRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var repository: SmartFarmRepository

    private lateinit var farm: ServerConnection

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        farm = ServerConnection(server.url("/").toString())
        repository = SmartFarmRepository(ApiClient.create())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun enqueue(body: String, code: Int = 200, to: MockWebServer = server) {
        to.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        )
    }

    @Test
    fun `대시보드를 조회한다`() = runTest {
        enqueue("""{"site":{"name":"다온정보기술 사무실"},"summary":{"sensors":8}}""")

        val result = repository.dashboard(farm)

        assertTrue(result.isSuccess)
        assertEquals("다온정보기술 사무실", result.getOrThrow().site?.name)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/dashboard", request.path)
    }

    @Test
    fun `상태를 바꾸는 요청은 https 서버에도 HTTP 1_1 로 보낸다`() {
        val client = with(ApiClient) { OkHttpClient().forCommand() }

        assertEquals(listOf(Protocol.HTTP_1_1), client.protocols)
    }

    @Test
    fun `동작을 지정해 장비를 제어한다`() = runTest {
        enqueue("""{"device_id":4,"device_name":"선풍기","next_state":"open","next_state_label":"열림","changed":true}""")

        val result = repository.controlDevice(farm, 4, "open")

        assertEquals("열림", result.getOrThrow().nextStateLabel)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/devices/4/control", request.path)
        assertEquals("""{"action":"open"}""", request.body.readUtf8())
    }

    @Test
    fun `자동 제어 사용여부를 변경한다`() = runTest {
        enqueue("""{"id":1,"enabled":false}""")

        val result = repository.setAutomationEnabled(farm, 1, false)

        assertEquals(false, result.getOrThrow())
        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("/api/automations/1/enabled", request.path)
        assertEquals("""{"enabled":false}""", request.body.readUtf8())
    }

    @Test
    fun `서버 오류 메시지를 그대로 보여준다`() = runTest {
        enqueue("""{"detail":"조명 은(는) 열림/닫힘 제어만 지원합니다."}""", code = 400)

        val result = repository.controlDevice(farm, 1, "on")

        assertTrue(result.isFailure)
        val error = result.exceptionOrNull() as ApiException
        assertEquals(400, error.statusCode)
        assertEquals("조명 은(는) 열림/닫힘 제어만 지원합니다.", error.message)
    }

    @Test
    fun `서버가 죽어 있으면 연결 오류로 알려준다`() = runTest {
        server.shutdown()

        val result = repository.health(farm.baseUrl)

        assertTrue(result.isFailure)
        assertTrue((result.exceptionOrNull() as ApiException).message.contains("연결할 수 없습니다"))
    }

    /** 상태를 바꾸는 모든 요청. */
    private val commands = listOf<suspend () -> Result<*>>(
        { repository.controlDevice(farm, 1, "open") },
        { repository.setAutomationEnabled(farm, 1, true) },
        { repository.setScheduleEnabled(farm, 1, true) },
        { repository.acknowledgeAllAlarms(farm) },
        { repository.engineTick(farm) },
        { repository.login(farm.baseUrl, "evk0402", "secret") },
        { repository.logout(farm) },
    )

    @Test
    fun `조회한 뒤 서버가 연결을 닫았어도 상태를 바꾸는 요청은 한 번에 전달된다`() = runTest {
        commands.forEach { command ->
            // 서버는 쉬는 연결을 몇 초 뒤에 닫는다. 기다리지 않도록 조회에 답하자마자 닫는다.
            server.enqueue(MockResponse().setBody("{}").setSocketPolicy(SocketPolicy.DISCONNECT_AT_END))
            assertTrue(repository.dashboard(farm).isSuccess)
            enqueue("""{"token":"token-a"}""")
            val before = server.requestCount

            command().getOrThrow()
            assertEquals(before + 1, server.requestCount)
        }
    }

    @Test
    fun `응답을 받지 못한 요청을 저절로 다시 보내지 않는다`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        // 서버 주소가 여러 개(IPv4 와 IPv6 등)일 때처럼 접속할 경로가 더 있으면 OkHttp 는 다음 경로로 다시 보내려 한다.
        val systemProxies = ProxySelector.getDefault()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI) = listOf(Proxy.NO_PROXY, Proxy.NO_PROXY)
            override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) = Unit
        })
        try {
            repository = SmartFarmRepository(ApiClient.create())
            commands.forEach { command ->
                val before = server.requestCount

                assertTrue(command().isFailure)
                assertEquals(before + 1, server.requestCount)
            }
        } finally {
            ProxySelector.setDefault(systemProxies)
        }
    }

    @Test
    fun `알람을 일괄 확인한다`() = runTest {
        enqueue("""{"acknowledged":12}""")

        assertEquals(12, repository.acknowledgeAllAlarms(farm).getOrThrow().acknowledged)
        assertEquals("/api/alarms/ack-all", server.takeRequest().path)
    }

    @Test
    fun `로그인했으면 모든 요청에 토큰을 보낸다`() = runTest {
        val session = farm.copy(token = "token-a")
        enqueue("{}")
        enqueue("{}")

        repository.dashboard(session)
        repository.controlDevice(session, 4, "open")

        assertEquals("Bearer token-a", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer token-a", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `로그인하지 않았으면 토큰을 보내지 않는다`() = runTest {
        enqueue("{}")

        repository.controlDevice(farm, 4, "open")

        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `요청마다 지정한 서버로 그 서버의 토큰만 보낸다`() = runTest {
        val other = MockWebServer().apply { start() }
        try {
            val otherFarm = ServerConnection(other.url("/").toString(), token = "token-b")
            repeat(3) { enqueue("{}", to = other) }
            enqueue("{}")

            repository.health(otherFarm.baseUrl)
            repository.login(otherFarm.baseUrl, "evk0402", "secret")
            repository.controlDevice(otherFarm, 4, "open")
            repository.controlDevice(farm.copy(token = "token-a"), 4, "close")

            assertNull(other.takeRequest().getHeader("Authorization"))
            assertNull(other.takeRequest().getHeader("Authorization"))
            assertEquals("Bearer token-b", other.takeRequest().getHeader("Authorization"))
            assertEquals("Bearer token-a", server.takeRequest().getHeader("Authorization"))
            assertEquals(1, server.requestCount)
        } finally {
            other.shutdown()
        }
    }

    @Test
    fun `서버 주소가 잘못되면 요청하지 않고 이유를 알려준다`() = runTest {
        val malformed = repository.controlDevice(ServerConnection("http://", token = "token-a"), 4, "open")
        val withPath = repository.controlDevice(farm.copy(baseUrl = farm.baseUrl + "farm-b"), 4, "open")
        val blank = repository.login("", "evk0402", "secret")

        assertTrue((malformed.exceptionOrNull() as ApiException).message.contains("올바르지 않습니다"))
        assertTrue((withPath.exceptionOrNull() as ApiException).message.contains("경로가 있는 서버 주소"))
        assertEquals("서버 주소를 입력하세요.", blank.exceptionOrNull()?.message)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `https 로 넘기는 서버는 따라가지 않고 입력할 주소를 알려준다`() = runTest {
        val https = "https://${server.hostName}/"
        repeat(2) { server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", https + "api/moved")) }

        val login = repository.login(farm.baseUrl, "evk0402", "secret").exceptionOrNull() as ApiException
        val health = repository.health(farm.baseUrl).exceptionOrNull() as ApiException

        assertEquals("이 서버는 https 로만 접속할 수 있습니다. 서버 주소에 $https 를 입력하세요.", login.message)
        assertEquals(login.message, health.message)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `다른 서버로 넘기면 그 주소를 권하지 않는다`() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://portal.example.com/login"))

        val error = repository.dashboard(farm).exceptionOrNull() as ApiException

        assertEquals("서버가 다른 주소(https://portal.example.com/)로 넘깁니다. 서버 주소를 확인하세요.", error.message)
    }

    @Test
    fun `센서 값을 받고 있는 관제 서버만 연결 성공이다`() = runTest {
        enqueue("""{"ok":true,"server_time":"2026-12-22T00:00:00Z","state":"normal","label":"정상"}""")
        assertEquals("정상", repository.health(farm.baseUrl).getOrThrow().label)

        enqueue("""{"ok":false,"server_time":"2026-12-22T00:00:00Z","state":"unknown","label":"데이터없음"}""")
        val noData = repository.health(farm.baseUrl).exceptionOrNull() as ApiException
        assertTrue(noData.message.contains("센서 값이 없습니다"))

        listOf("{}", """{"ok":true}""", "[]", "<html></html>").forEach { body ->
            enqueue(body)
            val error = repository.health(farm.baseUrl).exceptionOrNull() as ApiException
            assertTrue(error.message.contains("스마트팜 관제 서버의 응답이 아닙니다"), body)
        }
    }

    @Test
    fun `로그인하면 토큰을 받는다`() = runTest {
        enqueue(
            """{"token":"token-a","expires_at":"2026-09-13T07:00:00Z",""" +
                """"username":"evk0402","display_name":"관리자","role":"admin"}"""
        )

        val session = repository.login(farm.baseUrl, "evk0402", "secret").getOrThrow()

        assertEquals("token-a", session.token)
        assertEquals("evk0402", session.username)
        assertEquals("관리자", session.displayName)
        assertEquals("admin", session.role)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/login", request.path)
        assertEquals("""{"username":"evk0402","password":"secret"}""", request.body.readUtf8())
    }

    @Test
    fun `토큰을 주지 않는 이전 서버에는 로그인할 수 없다`() = runTest {
        enqueue("""{"username":"evk0402","display_name":"관리자","role":"admin"}""")

        val error = repository.login(farm.baseUrl, "evk0402", "secret").exceptionOrNull() as ApiException

        assertTrue(error.message.contains("로그인을 지원하지 않습니다"))
    }

    @Test
    fun `로그아웃은 지정한 서버와 토큰으로 요청한다`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))

        assertTrue(repository.logout(farm.copy(token = "token-a")).isSuccess)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/logout", request.path)
        assertEquals("Bearer token-a", request.getHeader("Authorization"))
    }

    @Test
    fun `로그인이 필요하다는 서버 메시지를 전달한다`() = runTest {
        enqueue("""{"detail":"로그인이 필요합니다."}""", code = 401)

        val error = repository.controlDevice(farm, 4, "open").exceptionOrNull() as ApiException

        assertEquals(401, error.statusCode)
        assertEquals("로그인이 필요합니다.", error.message)
    }

    @Test
    fun `취소된 요청은 오류로 바꾸지 않는다`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        var result: Result<*>? = null

        val job = launch(Dispatchers.IO) { result = repository.controlDevice(farm, 4, "open") }
        server.takeRequest()
        job.cancelAndJoin()

        assertNull(result)
    }
}
