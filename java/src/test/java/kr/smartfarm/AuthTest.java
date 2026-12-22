package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import kr.smartfarm.config.EmptyVariableFilter;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.repository.AutomationRepository;
import kr.smartfarm.repository.ScheduleRepository;
import kr.smartfarm.repository.SessionRepository;
import kr.smartfarm.repository.SiteRepository;
import kr.smartfarm.service.AuthService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 로그인과 제어 권한, 잘못된 등록 요청. tests/test_auth.py 와 같은 경우를 확인한다. */
@DisplayName("로그인과 등록 검증")
class AuthTest extends AbstractApiTest {

    private static final String LOGIN = "{\"username\":\"evk0402\",\"password\":\"smartfarm\"}";

    @Autowired
    RequestMappingHandlerMapping requestMappingHandlerMapping;

    @Autowired
    AutomationRepository automations;

    @Autowired
    ScheduleRepository schedules;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    SessionRepository sessions;

    @Autowired
    SiteRepository sites;

    @Autowired
    SmartFarmProperties properties;

    @Value("${server.address}")
    String serverAddress;

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    @DisplayName("상태를 바꾸는 모든 경로는 로그인이 필요하다")
    void everyStateChangingRouteRequiresLogin() throws Exception {
        // 새 엔드포인트를 추가할 때 로그인 검사를 빠뜨리면 실패한다
        List<String> checked = new ArrayList<>();
        for (var mapping : requestMappingHandlerMapping.getHandlerMethods().keySet()) {
            Set<RequestMethod> declared = mapping.getMethodsCondition().getMethods();
            // 메서드를 지정하지 않은 매핑은 모든 메서드를 받는다
            Set<RequestMethod> methods = declared.isEmpty() ? Set.of(RequestMethod.POST) : declared;
            for (String path : mapping.getPatternValues()) {
                if (path.startsWith("/api/auth/") || path.equals("/error")) {
                    continue;
                }
                for (RequestMethod method : methods) {
                    if (method == RequestMethod.GET) {
                        continue;
                    }
                    String url = path.replaceAll("\\{[^}]+}", "1");
                    anonymous
                            .perform(json(request(HttpMethod.valueOf(method.name()), url), "{}"))
                            .andExpect(status().isUnauthorized())
                            .andExpect(jsonPath("$.detail", is("로그인이 필요합니다.")));
                    checked.add(method + " " + path);
                }
            }
        }
        assertThat(checked).hasSizeGreaterThanOrEqualTo(12);
    }

    @Test
    @DisplayName("다른 사이트의 폼 전송으로 제어할 수 없다")
    void formPostFromAnotherSiteCannotControl() throws Exception {
        anonymous
                .perform(post("/api/devices/4/toggle")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("actor", "evk0402")
                        .header("Origin", "http://evil.example"))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT state FROM device WHERE id = 4", String.class)).isEqualTo("closed");
    }

    @Test
    @DisplayName("이력의 제어자는 항상 로그인한 사용자다")
    void actorIsTheLoggedInUser() throws Exception {
        mvc.perform(post("/api/devices/4/toggle").param("actor", "someone-else")).andExpect(status().isOk());
        mvc.perform(json(post("/api/devices/4/control"), "{\"action\":\"stop\",\"actor\":\"someone-else\"}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/logs"))
                .andExpect(jsonPath("$.items[0].actor", is("evk0402")))
                .andExpect(jsonPath("$.items[1].actor", is("evk0402")));
        mvc.perform(get("/api/dashboard")).andExpect(jsonPath("$.user.role", is("admin")));
    }

    @Test
    @DisplayName("조회는 로그인 없이 된다")
    void viewingWorksWithoutLogin() throws Exception {
        anonymous
                .perform(get("/api/dashboard").param("username", "evk0402"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user", nullValue()))
                .andExpect(jsonPath("$.summary.sensors", is(8)));
    }

    @ParameterizedTest
    @CsvSource({"viewer,403", "operator,200", "admin,200"})
    @DisplayName("조회 전용 계정은 제어할 수 없다")
    void roleDecidesWhoCanControl(String role, int expected) throws Exception {
        jdbc.update("UPDATE app_user SET role = ?", role);
        mvc.perform(post("/api/devices/4/toggle")).andExpect(status().is(expected));
    }

    @Test
    @DisplayName("로그아웃·만료·비밀번호 변경은 로그인을 끊는다")
    void logoutAndExpiryAndPasswordChangeEndTheSession() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(jsonPath("$.username", is("evk0402")));
        jdbc.update("UPDATE auth_session SET expires_at = '2020-01-01T00:00:00Z'");
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());

        mvc = loggedIn("smartfarm");
        mvc.perform(post("/api/auth/logout")).andExpect(status().isNoContent());
        mvc.perform(post("/api/devices/4/toggle")).andExpect(status().isUnauthorized());

        mvc = loggedIn("smartfarm");
        assertThat(auth.demoPasswordUsers()).containsExactly("evk0402");
        auth.changePassword("evk0402", "new-password");
        mvc.perform(post("/api/devices/4/toggle")).andExpect(status().isUnauthorized());
        anonymous.perform(json(post("/api/auth/login"), LOGIN)).andExpect(status().isUnauthorized());
        assertThat(auth.demoPasswordUsers()).isEmpty();
    }

