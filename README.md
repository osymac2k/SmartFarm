# 스마트팜 관제 시스템 (SmartFarm)

온실 센서를 실시간으로 모니터링하고, 조건(자동 제어)과 시간(일정 제어)에 따라
장비를 제어하는 스마트팜 관제 프로그램입니다. 브라우저 대시보드는 외부 프론트엔드
라이브러리 없이 동작합니다.

서버 구현 두 가지와 모바일 앱 두 가지로 구성됩니다.
두 서버 구현은 **DB 스키마·REST API·화면이 동일**하고, 앱은 두 서버 어느 쪽에나 붙습니다.

| 구현 | 위치 | 스택 |
| --- | --- | --- |
| Python 서버 | 저장소 루트 (`app/`, `sql/`, `web/`) | FastAPI + SQLite |
| Java 서버 | [`java/`](java/README.md) | Spring Boot 3.5 + Spring JDBC + SQLite |
| 안드로이드 앱 | [`android/`](android/README.md) | Kotlin + Jetpack Compose + Retrofit |
| iOS 앱 | [`ios/`](ios/README.md) | Swift + SwiftUI + Swift Charts |

두 앱 모두 위 서버의 REST API 에 접속하는 클라이언트입니다.
아래 문서는 Python 버전 기준이며, 나머지는 [java/README.md](java/README.md),
[android/README.md](android/README.md), [ios/README.md](ios/README.md) 를 참고하세요.

![대시보드](docs/dashboard.png)

## 주요 기능

| 영역 | 내용 |
| --- | --- |
| 실시간 모니터링 | 외부 센서(외부온도·외부습도·감우), 동별 내부 센서(온도·습도·지온·지습·EC) |
| 기상 정보 | 현재 기상(기온/습도/강수/풍속/풍향) 및 3일 예보 |
| 빠른 제어 | 조명·경보기·PC·선풍기 등 장비를 클릭 한 번으로 열림/닫힘 전환 |
| 자동 제어 | `감우 = 비안옴 \| 온도1 > 30` 처럼 센서 조건을 AND/OR 로 조합해 장비 제어 |
| 일정 제어 | 매일 / 요일 / 1회 일정으로 장비 제어, 재기동 시 놓친 일정 따라잡기 |
| 알람 | 센서 임계치 위반 감지, 미확인 알람 배지 및 일괄 확인 |
| 제어 이력 | 수동·자동·일정 제어 전부를 `control_log` 에 기록 |
| 차트 | 센서별 최근 6시간/12시간/24시간/7일 시계열(구간 평균 다운샘플링) |
| 요약 | 온실·센서·자동제어·일정제어 수, 금일 평균 기온·습도(전일 대비 추세)·강수·일사량 |

## 빠른 시작

```bash
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt

python -m app.cli initdb              # 스키마 생성 + 기준정보 적재
python -m app.cli seed --hours 24     # 차트용 과거 계측값/알람 생성(데모)
python -m app.cli serve               # http://localhost:8000
```

브라우저에서 <http://localhost:8000> 을 열면 대시보드가 표시됩니다.
데모 계정은 `evk0402 / smartfarm` 입니다.

## 구성

```
app/
  main.py             FastAPI 앱, 제어 엔진 기동/종료
  api.py              REST 엔드포인트
  cli.py              initdb / seed / tick / run / status / serve
  db.py               SQLite 접근 계층(커넥션, 트랜잭션, 스키마 적재)
  domain.py           제어 동작·상태 라벨 등 도메인 상수
  models.py           요청 스키마(pydantic)
  security.py         pbkdf2-sha256 비밀번호 해시
  timeutil.py         UTC 저장 / 사업장 표준시 표시
  repositories/       테이블별 SQL (sensors, devices, automation, schedules, ...)
  services/
    control.py        모든 제어의 단일 진입점 + 이력 기록
    automation.py     조건 평가 및 자동 제어 실행
    scheduler.py      일정 도래 판정 및 실행
    alarms.py         임계치 평가 및 알람 생성
    simulator.py      센서/기상 시뮬레이터(설비 연동 전 대체)
    dashboard.py      화면 1장을 구성하는 조회 서비스
    engine.py         tick 루프(수집 → 알람 → 자동 → 일정 → 보관정리)
sql/
  schema.sql          테이블·인덱스·뷰 정의
  seed.sql            사업장/센서/장비/규칙 기준정보
web/                  대시보드 화면(HTML/CSS/Vanilla JS, 캔버스 차트)
tests/                pytest 테스트
```

### 제어 엔진 tick

`ControlEngine.tick()` 이 한 주기에 하는 일:

