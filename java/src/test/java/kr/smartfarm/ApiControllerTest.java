package kr.smartfarm;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.repository.DeviceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

@DisplayName("REST API")
class ApiControllerTest extends AbstractApiTest {

    @Autowired
    DeviceRepository devices;

    @Autowired
    SmartFarmProperties properties;

    @Test
    @DisplayName("상태 확인")
    void health() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.server_time").exists())
                .andExpect(jsonPath("$.unacknowledged_alarms").exists());
    }

    @Test
    @DisplayName("대시보드 스냅샷 구조")
    void dashboardSnapshotShape() throws Exception {
        mvc.perform(get("/api/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.site.name", is("다온정보기술 사무실")))
                .andExpect(jsonPath("$.user.username", is("evk0402")))
                .andExpect(jsonPath("$.summary.houses", is(1)))
                .andExpect(jsonPath("$.summary.sensors", is(8)))
                .andExpect(jsonPath("$.summary.automations", is(7)))
                .andExpect(jsonPath("$.summary.schedules", is(19)))
                .andExpect(jsonPath("$.quick_controls", hasSize(4)))
                .andExpect(jsonPath("$.sensors.external[0].name", is("외부온도")))
                .andExpect(jsonPath("$.sensors.internal[0].house_name", is("1동")))
                .andExpect(jsonPath("$.automations[0].condition_text", is("감우 = 비안옴 | 온도1 > 30")))
                .andExpect(jsonPath("$.schedules[0].schedule_label", is("매일 10:55")))
                .andExpect(jsonPath("$.today.precipitation_label").exists());
    }

    @Test
    @DisplayName("동 안의 센서는 표시 순서(sort_order)를 따른다")
    void sensorsFollowTheSortOrder() throws Exception {
        jdbc.update("UPDATE sensor SET sort_order = 0 WHERE code = 'H1_EC'");
        mvc.perform(get("/api/dashboard")).andExpect(jsonPath("$.sensors.internal[0].sensors[0].code", is("H1_EC")));
    }

    @Test
    @DisplayName("수동 제어와 이력")
    void manualControlAndLog() throws Exception {
        mvc.perform(post("/api/devices/1/control")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"open\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next_state_label", is("열림")));

        org.assertj.core.api.Assertions.assertThat(devices.findById(1).orElseThrow().state())
                .isEqualTo(DeviceState.OPEN);

        mvc.perform(get("/api/logs").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].actor", is("evk0402")));
    }

    @Test
    @DisplayName("장비 종류와 맞지 않는 제어는 400")
    void controlRejectsWrongKind() throws Exception {
        mvc.perform(post("/api/devices/1/control")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"on\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("열림/닫힘")));
    }

    @Test
    @DisplayName("토글은 상태를 반전한다")
    void toggleDevice() throws Exception {
        mvc.perform(post("/api/devices/4/toggle"))
                .andExpect(jsonPath("$.next_state", is("open")));
        mvc.perform(post("/api/devices/4/toggle"))
                .andExpect(jsonPath("$.next_state", is("closed")));
    }

    @Test
    @DisplayName("Accept 헤더가 달라도 실행한 결과를 JSON 으로 돌려준다")
    void acceptHeaderDoesNotHideTheResult() throws Exception {
        for (String accept : new String[] {"text/html", "application/xml", "image/png"}) {
            mvc.perform(post("/api/devices/4/toggle").header(HttpHeaders.ACCEPT, accept))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.changed", is(true)));
        }
    }

    @Test
    @DisplayName("자동 제어 사용여부 변경")
    void enableDisableAutomation() throws Exception {
        mvc.perform(patch("/api/automations/1/enabled")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/automations")).andExpect(jsonPath("$.items[0].enabled", is(false)));

        mvc.perform(patch("/api/automations/999/enabled")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("조건과 함께 자동 제어를 등록한다")
    void createAutomationWithConditions() throws Exception {
        String payload =
                """
                {
                  "house_id": 1, "device_id": 4, "name": "선풍기 야간정지", "action": "close",
                  "logic_op": "AND",
                  "conditions": [{"sensor_id": 4, "operator": "<", "value_num": 15}]
                }
                """;
        mvc.perform(post("/api/automations").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name", is("선풍기 야간정지")))
                .andExpect(jsonPath("$.conditions", hasSize(1)));

        mvc.perform(get("/api/dashboard")).andExpect(jsonPath("$.summary.automations", is(8)));
    }

    @Test
    @DisplayName("일정 제어 등록 검증")
    void createScheduleValidation() throws Exception {
        String missingDays =
                """
                {"house_id":1,"device_id":1,"name":"잘못된 일정","action":"open",
                 "run_time":"09:00","schedule_type":"weekly"}
                """;
        mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(missingDays))
                .andExpect(status().isBadRequest());

        String valid =
                """
                {"house_id":1,"device_id":1,"name":"주말 조명","action":"open",
                 "run_time":"09:00","schedule_type":"weekly","days_of_week":"5,6"}
                """;
        mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.schedule_label", is("토,일 09:00")));
    }

    @Test
    @DisplayName("일정 제어 삭제")
    void deleteSchedule() throws Exception {
        mvc.perform(delete("/api/schedules/19")).andExpect(status().isNoContent());
        mvc.perform(delete("/api/schedules/19")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("센서 시계열 조회")
    void sensorReadings() throws Exception {
        reading("EXT_TEMP", 21.5);
        reading("EXT_TEMP", 22.5);

        mvc.perform(get("/api/sensors/1/readings").param("range", "6h"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sensor.name", is("외부온도")))
                .andExpect(jsonPath("$.stats.samples", is(2)))
                .andExpect(jsonPath("$.points", hasSize(greaterThanOrEqualTo(1))));

        mvc.perform(get("/api/sensors/999/readings")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("알람 발생과 일괄 확인")
    void alarmAckFlow() throws Exception {
        reading("H1_TEMP1", 40.0);
        mvc.perform(post("/api/engine/tick")).andExpect(status().isOk());

        mvc.perform(get("/api/alarms"))
                .andExpect(jsonPath("$.unacknowledged", greaterThanOrEqualTo(1)));

        mvc.perform(post("/api/alarms/ack-all")).andExpect(status().isOk());
        mvc.perform(get("/api/alarms")).andExpect(jsonPath("$.unacknowledged", is(0)));
    }

    @Test
    @DisplayName("제어 엔진을 끄면 즉시 실행을 거부한다")
    void engineTickIsRefusedWhenDisabled() throws Exception {
        properties.setEngineEnabled(false);
        try {
            mvc.perform(post("/api/engine/tick"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.detail", is("제어 엔진이 비활성 상태입니다.")));
            mvc.perform(get("/api/engine/status")).andExpect(jsonPath("$.running", is(false)));
        } finally {
            properties.setEngineEnabled(true);
        }
    }

    @Test
    @DisplayName("로그인")
    void login() throws Exception {
        anonymous.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"evk0402\",\"password\":\"smartfarm\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role", is("admin")));

        anonymous.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"evk0402\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("대시보드 화면이 서비스된다")
    void indexPageServed() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(forwardedUrl("index.html"));

        // 정적 리소스는 문자셋 헤더가 없어 UTF-8 로 직접 디코딩해 확인한다.
        String html = mvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(html).contains("팜톡 관제 시스템");
    }

    @Test
    @DisplayName("브라우저가 새 버전의 화면이 있는지 매번 확인한다")
    void browserChecksForANewVersionOfThePage() throws Exception {
        // 업그레이드한 뒤에도 브라우저가 저장해 둔 이전 화면을 쓰면 로그인과 제어를 할 수 없다
        for (String path : new String[] {"/index.html", "/js/dashboard.js"}) {
            mvc.perform(get(path)).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-cache"));
        }
    }
}