    @Test
    @DisplayName("비밀번호를 확인하는 도중에 비밀번호가 바뀌면 로그인되지 않는다")
    void loginWithTheOldPasswordDoesNotOutliveAPasswordChange() {
        SiteRepository changing = spy(new SiteRepository(jdbc));
        doAnswer(call -> {
                    Object user = call.callRealMethod();
                    auth.changePassword("evk0402", "new-password");
                    return user;
                })
                .when(changing)
                .findUser("evk0402");
        AuthService service = new AuthService(sessions, changing, properties, Clock.systemUTC());
        assertThatThrownBy(() -> service.login("evk0402", "smartfarm", "127.0.0.1"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value())
                        .isEqualTo(401));
        assertThat(jdbc.queryForList("SELECT * FROM auth_session")).isEmpty();
    }

    @Test
    @DisplayName("짧거나 공개된 비밀번호로는 바꿀 수 없다")
    void weakPasswordIsRejected() {
        // 마지막은 LANG 이 없는 환경에서 한글 비밀번호를 환경변수로 넘겼을 때 읽히는 값이다
        for (String password : new String[] {null, "short", "smartfarm", "\uFFFD\uFFFD\uFFFD\uFFFD\uFFFD\uFFFD1234"}) {
            assertThatThrownBy(() -> auth.changePassword("evk0402", password))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(auth.demoPasswordUsers()).containsExactly("evk0402");
    }

    @Test
    @DisplayName("토큰 원문을 저장하지 않는다")
    void tokenIsNotStoredInPlainText() {
        String token = auth.login("evk0402", "smartfarm", "127.0.0.1").token();
        assertThat(jdbc.queryForList("SELECT * FROM auth_session").toString()).doesNotContain(token);
    }

    @Test
    @DisplayName("연속 실패하면 잠시 막는다")
    void repeatedFailuresAreThrottled() throws Exception {
        String wrong = "{\"username\":\"evk0402\",\"password\":\"wrong\"}";
        List<Integer> statuses = new ArrayList<>();
        for (int count = 0; count < 6; count++) {
            statuses.add(loginStatus(wrong, "192.0.2.1"));
        }
        assertThat(statuses).containsExactly(401, 401, 401, 401, 401, 429);
        assertThat(loginStatus(LOGIN, "192.0.2.1")).isEqualTo(429);
    }

    @Test
    @DisplayName("로그인에 성공하면 이전 실패는 세지 않는다")
    void successfulLoginClearsEarlierFailures() throws Exception {
        String wrong = "{\"username\":\"evk0402\",\"password\":\"wrong\"}";
        for (int round = 0; round < 2; round++) {
            for (int count = 0; count < 4; count++) {
                assertThat(loginStatus(wrong, "192.0.2.2")).isEqualTo(401);
            }
            assertThat(loginStatus(LOGIN, "192.0.2.2")).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("동시에 보낸 시도도 빠짐없이 세고, 1분 뒤에는 다시 받는다")
    void throttleCountsParallelAttemptsAndExpires() throws Exception {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-09-06T03:00:00Z"));
        InstantSource source = now::get;
        AuthService service = new AuthService(sessions, sites, properties, source.withZone(ZoneOffset.UTC));
        Callable<Integer> attempt = () -> {
            try {
                service.login("evk0402", "wrong", "192.0.2.3");
                return 200;
            } catch (ResponseStatusException e) {
                return e.getStatusCode().value();
            }
        };

        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            for (Future<Integer> result : pool.invokeAll(Collections.nCopies(20, attempt))) {
                statuses.add(result.get());
            }
        }
        assertThat(statuses).filteredOn(status -> status == 401).hasSize(5);
        assertThat(statuses).filteredOn(status -> status == 429).hasSize(15);

        now.set(now.get().plusSeconds(60));
        assertThat(attempt.call()).isEqualTo(401);
    }

    /** 실패 횟수가 다른 테스트로 이어지지 않도록 접속 주소를 따로 쓴다. */
    private int loginStatus(String body, String address) throws Exception {
        return anonymous
                .perform(json(post("/api/auth/login"), body).with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                }))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    @Test
    @DisplayName("기본 설정은 이 컴퓨터에서만 접속을 받는다")
    void serverListensOnThisComputerOnlyByDefault() {
        assertThat(serverAddress).isEqualTo("127.0.0.1");

        // 빈 값으로 둔 환경변수가 모든 주소에서 접속을 받게 하면 안 된다
        StandardEnvironment environment = new StandardEnvironment() {
            @Override
            public Map<String, Object> getSystemEnvironment() {
                return Map.of("SMARTFARM_HOST", "", "SMARTFARM_PORT", "9000");
            }
        };
        new EmptyVariableFilter().postProcessEnvironment(environment, null);
        assertThat(environment.resolvePlaceholders("${SMARTFARM_HOST:127.0.0.1}:${SMARTFARM_PORT:8080}"))
                .isEqualTo("127.0.0.1:9000");
    }

    // -- 거부된 등록 요청은 아무것도 남기지 않는다 ------------------------------------
    private static final String RULE = "{\"house_id\":1,\"device_id\":4,\"name\":\"환기\",\"action\":\"open\"}";
    private static final String HOT = "{\"sensor_id\":4,\"operator\":\">\",\"value_num\":28}";

    private String merge(String base, String change) throws Exception {
        Map<String, Object> merged = new HashMap<>(objectMapper.readValue(base, Map.class));
        merged.putAll(objectMapper.readValue(change, Map.class));
        return objectMapper.writeValueAsString(merged);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"conditions\":[" + HOT + ",{\"sensor_id\":99,\"operator\":\">\",\"value_num\":80}]}",
                "{\"conditions\":[" + HOT + "],\"house_id\":9}",
                "{\"conditions\":[" + HOT + "],\"device_id\":99}",
                "{\"conditions\":[" + HOT + "],\"action\":\"on\"}",
                "{\"conditions\":[" + HOT + "],\"action\":\"OPEN\"}",
                "{\"conditions\":[" + HOT + "],\"logic_op\":\"XOR\"}",
                "{\"conditions\":[" + HOT + "],\"logic_op\":null}",
                "{\"conditions\":[" + HOT + "],\"enabled\":null}",
                "{\"conditions\":[" + HOT + "],\"enabled\":2}",
                "{\"conditions\":[" + HOT + "],\"name\":5}",
                "{\"conditions\":[" + HOT + "],\"cooldown_sec\":null}",
                "{\"conditions\":[" + HOT + "],\"sort_order\":null}",
                "{\"conditions\":[]}",
                "{}",
                "{\"conditions\":[null]}",
                "{\"conditions\":[{\"sensor_id\":4,\"operator\":\">\"}]}",
                "{\"conditions\":[{\"sensor_id\":4,\"operator\":\">\",\"value_num\":28,\"seq\":null}]}",
                "{\"conditions\":[{\"sensor_id\":4,\"operator\":\">\",\"value_num\":1e999}]}",
                "{\"conditions\":[{\"sensor_id\":4.9,\"operator\":\">\",\"value_num\":28}]}",
                "{\"conditions\":[{\"sensor_id\":4,\"operator\":\"~\",\"value_num\":28}]}",
                "{\"conditions\":[{\"sensor_id\":4,\"operator\":\"=\",\"value_text\":\"비안옴\"}]}",
                "{\"conditions\":[{\"sensor_id\":3,\"operator\":\">\",\"value_num\":0}]}",
                "{\"conditions\":[{\"sensor_id\":3,\"operator\":\"=\",\"value_text\":\"맑음\"}]}",
                "{\"conditions\":[{\"sensor_id\":3,\"operator\":\"=\",\"value_num\":0.5}]}",
                "{\"conditions\":[{\"sensor_id\":3,\"operator\":\"=\",\"value_text\":\"비안옴\",\"value_num\":\"NaN\"}]}"
            })
    @DisplayName("거부된 자동 제어는 저장되지 않는다")
    void rejectedAutomationIsNotSaved(String change) throws Exception {
        mvc.perform(json(post("/api/automations"), change.contains("1e999") ? withRule(change) : merge(RULE, change)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", instanceOf(String.class)));
        assertThat(automations.count(1)).isEqualTo(7);
    }

    /** 1e999 는 Map 으로 읽으면 다른 표기로 바뀌므로 문자열로 합친다. */
    private static String withRule(String change) {
        return RULE.substring(0, RULE.length() - 1) + "," + change.substring(1);
    }

    private static final String SCHEDULE =
            "{\"house_id\":1,\"device_id\":5,\"name\":\"관수\",\"action\":\"on\",\"run_time\":\"09:00\"}";

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"schedule_type\":\"once\",\"run_date\":\"2026-02-30\"}",
                "{\"schedule_type\":\"once\",\"run_date\":\"0001-01-01\"}",
                "{\"schedule_type\":\"once\"}",
                "{\"schedule_type\":\"weekly\"}",
                "{\"schedule_type\":null}",
                "{\"schedule_type\":\"weekly\",\"days_of_week\":5}",
                "{\"enabled\":null}",
                "{\"enabled\":2}",
                "{\"name\":5}",
                "{\"sort_order\":null}",
                "{\"run_time\":\"24:00\"}",
                "{\"house_id\":9}",
                "{\"action\":\"open\"}",
                "{\"action\":\"stop\",\"duration_min\":10}",
                "{\"duration_min\":0}",
                "{\"duration_min\":\"\"}"
            })
    @DisplayName("거부된 일정은 저장되지 않는다")
    void rejectedScheduleIsNotSaved(String change) throws Exception {
        mvc.perform(json(post("/api/schedules"), merge(SCHEDULE, change)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", instanceOf(String.class)));
        assertThat(schedules.count(1)).isEqualTo(19);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"action\":\"on\"}{\"action\":\"off\"}", "{\"action\":\"on\",\"force\":null}"})
    @DisplayName("깨진 제어 요청은 실행하지 않는다")
    void brokenControlRequestIsNotExecuted(String body) throws Exception {
        mvc.perform(json(post("/api/devices/5/control"), body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", instanceOf(String.class)));
        assertThat(jdbc.queryForObject("SELECT state FROM device WHERE id = 5", String.class)).isEqualTo("off");
    }

    @Test
    @DisplayName("다른 동의 장비는 거부한다")
    void deviceInAnotherHouseIsRejected() throws Exception {
        jdbc.update("INSERT INTO house (id, site_id, name) VALUES (2, 1, '2동')");
        mvc.perform(json(post("/api/schedules"), merge(SCHEDULE, "{\"house_id\":2}")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("빈 value_text 는 지정하지 않은 것으로 본다")
    void blankValueTextMeansNotGiven() throws Exception {
        String condition = "{\"sensor_id\":4,\"operator\":\">\",\"value_num\":20,\"value_text\":\"\"}";
        mvc.perform(json(post("/api/automations"), merge(RULE, "{\"conditions\":[" + condition + "]}")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.conditions[0].value_text", nullValue()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-02-30", "9999-12-31"})
    @DisplayName("잘못 저장된 일정이 있어도 화면과 엔진이 동작한다")
    void dashboardSurvivesBrokenScheduleRow(String runDate) throws Exception {
        jdbc.update("UPDATE site SET timezone = 'America/New_York'");
        jdbc.update(
                "UPDATE schedule_rule SET schedule_type = 'once', run_time = '20:00', run_date = ? WHERE id = 1",
                runDate);
        jdbc.update("UPDATE schedule_rule SET days_of_week = '월' WHERE id = 15");
        mvc.perform(get("/api/dashboard"))
                .andExpect(jsonPath("$.schedules[0].next_run_at", nullValue()))
                .andExpect(jsonPath("$.schedules[14].schedule_label", is("월 14:00")));
        mvc.perform(post("/api/engine/tick")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("공지 분류와 조회 조건도 검증한다")
    void otherInvalidInputIsRejected() throws Exception {
        for (String field : List.of(
                "\"category\":\"광고\"", "\"category\":\"\"", "\"category\":null", "\"is_pinned\":null")) {
            mvc.perform(json(post("/api/notices"), "{\"title\":\"제목\"," + field + "}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail", instanceOf(String.class)));
        }
        for (String url : List.of("/api/logs?limit=0", "/api/alarms?limit=201", "/api/sensors/1/readings?range=1h",
                "/api/devices?quick_only=abc", "/api/logs?device_id=abc")) {
            mvc.perform(get(url))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail", instanceOf(String.class)));
        }
    }

    @Test
    @DisplayName("조회 조건 이름은 Python 서버와 같다")
    void queryParameterNames() throws Exception {
        mvc.perform(get("/api/devices").param("quick_only", "true")).andExpect(jsonPath("$.items.length()", is(4)));

        mvc.perform(post("/api/devices/4/toggle"));
        mvc.perform(post("/api/devices/1/toggle"));
        mvc.perform(get("/api/logs").param("device_id", "4")).andExpect(jsonPath("$.items.length()", is(1)));

        reading("H1_TEMP1", 40.0);
        mvc.perform(post("/api/engine/tick"));
        mvc.perform(post("/api/alarms/ack-all"));
        mvc.perform(get("/api/alarms").param("unacknowledged_only", "true"))
                .andExpect(jsonPath("$.items.length()", is(0)));
    }
}
