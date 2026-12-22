# 스마트팜 관제 시스템 (Java / Spring Boot)

Python 버전과 동일한 기능·화면·DB 스키마를 Java 21 + Spring Boot 로 구현한 것입니다.
온실 센서를 실시간으로 모니터링하고, 조건(자동 제어)과 시간(일정 제어)에 따라 장비를 제어합니다.

![대시보드](../docs/dashboard.png)

## 빠른 시작

```bash
cd java
mvn package                                   # 빌드 + 테스트

java -jar target/smartfarm.jar --task=seed --hours=24    # 차트용 과거 계측값/알람 생성(데모)
java -jar target/smartfarm.jar                # http://localhost:8080
```

개발 중에는 `mvn spring-boot:run` 으로 실행합니다. DB 는 실행 디렉터리의 `data/smartfarm.db` 에 만들어집니다.
화면은 로그인 없이 볼 수 있고, 장비를 제어하려면 오른쪽 위에서 로그인합니다. 데모 계정은 `evk0402 / smartfarm` 입니다.

### 다른 기기에서 접속하기

기본 설정에서는 서버를 실행한 컴퓨터에서만 접속할 수 있습니다. 데모 비밀번호는 이 저장소에
공개되어 있으므로, 휴대폰이나 다른 PC 에서 쓰려면 **먼저 비밀번호를 바꾸세요.**

```bash
java -jar target/smartfarm.jar --task=set-password --username=evk0402   # 새 비밀번호 입력
SMARTFARM_HOST=0.0.0.0 java -jar target/smartfarm.jar                   # 같은 네트워크의 기기에서 접속 허용
```

통신은 암호화되지 않은 http 입니다. 농장 내부망에서만 쓰고, 인터넷에 공개하려면 https 를
처리하는 프록시(nginx 등)를 앞에 두세요.

### 명령행 작업

`--task` 를 지정하면 웹 서버와 제어 엔진을 띄우지 않고 작업만 한 뒤 종료합니다.
서버가 실행 중이어도 쓸 수 있습니다. 실패하면 종료 코드가 1 입니다.

| 작업 | 내용 |
| --- | --- |
| `--task=seed --hours=24 --step=10` | 최근 24시간의 계측값(10분 간격)과 알람 생성 |
| `--task=tick` | 제어 엔진 1회 실행 후 결과 출력 |
| `--task=status` | 현재 상태 요약 출력 |
| `--task=purge` | 보관기간이 지난 계측값 정리 |
| `--task=set-password --username=evk0402` | 비밀번호 변경(8자 이상). 그 계정의 기존 로그인은 모두 해제 |

`set-password` 는 콘솔에서 새 비밀번호를 입력받습니다. 콘솔이 없는 환경(스크립트, 컨테이너)에서는
환경변수 `SMARTFARM_NEW_PASSWORD` 의 값을 씁니다. 한글이 들어간 비밀번호를 이렇게 넘기려면 `LANG=C.UTF-8` 도 지정하세요.
글자를 읽을 수 없으면 비밀번호를 바꾸지 않고 종료 코드 1 로 끝납니다.

ssh 접속처럼 로캘이 없는 터미널에서는 안내 문구와 기록의 한글이 `?` 로 나옵니다. 이때도 `LANG=C.UTF-8` 을 지정하세요.

## 기술 스택

| 영역 | 사용 기술 |
| --- | --- |
| 런타임 | Java 21, Spring Boot 3.5 |
| 웹 | Spring MVC (REST), 정적 리소스로 대시보드 화면 제공 |
| 데이터 | Spring JDBC(JdbcTemplate) + SQLite(xerial sqlite-jdbc), HikariCP |
| 검증 | Jakarta Bean Validation |
| 테스트 | JUnit 5, Spring Boot Test, MockMvc, AssertJ |

JPA 대신 JdbcTemplate 을 쓴 이유는 `sql/schema.sql` 의 SQL 을 그대로 사용하고,
집계·다운샘플링 같은 조회를 SQL 로 직접 표현하기 위해서입니다.

## 구성

