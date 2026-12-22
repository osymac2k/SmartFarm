package kr.smartfarm.core

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kr.smartfarm.core.model.AcknowledgeAllDto
import kr.smartfarm.core.model.AlarmsDto
import kr.smartfarm.core.model.ControlRequest
import kr.smartfarm.core.model.ControlResultDto
import kr.smartfarm.core.model.DashboardDto
import kr.smartfarm.core.model.EnabledRequest
import kr.smartfarm.core.model.EngineTickDto
import kr.smartfarm.core.model.ErrorDto
import kr.smartfarm.core.model.HealthDto
import kr.smartfarm.core.model.LoginDto
import kr.smartfarm.core.model.LoginRequest
import kr.smartfarm.core.model.LogsDto
import kr.smartfarm.core.model.ReadingsDto
import kr.smartfarm.core.net.ApiClient
import kr.smartfarm.core.net.InvalidBaseUrlException
import kr.smartfarm.core.net.ServerConnection
import kr.smartfarm.core.net.SmartFarmApi
import retrofit2.HttpException

/**
 * 화면에서 쓰는 데이터 소스.
 *
 * 모든 호출은 요청을 보낼 서버를 직접 받는다. 결과는 [Result] 로 감싸고,
 * 서버 오류 본문의 {"detail": ...} 를 사용자 메시지로 바꾼다.
 */
class SmartFarmRepository(private val api: SmartFarmApi) {

    /** [baseUrl] 이 관제 서버인지, 센서 값을 받고 있는지 확인한다. */
    suspend fun health(baseUrl: String): Result<HealthDto> = call {
        val health = api.health(ServerConnection(baseUrl))
        check(health.serverTime != null) { NOT_SMARTFARM_SERVER }
        check(health.ok) { "서버에는 연결했지만 받은 센서 값이 없습니다. 서버의 센서 수집을 확인하세요." }
        health
    }

    suspend fun login(baseUrl: String, username: String, password: String): Result<LoginDto> = call {
        val session = api.login(ServerConnection(baseUrl), LoginRequest(username, password))
        // 로그인 기능이 없던 이전 버전 서버는 토큰 없이 성공으로 응답한다.
        check(session.token.isNotBlank()) { "이 서버는 로그인을 지원하지 않습니다. 서버를 업데이트하세요." }
        session
    }

    /** 서버의 로그인 세션을 지운다. */
    suspend fun logout(server: ServerConnection): Result<Unit> = call { api.logout(server) }

    suspend fun dashboard(server: ServerConnection): Result<DashboardDto> = call { api.dashboard(server) }

    suspend fun readings(server: ServerConnection, sensorId: Long, range: String): Result<ReadingsDto> =
        call { api.readings(server, sensorId, range) }

    suspend fun controlDevice(server: ServerConnection, deviceId: Long, action: String): Result<ControlResultDto> =
        call { api.controlDevice(server, deviceId, ControlRequest(action = action)) }

    suspend fun setAutomationEnabled(server: ServerConnection, ruleId: Long, enabled: Boolean): Result<Boolean> =
        call { api.setAutomationEnabled(server, ruleId, EnabledRequest(enabled)).enabled }

    suspend fun setScheduleEnabled(server: ServerConnection, scheduleId: Long, enabled: Boolean): Result<Boolean> =
        call { api.setScheduleEnabled(server, scheduleId, EnabledRequest(enabled)).enabled }

    suspend fun alarms(server: ServerConnection, limit: Int = 30): Result<AlarmsDto> =
        call { api.alarms(server, limit) }

    suspend fun acknowledgeAllAlarms(server: ServerConnection): Result<AcknowledgeAllDto> =
        call { api.acknowledgeAllAlarms(server) }

    suspend fun logs(server: ServerConnection, limit: Int = 50): Result<LogsDto> = call { api.logs(server, limit) }

    suspend fun engineTick(server: ServerConnection): Result<EngineTickDto> = call { api.engineTick(server) }

    private suspend fun <T> call(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e // 화면 전환 등으로 취소된 요청은 오류로 바꾸지 않는다.
    } catch (e: HttpException) {
        Result.failure(ApiException(e.code(), e.redirectMessage() ?: e.detailMessage(), e))
    } catch (e: InvalidBaseUrlException) {
        Result.failure(ApiException(0, e.message, e))
    } catch (e: IOException) {
        Result.failure(ApiException(0, "서버에 연결할 수 없습니다. 주소와 네트워크를 확인하세요.", e))
    } catch (e: SerializationException) {
        Result.failure(ApiException(0, NOT_SMARTFARM_SERVER, e))
    } catch (e: Exception) {
        Result.failure(ApiException(0, e.message ?: "알 수 없는 오류가 발생했습니다.", e))
    }

    private fun HttpException.redirectMessage(): String? {
        val response = response()?.raw() ?: return null
        val from = response.request.url
        val to = response.header("Location")?.let(from::resolve) ?: return null
        val address = to.resolve("/")
        // 공용 와이파이의 로그인 화면으로 넘기는 경우도 있으므로, 같은 서버일 때만 그 주소를 권한다.
        return if (to.isHttps && !from.isHttps && to.host == from.host) {
            "이 서버는 https 로만 접속할 수 있습니다. 서버 주소에 $address 를 입력하세요."
        } else {
            "서버가 다른 주소($address)로 넘깁니다. 서버 주소를 확인하세요."
        }
    }

    private fun HttpException.detailMessage(): String {
        val body = response()?.errorBody()?.string().orEmpty()
        val detail = runCatching { ApiClient.json.decodeFromString(ErrorDto.serializer(), body).detail }
            .getOrNull()
        return detail ?: "요청이 실패했습니다 (HTTP ${code()})."
    }

    private companion object {
        const val NOT_SMARTFARM_SERVER = "스마트팜 관제 서버의 응답이 아닙니다. 서버 주소를 확인하세요."
    }
}

/** 사용자에게 그대로 보여줄 수 있는 오류. */
class ApiException(
    val statusCode: Int,
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
