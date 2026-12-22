package kr.smartfarm.core

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kr.smartfarm.core.model.AcknowledgeAllDto
import kr.smartfarm.core.model.AlarmsDto
import kr.smartfarm.core.model.ControlRequest
import kr.smartfarm.core.model.ControlResultDto
import kr.smartfarm.core.model.DashboardDto
import kr.smartfarm.core.model.EnabledRequest
import kr.smartfarm.core.model.EngineTickDto
import kr.smartfarm.core.model.ErrorDto
import kr.smartfarm.core.model.HealthDto
import kr.smartfarm.core.model.LogsDto
import kr.smartfarm.core.model.ReadingsDto
import kr.smartfarm.core.net.ApiClient
import kr.smartfarm.core.net.SmartFarmApi
import retrofit2.HttpException

/**
 * 화면에서 쓰는 데이터 소스.
 *
 * 모든 호출은 [Result] 로 감싸고, 서버 오류 본문의 {"detail": ...} 를 사용자 메시지로 바꾼다.
 */
class SmartFarmRepository(private val api: SmartFarmApi) {

    suspend fun health(): Result<HealthDto> = call { api.health() }

    suspend fun dashboard(username: String?): Result<DashboardDto> =
        call { api.dashboard(username?.takeIf { it.isNotBlank() }) }

    suspend fun readings(sensorId: Long, range: String): Result<ReadingsDto> =
        call { api.readings(sensorId, range) }

    suspend fun toggleDevice(deviceId: Long, actor: String?): Result<ControlResultDto> =
        call { api.toggleDevice(deviceId, actor?.takeIf { it.isNotBlank() }) }

    suspend fun controlDevice(deviceId: Long, action: String, actor: String?): Result<ControlResultDto> =
        call { api.controlDevice(deviceId, ControlRequest(action = action, actor = actor)) }

    suspend fun setAutomationEnabled(ruleId: Long, enabled: Boolean): Result<Boolean> =
        call { api.setAutomationEnabled(ruleId, EnabledRequest(enabled)).enabled }

    suspend fun setScheduleEnabled(scheduleId: Long, enabled: Boolean): Result<Boolean> =
        call { api.setScheduleEnabled(scheduleId, EnabledRequest(enabled)).enabled }

    suspend fun alarms(limit: Int = 30): Result<AlarmsDto> = call { api.alarms(limit) }

    suspend fun acknowledgeAllAlarms(): Result<AcknowledgeAllDto> = call { api.acknowledgeAllAlarms() }

    suspend fun logs(limit: Int = 50): Result<LogsDto> = call { api.logs(limit) }

    suspend fun engineTick(): Result<EngineTickDto> = call { api.engineTick() }

    private suspend fun <T> call(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e // 화면 전환 등으로 취소된 요청은 오류로 바꾸지 않는다.
    } catch (e: HttpException) {
        Result.failure(ApiException(e.code(), e.detailMessage(), e))
    } catch (e: IOException) {
        Result.failure(ApiException(0, "서버에 연결할 수 없습니다. 주소와 네트워크를 확인하세요.", e))
    } catch (e: Exception) {
        Result.failure(ApiException(0, e.message ?: "알 수 없는 오류가 발생했습니다.", e))
    }

    private fun HttpException.detailMessage(): String {
        val body = response()?.errorBody()?.string().orEmpty()
        val detail = runCatching { ApiClient.json.decodeFromString(ErrorDto.serializer(), body).detail }
            .getOrNull()
        return detail ?: "요청이 실패했습니다 (HTTP ${code()})."
    }
}

/** 사용자에게 그대로 보여줄 수 있는 오류. */
class ApiException(
    val statusCode: Int,
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
