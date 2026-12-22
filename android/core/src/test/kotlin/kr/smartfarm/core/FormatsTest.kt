package kr.smartfarm.core

import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kr.smartfarm.core.format.Formats
import kr.smartfarm.core.net.DEFAULT_BASE_URL
import kr.smartfarm.core.net.baseUrlError
import kr.smartfarm.core.net.normalizedBaseUrl
import org.junit.Test

class FormatsTest {

    private val seoul = ZoneId.of("Asia/Seoul")

    @Test
    fun `UTC 시각을 사업장 표준시로 표시한다`() {
        assertEquals("09-07 01:25", Formats.shortStamp("2026-09-06T16:25:00Z", seoul))
        assertEquals("01:25", Formats.hourMinute("2026-09-06T16:25:00Z", seoul))
        assertEquals("2026-09-07", Formats.date("2026-09-06T16:25:00Z", seoul))
    }

    @Test
    fun `값이 없으면 대시로 표시한다`() {
        assertEquals("-", Formats.shortStamp(null, seoul))
        assertEquals("-", Formats.clock("깨진값", seoul))
        assertNull(Formats.parse(""))
    }

    @Test
    fun `공지 날짜처럼 날짜만 있어도 파싱한다`() {
        assertEquals("2026-08-04", Formats.date("2026-08-04T00:00:00Z", seoul))
    }

    @Test
    fun `센서 값 표기`() {
        assertEquals("27.4°C", Formats.sensorValue("27.4°C", 27.42, "°C"))
        assertEquals("27.4°C", Formats.sensorValue(null, 27.42, "°C"))
        assertEquals("1.82dS/m", Formats.sensorValue(null, 1.82, "dS/m", decimals = 2))
        assertEquals("-", Formats.sensorValue(null, null, "°C"))
    }

    @Test
    fun `상태와 동작 구분`() {
        assertTrue(Formats.isActiveState("open"))
        assertTrue(Formats.isActiveState("on"))
        assertFalse(Formats.isActiveState("closed"))
        assertEquals("open", Formats.actionKind("on"))
        assertEquals("close", Formats.actionKind("off"))
        assertEquals("stop", Formats.actionKind("stop"))
    }

    @Test
    fun `서버 주소를 보정한다`() {
        assertEquals("http://192.168.0.10:8000/", "192.168.0.10:8000".normalizedBaseUrl())
        assertEquals("http://10.0.2.2:8000/", "http://10.0.2.2:8000/".normalizedBaseUrl())
        assertEquals("https://farm.example.com/", "https://farm.example.com".normalizedBaseUrl())
    }

    @Test
    fun `호스트와 포트로 된 서버 주소만 쓸 수 있다`() {
        listOf("192.168.0.10:8000", "https://farm.example.com/", " http://10.0.2.2:8000 ").forEach {
            assertNull(it.baseUrlError(), it)
        }
        listOf("https://host.example.com/farm-b", "host:8000/farm-b/", "host:8000/?site=2").forEach {
            assertTrue(it.baseUrlError().orEmpty().contains("경로가 있는 서버 주소"), it)
        }
        listOf("http://", "농장 서버", "host:80000").forEach {
            assertTrue(it.baseUrlError().orEmpty().contains("올바르지 않습니다"), it)
        }
    }

    @Test
    fun `빈 서버 주소를 기본 주소로 바꾸지 않는다`() {
        listOf("", "  ").forEach {
            assertEquals("서버 주소를 입력하세요.", it.baseUrlError())
            assertNotEquals(DEFAULT_BASE_URL, it.normalizedBaseUrl())
        }
    }

    @Test
    fun `추세 기호`() {
        assertEquals("↑", Formats.trendSymbol("up"))
        assertEquals("↓", Formats.trendSymbol("down"))
        assertEquals("", Formats.trendSymbol("flat"))
    }

    @Test
    fun `잘못된 표준시는 기본값으로 대체한다`() {
        assertEquals(Formats.DEFAULT_ZONE, Formats.zoneOf("없는/표준시"))
        assertEquals(ZoneId.of("UTC"), Formats.zoneOf("UTC"))
    }
}
