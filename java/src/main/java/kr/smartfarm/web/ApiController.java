package kr.smartfarm.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.Records.Alarm;
import kr.smartfarm.domain.Records.NewCondition;
import kr.smartfarm.domain.Records.Sensor;
import kr.smartfarm.domain.Records.SessionUser;
import kr.smartfarm.repository.AlarmRepository;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.repository.ControlLogRepository;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.repository.NoticeRepository;
import kr.smartfarm.repository.ScheduleRepository;
import kr.smartfarm.repository.SensorRepository;
import kr.smartfarm.repository.SiteRepository;
import kr.smartfarm.service.AuthService;
import kr.smartfarm.service.ControlEngine;
import kr.smartfarm.service.ControlResult;
import kr.smartfarm.service.ControlService;
import kr.smartfarm.service.DashboardService;
import kr.smartfarm.service.NotFoundException;
import kr.smartfarm.service.RuleValidator;
import kr.smartfarm.service.SiteClock;
import kr.smartfarm.util.TimeUtil;
import kr.smartfarm.web.Requests.AutomationRequest;
import kr.smartfarm.web.Requests.ConditionRequest;
import kr.smartfarm.web.Requests.ControlRequest;
import kr.smartfarm.web.Requests.EnabledRequest;
import kr.smartfarm.web.Requests.LoginRequest;
import kr.smartfarm.web.Requests.NoticeRequest;
import kr.smartfarm.web.Requests.ScheduleRequest;
import kr.smartfarm.web.Views.DashboardView;
import kr.smartfarm.web.Views.LoginView;
import kr.smartfarm.web.Views.ReadingsView;
import kr.smartfarm.web.Views.SensorMetaView;
import kr.smartfarm.web.Views.SensorsView;
import kr.smartfarm.web.Views.StatusView;
import kr.smartfarm.web.Views.WeatherView;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** REST API. */
@RestController
@RequestMapping("/api")
public class ApiController {

    private final DashboardService dashboard;
    private final ControlService control;
    private final ControlEngine engine;
    private final RuleValidator ruleValidator;
    private final AuthService auth;
    private final SiteClock siteClock;
    private final SiteRepository sites;
    private final SensorRepository sensors;
    private final DeviceRepository devices;
    private final AutomationRepository automations;
    private final ScheduleRepository schedules;
    private final ControlLogRepository logs;
    private final AlarmRepository alarms;
    private final NoticeRepository notices;
    private final SmartFarmProperties properties;
    private final Clock clock;

