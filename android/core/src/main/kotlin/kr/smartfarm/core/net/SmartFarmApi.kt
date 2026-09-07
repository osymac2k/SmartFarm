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
import kr.smartfarm.core.model.LogsDto
import kr.smartfarm.core.model.ReadingsDto
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/** 스마트팜 관제 서버 REST API. */
interface SmartFarmApi {

    @GET("api/health")
    suspend fun health(): HealthDto

    @GET("api/dashboard")
    suspend fun dashboard(@Query("username") username: String?): DashboardDto

    @GET("api/sensors/{sensorId}/readings")
    suspend fun readings(
        @Path("sensorId") sensorId: Long,
        @Query("range") range: String,
    ): ReadingsDto

    @POST("api/devices/{deviceId}/toggle")
    suspend fun toggleDevice(
        @Path("deviceId") deviceId: Long,
        @Query("actor") actor: String?,
    ): ControlResultDto

    @POST("api/devices/{deviceId}/control")
    suspend fun controlDevice(
        @Path("deviceId") deviceId: Long,
        @Body request: ControlRequest,
    ): ControlResultDto

    @PATCH("api/automations/{ruleId}/enabled")
    suspend fun setAutomationEnabled(
        @Path("ruleId") ruleId: Long,
        @Body request: EnabledRequest,
    ): EnabledResponse

    @PATCH("api/schedules/{scheduleId}/enabled")
    suspend fun setScheduleEnabled(
        @Path("scheduleId") scheduleId: Long,
        @Body request: EnabledRequest,
    ): EnabledResponse

    @GET("api/alarms")
    suspend fun alarms(@Query("limit") limit: Int = 30): AlarmsDto

    @POST("api/alarms/ack-all")
    suspend fun acknowledgeAllAlarms(): AcknowledgeAllDto

    @GET("api/logs")
    suspend fun logs(@Query("limit") limit: Int = 50): LogsDto

    @POST("api/engine/tick")
    suspend fun engineTick(): EngineTickDto
}
