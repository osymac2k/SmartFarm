package kr.smartfarm.core

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kr.smartfarm.core.model.DashboardDto
import kr.smartfarm.core.model.ReadingsDto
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
}
