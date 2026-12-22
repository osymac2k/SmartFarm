package kr.smartfarm.core

/**
 * 요청 결과 안내.
 *
 * [topic] 이 같은 새 안내는 앞선 안내를 대신한다. 실패했을 때는 [failedName] 에 무엇이 실패했는지 넣는다.
 * [baseUrl] 은 결과를 보낸 서버이고, 어느 농장을 보든 띄울 안내면 null.
 */
class Notice(val topic: Any, val text: String, val failedName: String? = null, val baseUrl: String? = null)

/**
 * 띄우고 있던 안내에 새 안내를 더한다.
 *
 * 차례로 띄우면 장비를 이어서 누를 때 결과가 한참 늦게 나오므로 바로 바꾸되, 실패는 다른 장비의 결과에 가려지지 않게 남긴다.
 */
fun List<Notice>.withNotice(notice: Notice): List<Notice> =
    filter { it.failedName != null && it.topic != notice.topic } + notice

/**
 * [currentBaseUrl] 서버의 화면에 띄울 문구. 다른 서버의 결과는 실패만 서버 주소를 붙여 알린다.
 *
 * 이유가 같은 실패는 한 줄로 모은다. 연결이 끊긴 채 여러 장비를 눌러도 안내가 화면을 덮지 않는다.
 */
fun List<Notice>.textFor(currentBaseUrl: String?): String? =
    groupBy { Triple(it.baseUrl, it.failedName != null, it.text) }.mapNotNull { (key, notices) ->
        val (baseUrl, failed, text) = key
        val line = if (failed) notices.joinToString { it.failedName.orEmpty() } + ": $text" else text
        when {
            baseUrl == null || baseUrl == currentBaseUrl -> line
            failed -> "이전 서버($baseUrl) $line"
            else -> null
        }
    }.joinToString("\n").ifEmpty { null }