```
src/main/java/kr/smartfarm/
  SmartFarmApplication.java     애플리케이션 진입점
  config/
    SmartFarmProperties.java    smartfarm.* 설정
    DataSourceConfig.java       SQLite 데이터소스(WAL, 커밋마다 디스크 기록), 쓰기 잠금을 먼저 잡는 트랜잭션, Clock
    DatabaseInitializer.java    스키마 생성, 이전 버전 DB 에 새 컬럼 추가, 기준정보 시드 적재
    EmptyVariableFilter.java    빈 SMARTFARM_* 환경변수를 지정하지 않은 것으로 처리
    WebConfig.java              로그인 검사 적용 경로, JSON 응답·해석 규칙
    CommandLineTasks.java       --task=seed|tick|status|purge|set-password
  domain/                       열거형(제어 동작·상태·연산자 등)과 레코드
  repository/                   테이블별 SQL (JdbcTemplate)
  service/
    ControlService.java         모든 제어의 단일 진입점 + 이력 기록
    AutomationEngine.java       조건 평가(AND/OR)와 자동 제어 실행
    ScheduleEngine.java         매일/요일/1회 일정 판정과 시작·종료 동작 실행
    RuleValidator.java          자동·일정 제어 등록 검증
    AuthService.java            로그인 세션, 제어 권한, 비밀번호 변경
    SiteClock.java              사업장 표준시
    AlarmService.java           임계치 평가, 알람 생성·이력 생성
    SensorSimulator.java        센서 시뮬레이터(일주기 패턴, 지속되는 강우)
    WeatherSimulator.java       기상정보 갱신
    DashboardService.java       화면 1장을 구성하는 조회 서비스
    ControlEngine.java          tick 루프(수집 → 알람 → 조건 판단 → 일정 → 자동 → 보관정리)
  web/                          REST 컨트롤러, 로그인 검사(AuthInterceptor), 요청/응답 DTO, 예외 처리
src/main/resources/
  application.yml               설정 기본값
  sql/                          schema.sql, seed.sql (Python 버전과 동일)
  static/                       대시보드 화면(HTML/CSS/Vanilla JS)
```

### 제어 엔진 tick

`ControlEngine.tick()` 이 한 주기에 하는 일은 Python 버전과 같습니다.

1. 센서·기상 수집(`smartfarm.simulator-enabled=false` 면 외부에서 적재된 값을 사용)
2. `alarm_threshold` 평가 → 위반 시 `alarm` 생성(동일 임계치 60초 쿨다운)
3. `automation_rule` 의 조건 평가
4. 도래한 `schedule_rule` 의 시작 동작과 `device_timer` 의 종료 동작 실행(최대 1시간까지 놓친 일정 따라잡기)
5. 조건이 새로 충족된 `automation_rule` 의 장비 제어(규칙별 쿨다운)
6. 보관기간이 지난 계측값 정리(1시간마다, 많이 밀려 있으면 조금씩 나누어)

장비 한 대는 한 주기에 한 번만 움직입니다.

기동 시 1회 즉시 실행한 뒤 `smartfarm.tick-seconds`(기본 10초) 간격으로 반복합니다.
`/api/engine/tick` 으로 즉시 실행해도 주기 실행과 겹치지 않고 차례로 처리됩니다.
한 단계에서 오류가 나면 기록만 남기고 나머지를 계속 실행합니다.

### 제어가 서로 부딪힐 때

- **자동 제어는 조건이 새로 충족될 때 한 번 동작합니다.** 손으로 끄거나 일정으로 닫은 장비를,
  이미 충족돼 있던 조건이 다시 켜지 않습니다. 비가 새로 내리는 것처럼 상황이 바뀌면 바로 동작합니다.
  값이 기준 근처에서 흔들리는 경우를 위해, 명령과 반대되는 규칙은 충족돼 있었다면 30분 동안 다시 동작하지 않습니다.
- **반대되는 규칙이 동시에 충족되면 닫힘·꺼짐·정지가 이깁니다.** 비가 그치는 등 충돌이 끝나면
  밀려났던 규칙이 다시 동작합니다.
- **닫힘·꺼짐·정지 조건이 충족돼 있으면 일정이 그 장비를 열거나 켜지 않습니다.** 이력에는 `실행 안 됨`으로 남습니다.
- **5분 넘게 들어오지 않은 센서 값은 쓰지 않습니다.** 센서가 하나라도 끊기면 상태가 `수신지연`으로 바뀝니다.
  닫힘·꺼짐·정지 조건이 충족된 채로 센서가 끊기면, 풀린 것이 확인될 때까지 자동 제어와 일정이 그 장비를 열거나 켜지 않습니다.
