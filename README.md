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
| 일정 제어 | 매일 / 요일 / 1회 일정으로 장비 제어, 지속 시간 뒤 자동 종료, 재기동 시 놓친 일정 따라잡기 |
| 로그인 | 조회는 누구나, 장비 제어와 설정 변경은 로그인한 사용자만 |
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
장비를 제어하려면 오른쪽 위에서 로그인합니다. 데모 계정은 `evk0402 / smartfarm` 입니다.

### 다른 기기에서 접속하기

기본 설정에서는 서버를 실행한 컴퓨터에서만 접속할 수 있습니다. 데모 비밀번호는 이 저장소에
공개되어 있으므로, 휴대폰이나 다른 PC 에서 쓰려면 **먼저 비밀번호를 바꾸세요.**

```bash
python -m app.cli set-password                    # evk0402 계정의 새 비밀번호 입력
SMARTFARM_HOST=0.0.0.0 python -m app.cli serve    # 같은 네트워크의 기기에서 접속 허용
```

통신은 암호화되지 않은 http 입니다. 농장 내부망에서만 쓰고, 인터넷에 공개하려면 https 를
처리하는 프록시(nginx 등)를 앞에 두세요.

## 구성

```
app/
  main.py             FastAPI 앱, 제어 엔진 기동/종료
  api.py              REST 엔드포인트
  auth.py             로그인 세션, 제어 권한
  cli.py              initdb / seed / tick / run / status / serve / set-password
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
    rules.py          자동·일정 제어 등록 검증
    alarms.py         임계치 평가 및 알람 생성
    simulator.py      센서/기상 시뮬레이터(설비 연동 전 대체)
    dashboard.py      화면 1장을 구성하는 조회 서비스
    engine.py         tick 루프(수집 → 알람 → 조건 판단 → 일정 → 자동 → 보관정리)
sql/
  schema.sql          테이블·인덱스 정의
  seed.sql            사업장/센서/장비/규칙 기준정보
web/                  대시보드 화면(HTML/CSS/Vanilla JS, 캔버스 차트)
tests/                pytest 테스트
```

### 제어 엔진 tick

`ControlEngine.tick()` 이 한 주기에 하는 일:

1. 센서·기상 수집 (`SMARTFARM_SIMULATOR=0` 이면 외부에서 적재된 값을 그대로 사용)
2. `alarm_threshold` 평가 → 위반 시 `alarm` 생성(동일 임계치 60초 쿨다운)
3. `automation_rule` 의 조건 평가
4. 도래한 `schedule_rule` 의 시작 동작과 `device_timer` 의 종료 동작 실행 (최대 1시간까지 놓친 일정 따라잡기)
5. 조건이 새로 충족된 `automation_rule` 의 장비 제어(규칙별 쿨다운)
6. 보관기간(기본 30일)이 지난 계측값 정리 — 1시간마다(많이 밀려 있으면 조금씩 나누어)

장비 한 대는 한 주기에 한 번만 움직입니다.

기본 주기는 10초이며 `SMARTFARM_TICK_SECONDS` 로 조정합니다.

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

## 데이터 모델

주요 테이블 (`sql/schema.sql`):

- `site`, `house` — 사업장과 동
- `sensor`, `sensor_reading` — 센서 정의와 시계열 계측값
- `device` — 제어 장비(`onoff` / `openclose` / `level`)
- `automation_rule`, `automation_condition` — 규칙과 조건(AND/OR 결합)
- `schedule_rule` — 매일/요일/1회 일정
- `device_timer` — 지속 시간이 끝났을 때 장비별로 할 동작
- `control_log` — 모든 제어 이력(수동/자동/일정/시스템)
- `alarm_threshold`, `alarm` — 임계치와 발생 알람
- `app_user`, `auth_session` — 계정과 로그인 세션
- `notice`, `weather_current`, `weather_forecast`

시각은 UTC ISO-8601(`YYYY-MM-DDTHH:MM:SSZ`)로 저장하고, 화면과 일정 판정은
사업장 표준시(`site.timezone`, 기본 `Asia/Seoul`)로 변환합니다.

