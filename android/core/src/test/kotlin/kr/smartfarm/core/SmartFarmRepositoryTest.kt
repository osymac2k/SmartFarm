package kr.smartfarm.core

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kr.smartfarm.core.net.ApiClient
import kr.smartfarm.core.net.BaseUrlProvider
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

/** MockWebServer 로 실제 HTTP 요청/응답 경로까지 확인한다. */
class SmartFarmRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var repository: SmartFarmRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val provider = BaseUrlProvider { server.url("/").toString() }
        repository = SmartFarmRepository(ApiClient.create(provider))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun enqueue(body: String, code: Int = 200) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        )
    }

    @Test
    fun `대시보드를 조회한다`() = runTest {
        enqueue("""{"site":{"name":"다온정보기술 사무실"},"summary":{"sensors":8}}""")

        val result = repository.dashboard("evk0402")

        assertTrue(result.isSuccess)
        assertEquals("다온정보기술 사무실", result.getOrThrow().site?.name)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/dashboard?username=evk0402", request.path)
    }

    @Test
    fun `장비를 토글한다`() = runTest {
        enqueue("""{"device_id":4,"device_name":"선풍기","next_state":"open","next_state_label":"열림","changed":true}""")

        val result = repository.toggleDevice(4, "evk0402")

        assertEquals("열림", result.getOrThrow().nextStateLabel)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/devices/4/toggle?actor=evk0402", request.path)
    }

    @Test
    fun `자동 제어 사용여부를 변경한다`() = runTest {
        enqueue("""{"id":1,"enabled":false}""")

        val result = repository.setAutomationEnabled(1, false)

        assertEquals(false, result.getOrThrow())
        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("/api/automations/1/enabled", request.path)
        assertEquals("""{"enabled":false}""", request.body.readUtf8())
    }

    @Test
    fun `서버 오류 메시지를 그대로 보여준다`() = runTest {
        enqueue("""{"detail":"조명 은(는) 열림/닫힘 제어만 지원합니다."}""", code = 400)

        val result = repository.controlDevice(1, "on", "evk0402")

        assertTrue(result.isFailure)
        val error = result.exceptionOrNull() as ApiException
        assertEquals(400, error.statusCode)
        assertEquals("조명 은(는) 열림/닫힘 제어만 지원합니다.", error.message)
    }

    @Test
    fun `서버가 죽어 있으면 연결 오류로 알려준다`() = runTest {
        server.shutdown()

        val result = repository.health()

        assertTrue(result.isFailure)
        assertTrue((result.exceptionOrNull() as ApiException).message.contains("연결할 수 없습니다"))
    }

    @Test
    fun `알람을 일괄 확인한다`() = runTest {
        enqueue("""{"acknowledged":12}""")

        assertEquals(12, repository.acknowledgeAllAlarms().getOrThrow().acknowledged)
        assertEquals("/api/alarms/ack-all", server.takeRequest().path)
    }
}