    public ApiController(
            DashboardService dashboard,
            ControlService control,
            ControlEngine engine,
            RuleValidator ruleValidator,
            AuthService auth,
            SiteClock siteClock,
            SiteRepository sites,
            SensorRepository sensors,
            DeviceRepository devices,
            AutomationRepository automations,
            ScheduleRepository schedules,
            ControlLogRepository logs,
            AlarmRepository alarms,
            NoticeRepository notices,
            SmartFarmProperties properties,
            Clock clock) {
        this.dashboard = dashboard;
        this.control = control;
        this.engine = engine;
        this.ruleValidator = ruleValidator;
        this.auth = auth;
        this.siteClock = siteClock;
        this.sites = sites;
        this.sensors = sensors;
        this.devices = devices;
        this.automations = automations;
        this.schedules = schedules;
        this.logs = logs;
        this.alarms = alarms;
        this.notices = notices;
        this.properties = properties;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- 상태 / 대시보드
    @GetMapping("/health")
    public Map<String, Object> health() {
        StatusView status = dashboard.health();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", !"unknown".equals(status.state()));
        body.put("server_time", TimeUtil.toIso(TimeUtil.nowUtc(clock)));
        body.put("state", status.state());
        body.put("label", status.label());
        body.put("last_reading_at", status.lastReadingAt());
        body.put("stale_sensors", status.staleSensors());
        body.put("server_label", status.serverLabel());
        body.put("unacknowledged_alarms", status.unacknowledgedAlarms());
        return body;
    }

    @GetMapping("/dashboard")
    public DashboardView dashboard(
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return dashboard.snapshot(auth.findUser(authorization).orElse(null));
    }

    @GetMapping("/sites")
    public Map<String, Object> sites() {
        return Map.of("items", sites.findAllSites());
    }

    @GetMapping("/houses")
    public Map<String, Object> houses() {
        return Map.of("items", sites.findHouses(properties.getSiteId()));
    }

    // ---------------------------------------------------------------- 센서
    @GetMapping("/sensors")
    public SensorsView sensors() {
        return dashboard.sensors();
    }

    @GetMapping("/sensors/{sensorId}/readings")
    public ReadingsView readings(
            @PathVariable long sensorId,
            @RequestParam(defaultValue = "24h")
                    @Pattern(regexp = "6h|12h|24h|7d", message = "6h, 12h, 24h, 7d 중 하나여야 합니다.")
                    String range) {
        Sensor sensor = sensors.findById(sensorId)
                .orElseThrow(() -> new NotFoundException("센서를 찾을 수 없습니다."));
        Instant start = TimeUtil.rangeStart(range, TimeUtil.nowUtc(clock));
        String startIso = TimeUtil.toIso(start);

        return new ReadingsView(
                new SensorMetaView(
                        sensor.id(),
                        sensor.code(),
                        sensor.name(),
                        sensor.type(),
                        sensor.scope(),
                        sensor.unit(),
                        sensor.valueKind(),
                        sensor.houseName(),
                        sensor.type().icon()),
                range,
                startIso,
                sensors.statsSince(sensorId, startIso),
                sensors.findDownsampled(sensorId, startIso, TimeUtil.bucketMinutes(range)));
    }

    // ---------------------------------------------------------------- 장비 제어
    @GetMapping("/devices")
    public Map<String, Object> devices(@RequestParam(name = "quick_only", defaultValue = "false") boolean quickOnly) {
        return Map.of(
                "items",
                devices.findAll(properties.getSiteId(), quickOnly).stream()
                        .map(DashboardService::toView)
                        .toList());
    }

    @PostMapping("/devices/{deviceId}/control")
    public ControlResult control(
            @PathVariable long deviceId,
            @Valid @RequestBody ControlRequest request,
            @RequestAttribute(AuthInterceptor.USER) SessionUser user) {
        return control.execute(
                deviceId,
                request.action(),
                ControlSource.MANUAL,
                user.username(),
                null,
                request.forceOrDefault(),
                null,
                null);
    }

    @PostMapping("/devices/{deviceId}/toggle")
    public ControlResult toggle(
            @PathVariable long deviceId, @RequestAttribute(AuthInterceptor.USER) SessionUser user) {
        return control.toggle(deviceId, user.username());
    }

    // ---------------------------------------------------------------- 자동 제어
    @GetMapping("/automations")
    public Map<String, Object> automations() {
        return Map.of(
                "items",
                automations.findAll(properties.getSiteId(), false).stream()
                        .map(DashboardService::toView)
                        .toList());
    }

    @PostMapping("/automations")
    @ResponseStatus(HttpStatus.CREATED)
    public Views.AutomationView createAutomation(@Valid @RequestBody AutomationRequest request) {
        ruleValidator.checkAutomation(request);

        List<NewCondition> conditions = new ArrayList<>();
        for (ConditionRequest condition : request.conditions()) {
            int seq = condition.seq() == null || condition.seq() == 0 ? conditions.size() + 1 : condition.seq();
            conditions.add(new NewCondition(
                    condition.sensorId(), condition.operator(), condition.valueNum(), condition.valueText(), seq));
        }
        long ruleId = automations.createRule(
                request.houseId(),
                request.deviceId(),
                request.name(),
                request.action(),
                request.logicOpOrDefault(),
                request.cooldownOrDefault(),
                request.enabledOrDefault(),
                request.sortOrderOrDefault(),
                conditions);
        return automations.findById(ruleId)
                .map(DashboardService::toView)
                .orElseThrow(() -> new NotFoundException("자동 제어 규칙을 찾을 수 없습니다."));
    }

    @PatchMapping("/automations/{ruleId}/enabled")
    public Map<String, Object> setAutomationEnabled(
            @PathVariable long ruleId, @Valid @RequestBody EnabledRequest request) {
        automations.findById(ruleId).orElseThrow(() -> new NotFoundException("자동 제어 규칙을 찾을 수 없습니다."));
        automations.setEnabled(ruleId, request.enabled());
        return Map.of("id", ruleId, "enabled", request.enabled());
    }

    @DeleteMapping("/automations/{ruleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAutomation(@PathVariable long ruleId) {
        automations.findById(ruleId).orElseThrow(() -> new NotFoundException("자동 제어 규칙을 찾을 수 없습니다."));
        automations.delete(ruleId);
    }

    // ---------------------------------------------------------------- 일정 제어
    @GetMapping("/schedules")
    public Map<String, Object> schedules() {
        var now = siteClock.now();
        return Map.of(
                "items",
                schedules.findAll(properties.getSiteId(), false).stream()
                        .map(schedule -> DashboardService.toView(schedule, now))
                        .toList());
    }

    @PostMapping("/schedules")
    @ResponseStatus(HttpStatus.CREATED)
    public Views.ScheduleView createSchedule(@Valid @RequestBody ScheduleRequest request) {
        ruleValidator.checkSchedule(request);

        long scheduleId = schedules.create(
                request.houseId(),
                request.deviceId(),
                request.name(),
                request.action(),
                request.typeOrDefault(),
                request.runTime(),
                request.runDate(),
                request.daysOfWeek(),
                request.durationMin(),
                request.enabledOrDefault(),
                request.sortOrderOrDefault());

        return schedules.findById(scheduleId)
                .map(schedule -> DashboardService.toView(schedule, siteClock.now()))
                .orElseThrow(() -> new NotFoundException("일정 제어를 찾을 수 없습니다."));
    }

    @PatchMapping("/schedules/{scheduleId}/enabled")
    public Map<String, Object> setScheduleEnabled(
            @PathVariable long scheduleId, @Valid @RequestBody EnabledRequest request) {
        schedules.findById(scheduleId).orElseThrow(() -> new NotFoundException("일정 제어를 찾을 수 없습니다."));
        schedules.setEnabled(scheduleId, request.enabled(), TimeUtil.toIso(TimeUtil.nowUtc(clock)));
        return Map.of("id", scheduleId, "enabled", request.enabled());
    }

    @DeleteMapping("/schedules/{scheduleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSchedule(@PathVariable long scheduleId) {
        schedules.findById(scheduleId).orElseThrow(() -> new NotFoundException("일정 제어를 찾을 수 없습니다."));
        schedules.delete(scheduleId);
    }

    // ---------------------------------------------------------------- 알람 / 로그 / 공지 / 기상
    @GetMapping("/alarms")
    public Map<String, Object> alarms(
            @RequestParam(defaultValue = "20") @Min(1) @Max(200) int limit,
            @RequestParam(name = "unacknowledged_only", defaultValue = "false") boolean unacknowledgedOnly) {
        long siteId = properties.getSiteId();
        List<Alarm> rows = alarms.findAlarms(siteId, limit, unacknowledgedOnly);
        return Map.of(
                "items", rows.stream().map(DashboardService::toView).toList(),
                "unacknowledged", alarms.countUnacknowledged(siteId));
    }

    @PostMapping("/alarms/{alarmId}/ack")
    public Map<String, Object> acknowledge(@PathVariable long alarmId) {
        alarms.acknowledge(alarmId, TimeUtil.toIso(TimeUtil.nowUtc(clock)));
        return Map.of("id", alarmId, "acknowledged", true);
    }

    @PostMapping("/alarms/ack-all")
    public Map<String, Object> acknowledgeAll() {
        int count = alarms.acknowledgeAll(properties.getSiteId(), TimeUtil.toIso(TimeUtil.nowUtc(clock)));
        return Map.of("acknowledged", count);
    }

    @GetMapping("/logs")
    public Map<String, Object> logs(
            @RequestParam(defaultValue = "50") @Min(1) @Max(500) int limit,
            @RequestParam(name = "device_id", required = false) Long deviceId) {
        return Map.of(
                "items",
                logs.findRecent(properties.getSiteId(), limit, null, deviceId).stream()
                        .map(DashboardService::toView)
                        .toList());
    }

    @GetMapping("/notices")
    public Map<String, Object> notices(@RequestParam(defaultValue = "10") int limit) {
        return Map.of("items", notices.findAll(properties.getSiteId(), limit));
    }

    @PostMapping("/notices")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createNotice(@Valid @RequestBody NoticeRequest request) {
        long id = notices.create(
                properties.getSiteId(),
                request.categoryOrDefault(),
                request.title(),
                request.body(),
                TimeUtil.toIso(TimeUtil.nowUtc(clock)),
                request.pinnedOrDefault());
        return Map.of("id", id);
    }

    @GetMapping("/weather")
    public WeatherView weather() {
        return dashboard.weather();
    }

    // ---------------------------------------------------------------- 엔진 / 인증
    @GetMapping("/engine/status")
    public Map<String, Object> engineStatus() {
        Map<String, Object> body = new LinkedHashMap<>();
        if (!properties.isEngineEnabled()) {
            body.put("running", false);
            body.put("last_tick_at", null);
            return body;
        }
        body.put("running", engine.isRunning());
        body.put("last_tick_at", engine.getLastTickAt());
        body.put("tick_seconds", properties.getTickSeconds());
        body.put("simulator", properties.isSimulatorEnabled());
        return body;
    }

    @PostMapping("/engine/tick")
    public ControlEngine.TickResult engineTick() {
        if (!properties.isEngineEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "제어 엔진이 비활성 상태입니다.");
        }
        return engine.tick();
    }

    @PostMapping("/auth/login")
    public LoginView login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        return auth.login(request.username(), request.password(), http.getRemoteAddr());
    }

    @PostMapping("/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        auth.logout(authorization);
    }

    @GetMapping("/auth/me")
    public SessionUser me(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return auth.requireUser(authorization);
    }
}