## REST API

`GET` 은 로그인 없이 쓸 수 있습니다. 그 밖의 요청은 `/api/auth/login` 이 돌려준 토큰을
`Authorization: Bearer <토큰>` 헤더로 보내야 합니다. 오류는 `{"detail": "설명"}` 형태입니다.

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
| PATCH | `/api/automations/{id}/enabled` | 사용여부 변경 `{"enabled":true}` |
| DELETE | `/api/automations/{id}` | 삭제 |
| GET/POST | `/api/schedules` | 일정 제어 조회/등록 |
| PATCH | `/api/schedules/{id}/enabled` | 사용여부 변경 `{"enabled":true}` |
| DELETE | `/api/schedules/{id}` | 삭제 |
| GET | `/api/alarms` | 알람 목록 및 미확인 수 |
| POST | `/api/alarms/ack-all` | 알람 일괄 확인 |
| GET | `/api/logs` | 제어 이력 |
| GET | `/api/notices`, `/api/weather` | 공지 / 기상 |
| GET/POST | `/api/engine/status`, `/api/engine/tick` | 엔진 상태 / 즉시 1회 실행 |
| POST | `/api/auth/login`, `/api/auth/logout` | 로그인(토큰 발급) / 로그아웃 |
| GET | `/api/auth/me` | 로그인한 사용자 |

`/docs` 에서 OpenAPI 문서를 볼 수 있습니다.

## 설정 (환경변수)

| 변수 | 기본값 | 설명 |
| --- | --- | --- |
| `SMARTFARM_DB_PATH` | `data/smartfarm.db` | SQLite 파일 경로 |
| `SMARTFARM_TZ` | `Asia/Seoul` | 사업장 표준시(`site.timezone`)를 찾을 수 없을 때 쓰는 값 |
| `SMARTFARM_HOST` / `SMARTFARM_PORT` | `127.0.0.1` / `8000` | 웹 서버 주소. 다른 기기에서 접속하려면 `0.0.0.0` |
| `SMARTFARM_SESSION_HOURS` | `168` | 로그인 유지 시간 |
| `SMARTFARM_ENGINE` | `1` | 제어 엔진 사용 여부 |
| `SMARTFARM_TICK_SECONDS` | `10` | 엔진 주기(초) |
| `SMARTFARM_STALE_SECONDS` | `300` | 이보다 오래된 센서 값은 제어·알람에 쓰지 않음 |
| `SMARTFARM_MANUAL_HOLD_MINUTES` | `30` | 수동·일정 제어 뒤 반대되는 자동 제어 규칙을 쉬게 하는 시간(분) |
| `SMARTFARM_SIMULATOR` | `1` | 센서 시뮬레이터 사용 여부 |
| `SMARTFARM_READING_RETENTION_DAYS` | `30` | 계측값 보관 일수 |

## 실제 설비 연동

시뮬레이터는 개발·데모용입니다. 실제 설비를 붙일 때는

1. `SMARTFARM_SIMULATOR=0` 으로 두어 시뮬레이션을 끄고,
2. 수집 프로그램(PLC/Modbus/LoRa 게이트웨이 등)이
   `sensor_repo.insert_reading(...)` 또는 `INSERT INTO sensor_reading` 으로 계측값을 적재하고
   (`measured_at` 은 UTC 로 `2026-09-06T03:00:00Z` 형식, 감우는 1=비내림 / 0=비안옴),
3. `ControlService.send()` 에 장비 드라이버 호출을 넣습니다. 명령을 전달하지 못했으면 예외를 던지세요.
   응답을 기다리는 시간은 짧게(몇 초) 제한해야 다른 장비의 제어가 늦어지지 않습니다.

제어·이력·알람 로직은 그대로 재사용됩니다.

## 테스트

```bash
pip install -r requirements-dev.txt
python -m pytest
```

`tests/test_control_policy.py` 는 수동·자동·일정 제어가 부딪히는 상황을 시간을 흘려보내며 확인하고,
`tests/test_auth.py` 는 로그인 없이 상태를 바꿀 수 있는 요청이 없는지 확인합니다.
