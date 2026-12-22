package kr.smartfarm.core.net

import kr.smartfarm.core.model.AcknowledgeAllDto
import kr.smartfarm.core.model.AlarmsDto
import kr.smartfarm.core.model.ControlRequest
import kr.smartfarm.core.model.ControlResultDto
import kr.smartfarm.core.model.DashboardDto
import kr.smartfarm.core.model.EnabledRequest
import kr.smartfarm.core.model.EnabledResponse
import kr.smartfarm.core.model.EngineTickDto
import kr.smartfarm.core.model.HealthDto
import kr.smartfarm.core.model.LoginDto
import kr.smartfarm.core.model.LoginRequest
import kr.smartfarm.core.model.LogsDto
import kr.smartfarm.core.model.ReadingsDto
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Tag

/** 스마트팜 관제 서버 REST API. 모든 요청은 [ServerConnection] 태그로 대상 서버를 지정한다. */
interface SmartFarmApi {

    @GET("api/health")
    suspend fun health(@Tag server: ServerConnection): HealthDto

    @GET("api/dashboard")
    suspend fun dashboard(@Tag server: ServerConnection): DashboardDto

    @GET("api/sensors/{sensorId}/readings")
    suspend fun readings(
        @Tag server: ServerConnection,
        @Path("sensorId") sensorId: Long,
        @Query("range") range: String,
    ): ReadingsDto

    @POST("api/devices/{deviceId}/control")
    suspend fun controlDevice(
        @Tag server: ServerConnection,
        @Path("deviceId") deviceId: Long,
        @Body request: ControlRequest,
    ): ControlResultDto

    @PATCH("api/automations/{ruleId}/enabled")
    suspend fun setAutomationEnabled(
        @Tag server: ServerConnection,
        @Path("ruleId") ruleId: Long,
        @Body request: EnabledRequest,
    ): EnabledResponse

    @PATCH("api/schedules/{scheduleId}/enabled")
    suspend fun setScheduleEnabled(
        @Tag server: ServerConnection,
        @Path("scheduleId") scheduleId: Long,
        @Body request: EnabledRequest,
    ): EnabledResponse

    @GET("api/alarms")
    suspend fun alarms(@Tag server: ServerConnection, @Query("limit") limit: Int = 30): AlarmsDto

    @POST("api/alarms/ack-all")
    suspend fun acknowledgeAllAlarms(@Tag server: ServerConnection): AcknowledgeAllDto

    @GET("api/logs")
    suspend fun logs(@Tag server: ServerConnection, @Query("limit") limit: Int = 50): LogsDto

    @POST("api/engine/tick")
    suspend fun engineTick(@Tag server: ServerConnection): EngineTickDto

    @POST("api/auth/login")
    suspend fun login(@Tag server: ServerConnection, @Body request: LoginRequest): LoginDto

    @POST("api/auth/logout")
    suspend fun logout(@Tag server: ServerConnection)
}
