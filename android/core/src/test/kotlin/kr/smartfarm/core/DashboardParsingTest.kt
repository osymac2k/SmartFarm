package kr.smartfarm.core

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kr.smartfarm.core.model.AutomationDto
import kr.smartfarm.core.model.DashboardDto
import kr.smartfarm.core.model.DeviceDto
import kr.smartfarm.core.model.EngineTickDto
import kr.smartfarm.core.model.ReadingsDto
import kr.smartfarm.core.model.ScheduleDto
import kr.smartfarm.core.net.ApiClient
import org.junit.Test

/** 실제 서버 응답(고정 샘플)이 모델로 그대로 파싱되는지 확인한다. */
class DashboardParsingTest {

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader.getResourceAsStream(name)) { "샘플 없음: $name" }
            .bufferedReader()
            .use { it.readText() }

    @Test
    fun `대시보드 응답을 파싱한다`() {
        val dashboard = ApiClient.json.decodeFromString(DashboardDto.serializer(), fixture("dashboard.json"))

        assertEquals("다온정보기술 사무실", dashboard.site?.name)
        assertEquals("Asia/Seoul", dashboard.site?.timezone)
        assertEquals("evk0402", dashboard.user?.username)
        assertEquals(8, dashboard.summary.sensors)
        assertEquals(7, dashboard.summary.automations)
        assertEquals(19, dashboard.summary.schedules)
        assertEquals(4, dashboard.quickControls.size)
        assertEquals(listOf("외부온도", "외부습도", "감우"), dashboard.sensors.external.map { it.name })
        assertEquals("1동", dashboard.sensors.internal.first().houseName)
        assertEquals("감우 = 비안옴 | 온도1 > 30", dashboard.automations.first().conditionText)
        assertEquals("매일 10:55", dashboard.schedules.first().scheduleLabel)
        assertTrue(dashboard.status.label.isNotBlank())
    }

    @Test
    fun `센서 시계열 응답을 파싱한다`() {
        val readings = ApiClient.json.decodeFromString(ReadingsDto.serializer(), fixture("readings.json"))

        assertEquals("외부온도", readings.sensor.name)
        assertEquals("6h", readings.range)
        assertTrue(readings.points.isNotEmpty())
        assertTrue(readings.points.all { it.measuredAt.isNotBlank() })
    }

    @Test
    fun `모르는 필드가 있어도 파싱에 실패하지 않는다`() {
        val json = """{"site":{"name":"테스트 농장"},"unknown_field":123,"summary":{"sensors":3}}"""

        val dashboard = ApiClient.json.decodeFromString(DashboardDto.serializer(), json)

        assertEquals("테스트 농장", dashboard.site?.name)
        assertEquals(3, dashboard.summary.sensors)
        assertTrue(dashboard.alarms.isEmpty())
    }

    @Test
    fun `사용자 권한과 끊긴 센서를 파싱하고 이전 서버 응답이면 비워 둔다`() {
        val json = """{"user":{"username":"evk0402","display_name":"관리자","role":"admin"},""" +
            """"status":{"state":"stale","label":"수신지연","stale_sensors":["온도1","감우"]}}"""

        val dashboard = ApiClient.json.decodeFromString(DashboardDto.serializer(), json)
        val older = ApiClient.json.decodeFromString(DashboardDto.serializer(), """{"user":null,"status":{"state":"normal"}}""")

        assertEquals("admin", dashboard.user?.role)
        assertEquals(listOf("온도1", "감우"), dashboard.status.staleSensors)
        assertNull(older.user)
        assertTrue(older.status.staleSensors.isEmpty())
    }

    @Test
    fun `장비 전환은 화면에 보이는 상태의 반대 동작이다`() {
        assertEquals("close", DeviceDto(controlKind = "openclose", state = "open", active = true).oppositeAction)
        assertEquals("open", DeviceDto(controlKind = "openclose", state = "closed").oppositeAction)
        assertEquals("off", DeviceDto(controlKind = "onoff", state = "on", active = true).oppositeAction)
        assertEquals("on", DeviceDto(controlKind = "onoff", state = "off").oppositeAction)
    }

    @Test
    fun `이름이 같은 장비와 규칙과 일정도 안내에서는 구분된다`() {
        val dashboard = ApiClient.json.decodeFromString(DashboardDto.serializer(), fixture("dashboard.json"))
        val names = dashboard.devices.map { it.fullName } +
            dashboard.automations.map { it.fullName } +
            dashboard.schedules.map { it.fullName }

        assertEquals("1동 조명", dashboard.devices.first().fullName)
        assertEquals("1동 조명 자동 제어(감우 = 비안옴 | 온도1 > 30)", dashboard.automations.first().fullName)
        assertEquals("1동 조명 일정 제어(매일 10:55)", dashboard.schedules.first().fullName)
        assertEquals(names, names.distinct())
    }

    @Test
    fun `이름과 조건이 같은 규칙과 일정은 장비 이름으로 구분된다`() {
        val rule = AutomationDto(name = "비 오면 닫기", houseName = "1동", conditionText = "감우 = 비내림")
        val schedule = ScheduleDto(name = "저녁 닫기", houseName = "1동", scheduleLabel = "매일 19:10")

        assertEquals("1동 천창 비 오면 닫기 자동 제어(감우 = 비내림)", rule.copy(deviceName = "천창").fullName)
        assertEquals("1동 측창 비 오면 닫기 자동 제어(감우 = 비내림)", rule.copy(deviceName = "측창").fullName)
        assertEquals("1동 천창 저녁 닫기 일정 제어(매일 19:10)", schedule.copy(deviceName = "천창").fullName)
        assertEquals("1동 측창 저녁 닫기 일정 제어(매일 19:10)", schedule.copy(deviceName = "측창").fullName)
    }

    @Test
    fun `엔진 실행 결과에서 실행하지 못한 항목을 구분한다`() {
        val json = """{"automation":[{"rule_name":"규칙1"},{"rule_name":"규칙2","error":"비활성 장비입니다"}],""" +
            """"schedule":[{"schedule_id":3,"schedule_name":"일정1","changed":false,"error":"실행하지 않았습니다"},""" +
            """{"schedule_id":null,"schedule_name":"삭제된 일정","is_end":true,"changed":true}]}"""

        val tick = ApiClient.json.decodeFromString(EngineTickDto.serializer(), json)

        assertEquals(listOf(null, "비활성 장비입니다"), tick.automation.map { it.error })
        assertEquals(listOf("실행하지 않았습니다", null), tick.schedule.map { it.error })
        assertEquals("삭제된 일정", tick.schedule.last().scheduleName)
    }
}
