# 스마트팜 관제 시스템 (Java / Spring Boot)

Python 버전과 동일한 기능·화면·DB 스키마를 Java 21 + Spring Boot 로 구현한 것입니다.
온실 센서를 실시간으로 모니터링하고, 조건(자동 제어)과 시간(일정 제어)에 따라 장비를 제어합니다.

![대시보드](../docs/dashboard.png)

## 빠른 시작

```bash
cd java
mvn package                                   # 빌드 + 테스트

java -jar target/smartfarm.jar --task=seed --hours=24 \
     --spring.main.web-application-type=none --smartfarm.engine-enabled=false   # 데모 데이터 생성
java -jar target/smartfarm.jar                # http://localhost:8080
```

개발 중에는 `mvn spring-boot:run` 으로 실행합니다.
데모 계정은 `evk0402 / smartfarm`, DB 는 실행 디렉터리의 `data/smartfarm.db` 에 만들어집니다.

## 기술 스택

| 영역 | 사용 기술 |
| --- | --- |
| 런타임 | Java 21, Spring Boot 3.5 |
| 웹 | Spring MVC (REST), 정적 리소스로 대시보드 화면 제공 |
| 데이터 | Spring JDBC(JdbcTemplate) + SQLite(xerial sqlite-jdbc), HikariCP |
| 검증 | Jakarta Bean Validation |
| 테스트 | JUnit 5, Spring Boot Test, MockMvc, AssertJ (56건) |

JPA 대신 JdbcTemplate 을 쓴 이유는 `sql/schema.sql` 의 SQL 을 그대로 사용하고,
집계·다운샘플링 같은 조회를 SQL 로 직접 표현하기 위해서입니다.

## 구성

```
src/main/java/kr/smartfarm/
  SmartFarmApplication.java     애플리케이션 진입점
  config/
    SmartFarmProperties.java    smartfarm.* 설정
    DataSourceConfig.java       SQLite 데이터소스(WAL, busy_timeout) + Clock
    DatabaseInitializer.java    스키마 생성 및 기준정보 시드 적재
    CommandLineTasks.java       --task=seed|tick|status|purge
  domain/                       열거형(제어 동작·상태·연산자 등)과 레코드
  repository/                   테이블별 SQL (JdbcTemplate)
  service/
    ControlService.java         모든 제어의 단일 진입점 + 이력 기록
    AutomationEngine.java       조건 평가(AND/OR)와 자동 제어 실행
    ScheduleEngine.java         매일/요일/1회 일정 판정과 실행
    AlarmService.java           임계치 평가, 알람 생성·이력 생성
    SensorSimulator.java        센서 시뮬레이터(일주기 패턴, 지속되는 강우)
    WeatherSimulator.java       기상정보 갱신
    DashboardService.java       화면 1장을 구성하는 조회 서비스
    ControlEngine.java          tick 루프(수집 → 알람 → 자동 → 일정 → 정리)
  web/                          REST 컨트롤러, 요청/응답 DTO, 예외 처리
src/main/resources/
  application.yml               설정 기본값
  sql/                          schema.sql, seed.sql (Python 버전과 동일)
  static/                       대시보드 화면(HTML/CSS/Vanilla JS)
```

### 제어 엔진 tick

`ControlEngine.tick()` 이 한 주기에 하는 일은 Python 버전과 같습니다.

1. 센서·기상 수집(`smartfarm.simulator-enabled=false` 면 외부에서 적재된 값을 사용)
2. `alarm_threshold` 평가 → 위반 시 `alarm` 생성(동일 임계치 60초 쿨다운)
3. `automation_rule` 평가 → 조건 충족 & 상태가 다르면 제어(규칙별 쿨다운)
4. 도래한 `schedule_rule` 실행(최대 1시간까지 놓친 일정 따라잡기)
5. 보관기간이 지난 계측값 정리(하루 1회)

기동 시 1회 즉시 실행한 뒤 `smartfarm.tick-seconds`(기본 10초) 간격으로 반복합니다.

## REST API

경로와 응답 형식은 Python 버전과 동일합니다(JSON 은 snake_case).

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/api/dashboard` | 화면 전체 스냅샷 |
| GET | `/api/health` | 시스템 상태(센서 수신 지연 감지) |
| GET | `/api/sensors`, `/api/sensors/{id}/readings?range=6h\|12h\|24h\|7d` | 센서 최신값 / 시계열 |
| GET | `/api/devices` | 장비 목록 |
| POST | `/api/devices/{id}/control`, `/api/devices/{id}/toggle` | 수동 제어 |
| GET/POST | `/api/automations`, `/api/schedules` | 자동/일정 제어 조회·등록 |
| PATCH/DELETE | `/api/automations/{id}/enabled`, `/api/schedules/{id}` | 사용여부 변경 / 삭제 |
| GET/POST | `/api/alarms`, `/api/alarms/ack-all` | 알람 조회 / 일괄 확인 |
| GET | `/api/logs`, `/api/notices`, `/api/weather` | 제어 이력 / 공지 / 기상 |
| GET/POST | `/api/engine/status`, `/api/engine/tick` | 엔진 상태 / 즉시 1회 실행 |
| POST | `/api/auth/login` | 로그인 검증 |

## 설정

`application.yml` 값은 환경변수로 덮어쓸 수 있습니다.

| 설정 | 환경변수 | 기본값 |
| --- | --- | --- |
| `smartfarm.db-path` | `SMARTFARM_DB_PATH` | `data/smartfarm.db` |
| `smartfarm.timezone` | `SMARTFARM_TZ` | `Asia/Seoul` |
| `server.port` | `SMARTFARM_PORT` | `8080` |
| `smartfarm.engine-enabled` | `SMARTFARM_ENGINE` | `true` |
| `smartfarm.tick-seconds` | `SMARTFARM_TICK_SECONDS` | `10` |
| `smartfarm.simulator-enabled` | `SMARTFARM_SIMULATOR` | `true` |
| `smartfarm.reading-retention-days` | `SMARTFARM_READING_RETENTION_DAYS` | `30` |

## 실제 설비 연동

1. `SMARTFARM_SIMULATOR=0` 으로 시뮬레이션을 끄고,
2. 수집 프로그램이 `SensorRepository.insertReading(...)` 또는 `INSERT INTO sensor_reading` 으로 계측값을 적재하고,
3. `ControlService.execute()` 의 상태 저장 직후 장비 드라이버 호출을 추가하면 됩니다.

## 테스트

```bash
mvn test
```

제어 규칙(조건·쿨다운·장비종류 검증), 일정 판정(매일/요일/따라잡기), 알람 임계치,
스키마 제약(외래키·연쇄삭제·보관정리), REST API(MockMvc), 시뮬레이터까지 56건입니다.
