package kr.smartfarm.core

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

class NoticeTest {

    private val farmA = "http://192.168.0.10:8000/"
    private val farmB = "http://192.168.0.20:8000/"

    private fun noticesOf(vararg notices: Notice): List<Notice> =
        notices.fold(emptyList(), List<Notice>::withNotice)

    @Test
    fun `새 성공 안내는 앞선 성공 안내를 바로 대신한다`() {
        val notices = noticesOf(
            Notice(1, "천창 → 열림", baseUrl = farmA),
            Notice(2, "측창 → 닫힘", baseUrl = farmA),
        )

        assertEquals("측창 → 닫힘", notices.textFor(farmA))
    }

    @Test
    fun `실패는 다른 장비의 결과에 가려지지 않는다`() {
        val notices = noticesOf(
            Notice(1, "장비가 응답하지 않습니다.", failedName = "천창", baseUrl = farmA),
            Notice(2, "연결할 수 없습니다.", failedName = "측창", baseUrl = farmA),
            Notice(3, "선풍기 → 켜짐", baseUrl = farmA),
            Notice(4, "조명 → 켜짐", baseUrl = farmA),
        )

        assertEquals("천창: 장비가 응답하지 않습니다.\n측창: 연결할 수 없습니다.\n조명 → 켜짐", notices.textFor(farmA))
    }

    @Test
    fun `같은 장비를 다시 제어하면 앞선 실패를 지운다`() {
        val notices = noticesOf(
            Notice(1, "장비가 응답하지 않습니다.", failedName = "천창", baseUrl = farmA),
            Notice(1, "천창 → 열림", baseUrl = farmA),
        )

        assertEquals("천창 → 열림", notices.textFor(farmA))
    }

    @Test
    fun `같은 이유로 여러 장비가 실패하면 장비 이름을 모두 넣어 한 줄로 알린다`() {
        val notices = noticesOf(
            Notice(1, "서버에 연결할 수 없습니다.", failedName = "1동 천창", baseUrl = farmA),
            Notice(2, "장비가 응답하지 않습니다.", failedName = "1동 선풍기", baseUrl = farmA),
            Notice(3, "서버에 연결할 수 없습니다.", failedName = "1동 측창", baseUrl = farmA),
        )

        assertEquals(
            "1동 천창, 1동 측창: 서버에 연결할 수 없습니다.\n1동 선풍기: 장비가 응답하지 않습니다.",
            notices.textFor(farmA),
        )
    }

    @Test
    fun `떠난 서버의 결과는 실패만 그 서버의 주소와 함께 알린다`() {
        val success = noticesOf(Notice(1, "천창 → 열림", baseUrl = farmA))
        val failure = noticesOf(Notice(1, "장비가 응답하지 않습니다.", failedName = "천창", baseUrl = farmA))

        assertNull(success.textFor(farmB))
        assertEquals("이전 서버(http://192.168.0.10:8000/) 천창: 장비가 응답하지 않습니다.", failure.textFor(farmB))
        assertEquals("천창: 장비가 응답하지 않습니다.", failure.textFor(farmA))
    }

    @Test
    fun `서버와 상관없는 안내는 어느 서버를 보든 띄운다`() {
        val notices = noticesOf(Notice("저장", "설정을 저장했습니다."))

        assertEquals("설정을 저장했습니다.", notices.textFor(farmA))
        assertEquals("설정을 저장했습니다.", notices.textFor(farmB))
        assertNull(emptyList<Notice>().textFor(farmA))
    }
}