- 서버나 센서가 5분 넘게 멈췄다 돌아오면 그때의 조건으로 처음부터 다시 판단합니다(위의 30분은 그대로 지킵니다).
- 일정을 새로 등록하거나 다시 켜면 다음 실행 시각부터 동작합니다.
- 지속 시간이 있는 일정이 장비를 켜거나 열었다면, 중간에 서버가 꺼지거나 일정을 끄고 지워도 제때 끄거나 닫습니다.
  실행 시간이 겹치거나 이어지는 일정은 가장 늦게 끝나는 시각까지 켜 둡니다.
  그 전에 다른 제어가 장비를 끄거나 닫았다면 그 실행은 거기서 끝납니다.
- 지속 시간이 있는 일정이 장비를 끄거나 닫았다면, 그 시간이 지난 뒤 다시 켜거나 엽니다. 시간이 정해진 실행 도중에
  잠시 끈 것이라면 원래 실행이 끝날 시각까지만 켭니다. 일정 시각에 이미 꺼지거나 닫혀 있었거나, 그사이 손으로
  제어했거나, 닫힘·꺼짐 조건이 충족돼 있거나, 정해진 시각이 1시간 넘게 지났다면 다시 켜거나 열지 않습니다.
- 장비가 응답하지 않으면 상태를 바꾸지 않고 `실행 안 됨`으로 남깁니다. 자동 제어와 일정은 다음 주기마다 다시
  시도합니다(일정은 1시간까지, 지속 시간이 끝나 끄거나 닫는 동작은 될 때까지). 손으로 내린 명령은 다시 시도하지
  않으므로 장비를 확인하고 다시 눌러야 합니다. 계속 응답하지 않으면 이력은 한 시간에 한 번만 남깁니다.
- 같은 장비에 내린 명령은 차례로 처리합니다. 앞 명령이 끝나기를 기다렸다가 그 결과를 보고 실행합니다.

## REST API

경로, 요청 형식, 오류 형식은 Python 버전과 같습니다(JSON 은 snake_case). 화면과 앱이 쓰는
`/api/dashboard`, `/api/health`, 장비 제어, 로그인 응답은 항목도 같습니다. `/api/devices`, `/api/automations`,
`/api/alarms`, `/api/logs`, `/api/sites` 는 항목 구성이 조금 다릅니다(`/api/sites` 를 뺀 나머지는
`/api/dashboard` 안의 목록과 같은 항목을 돌려줍니다).
사업장은 `smartfarm.site-id` 하나만 다루며 `site_id` 조회 조건은 무시합니다.
`true`/`false` 자리에 `1`/`0` 이나 `"yes"` 를 보내면 Python 버전과 달리 400 으로 거부합니다.