1. 센서·기상 수집 (`SIMULATOR=0` 이면 외부에서 적재된 값을 그대로 사용)
2. `alarm_threshold` 평가 → 위반 시 `alarm` 생성(동일 임계치 60초 쿨다운)
3. `automation_rule` 평가 → 조건 충족 & 상태가 다르면 제어(규칙별 쿨다운)
4. 도래한 `schedule_rule` 실행 (최대 1시간까지 놓친 일정 따라잡기)
5. 보관기간(기본 30일)이 지난 계측값 정리 — 하루 1회

기본 주기는 10초이며 `SMARTFARM_TICK_SECONDS` 로 조정합니다.

## 데이터 모델

주요 테이블 (`sql/schema.sql`):

- `site`, `house` — 사업장과 동
- `sensor`, `sensor_reading` — 센서 정의와 시계열 계측값 (+ 최신값 뷰 `v_sensor_latest`)
- `device` — 제어 장비(`onoff` / `openclose` / `level`)
- `automation_rule`, `automation_condition` — 규칙과 조건(AND/OR 결합)
- `schedule_rule` — 매일/요일/1회 일정
- `control_log` — 모든 제어 이력(수동/자동/일정/시스템)
- `alarm_threshold`, `alarm` — 임계치와 발생 알람
- `notice`, `weather_current`, `weather_forecast`, `app_user`

시각은 UTC ISO-8601(`YYYY-MM-DDTHH:MM:SSZ`)로 저장하고, 화면과 일정 판정은
사업장 표준시(`site.timezone`, 기본 `Asia/Seoul`)로 변환합니다.

## REST API

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/api/dashboard` | 화면 전체 스냅샷 |
| GET | `/api/health` | 시스템 상태(센서 수신 지연 감지) |
| GET | `/api/sensors` | 외부/내부 센서 최신값 |
| GET | `/api/sensors/{id}/readings?range=6h\|12h\|24h\|7d` | 시계열(구간 평균) + 통계 |
| GET | `/api/devices` | 장비 목록 |
| POST | `/api/devices/{id}/control` | 수동 제어 `{"action":"open"}` |
| POST | `/api/devices/{id}/toggle` | 상태 반전 |
| GET/POST | `/api/automations` | 자동 제어 조회/등록 |
| PATCH/DELETE | `/api/automations/{id}` | 사용여부 변경 / 삭제 |
| GET/POST | `/api/schedules` | 일정 제어 조회/등록 |
| PATCH/DELETE | `/api/schedules/{id}` | 사용여부 변경 / 삭제 |
| GET | `/api/alarms` | 알람 목록 및 미확인 수 |
| POST | `/api/alarms/ack-all` | 알람 일괄 확인 |
| GET | `/api/logs` | 제어 이력 |
| GET | `/api/notices`, `/api/weather` | 공지 / 기상 |
| GET/POST | `/api/engine/status`, `/api/engine/tick` | 엔진 상태 / 즉시 1회 실행 |
| POST | `/api/auth/login` | 로그인 검증 |

`/docs` 에서 OpenAPI 문서를 볼 수 있습니다.

## 설정 (환경변수)

| 변수 | 기본값 | 설명 |
| --- | --- | --- |
| `SMARTFARM_DB_PATH` | `data/smartfarm.db` | SQLite 파일 경로 |
| `SMARTFARM_TZ` | `Asia/Seoul` | 표시/일정 기준 표준시 |
| `SMARTFARM_HOST` / `SMARTFARM_PORT` | `0.0.0.0` / `8000` | 웹 서버 바인딩 |
| `SMARTFARM_ENGINE` | `1` | 제어 엔진 사용 여부 |
| `SMARTFARM_TICK_SECONDS` | `10` | 엔진 주기(초) |
| `SMARTFARM_SIMULATOR` | `1` | 센서 시뮬레이터 사용 여부 |
| `SMARTFARM_READING_RETENTION_DAYS` | `30` | 계측값 보관 일수 |

## 실제 설비 연동

시뮬레이터는 개발·데모용입니다. 실제 설비를 붙일 때는

1. `SMARTFARM_SIMULATOR=0` 으로 두어 시뮬레이션을 끄고,
2. 수집 프로그램(PLC/Modbus/LoRa 게이트웨이 등)이
   `sensor_repo.insert_reading(...)` 또는 `INSERT INTO sensor_reading` 으로 계측값을 적재하고,
3. `ControlService.execute()` 에서 상태 저장 직후 장비 드라이버 호출을 추가하면 됩니다.

제어·이력·알람 로직은 그대로 재사용됩니다.

## 테스트

```bash
pip install -r requirements-dev.txt
python -m pytest
```

제어 규칙(조건 평가·쿨다운), 일정 판정(매일/요일/따라잡기), 알람 임계치,
스키마 제약(외래키·연쇄삭제), REST API 를 포함해 56개 테스트가 있습니다.