`GET` 은 로그인 없이 쓸 수 있습니다. 그 밖의 요청은 `/api/auth/login` 이 돌려준 토큰을
`Authorization: Bearer <토큰>` 헤더로 보내야 합니다. 오류는 `{"detail": "설명"}` 형태입니다.
`Accept` 헤더와 관계없이 JSON 으로 응답합니다. 로그인 연속 실패 제한은 직접 접속한 주소로 세며,
`X-Forwarded-For` 는 믿지 않습니다.

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/api/dashboard` | 화면 전체 스냅샷 |
| GET | `/api/health` | 시스템 상태(센서 수신 지연 감지) |
| GET | `/api/sensors`, `/api/sensors/{id}/readings?range=6h\|12h\|24h\|7d` | 센서 최신값 / 시계열 |
| GET | `/api/devices` | 장비 목록(`quick_only=true` 면 빠른 제어 장비만) |
| POST | `/api/devices/{id}/control`, `/api/devices/{id}/toggle` | 수동 제어 `{"action":"open"}` / 상태 반전 |
| GET/POST | `/api/automations`, `/api/schedules` | 자동/일정 제어 조회·등록 |
| PATCH | `/api/automations/{id}/enabled`, `/api/schedules/{id}/enabled` | 사용여부 변경 `{"enabled":true}` |
| DELETE | `/api/automations/{id}`, `/api/schedules/{id}` | 삭제 |
| GET | `/api/alarms` | 알람 목록 및 미확인 수(`unacknowledged_only=true` 면 미확인만) |
| POST | `/api/alarms/ack-all`, `/api/alarms/{id}/ack` | 알람 일괄 확인 / 1건 확인 |
| GET | `/api/logs` | 제어 이력(`device_id=1` 이면 그 장비만) |
| GET/POST | `/api/notices` | 공지 조회 / 등록 |
| GET | `/api/weather` | 기상 |
| GET/POST | `/api/engine/status`, `/api/engine/tick` | 엔진 상태 / 즉시 1회 실행 |
| POST | `/api/auth/login`, `/api/auth/logout` | 로그인(토큰 발급) / 로그아웃 |
| GET | `/api/auth/me` | 로그인한 사용자 |

## 설정

`application.yml` 값은 환경변수로 덮어쓸 수 있습니다. 켜고 끄는 값은 `1`/`0` 이나 `true`/`false` 로 씁니다.
빈 값으로 둔 `SMARTFARM_*` 환경변수는 지정하지 않은 것으로 보고 기본값을 씁니다.

| 설정 | 환경변수 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `smartfarm.db-path` | `SMARTFARM_DB_PATH` | `data/smartfarm.db` | SQLite 파일 경로 |
| `smartfarm.timezone` | `SMARTFARM_TZ` | `Asia/Seoul` | 사업장 표준시(`site.timezone`)를 찾을 수 없을 때 쓰는 값 |
| `server.address` | `SMARTFARM_HOST` | `127.0.0.1` | 접속을 받을 주소. 다른 기기에서 접속하려면 `0.0.0.0` |
| `server.port` | `SMARTFARM_PORT` | `8080` | 웹 서버 포트 |
| `smartfarm.session-hours` | `SMARTFARM_SESSION_HOURS` | `168` | 로그인 유지 시간 |
| `smartfarm.engine-enabled` | `SMARTFARM_ENGINE` | `true` | 제어 엔진 사용 여부 |
| `smartfarm.tick-seconds` | `SMARTFARM_TICK_SECONDS` | `10` | 엔진 주기(초) |
| `smartfarm.stale-seconds` | `SMARTFARM_STALE_SECONDS` | `300` | 이보다 오래된 센서 값은 제어·알람에 쓰지 않음(최소 엔진 주기의 3배) |
| `smartfarm.manual-hold-minutes` | `SMARTFARM_MANUAL_HOLD_MINUTES` | `30` | 수동·일정 제어 뒤 반대되는 자동 제어 규칙을 쉬게 하는 시간(분) |
| `smartfarm.simulator-enabled` | `SMARTFARM_SIMULATOR` | `true` | 센서 시뮬레이터 사용 여부 |
| `smartfarm.reading-retention-days` | `SMARTFARM_READING_RETENTION_DAYS` | `30` | 계측값 보관 일수 |

`smartfarm.engine-autostart=false` 로 두면 엔진은 켜져 있지만 주기 실행을 시작하지 않습니다.
테스트처럼 `/api/engine/tick` 으로만 움직이게 할 때 씁니다.

## 실제 설비 연동

1. `SMARTFARM_SIMULATOR=0` 으로 시뮬레이션을 끄고,
2. 수집 프로그램이 `SensorRepository.insertReading(...)` 또는 `INSERT INTO sensor_reading` 으로 계측값을 적재하고
   (`measured_at` 은 UTC 로 `2026-09-06T03:00:00Z` 형식, 감우는 1=비내림 / 0=비안옴),
3. `ControlService.send()` 에 장비 드라이버 호출을 넣습니다. 명령을 전달하지 못했으면 예외를 던지세요.
   응답을 기다리는 시간은 짧게(몇 초) 제한해야 다른 장비의 제어가 늦어지지 않습니다.

## 테스트

```bash
mvn test
```

`ControlPolicyTest` 는 수동·자동·일정 제어가 부딪히는 상황을 시간을 흘려보내며 확인하고(Python 버전의
`tests/test_control_policy.py` 와 같은 시나리오), `AuthTest` 는 로그인 없이 상태를 바꿀 수 있는 요청이 없는지와
잘못된 등록이 저장되지 않는지 확인합니다. `ControlEngineTest` 는 한 단계의 오류가 나머지를 막지 않는지와
실행이나 명령이 겹쳐도 차례로 처리되는지 확인합니다. 그 밖에 조건·쿨다운·장비 종류 검증, 일정 판정, 알람 임계치,
스키마 제약, REST API(MockMvc), 시뮬레이터를 확인합니다.
