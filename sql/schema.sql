-- =====================================================================
-- 스마트팜 관제 시스템 (SmartFarm) - 데이터베이스 스키마
-- Target: SQLite 3.35+  (표준 SQL 위주로 작성, 이식성 고려)
-- =====================================================================

PRAGMA foreign_keys = ON;

-- ---------------------------------------------------------------------
-- 사용자
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS app_user (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    username      TEXT    NOT NULL UNIQUE,
    display_name  TEXT    NOT NULL,
    password_hash TEXT    NOT NULL,
    role          TEXT    NOT NULL DEFAULT 'operator'
                  CHECK (role IN ('admin', 'operator', 'viewer')),
    created_at    TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

-- ---------------------------------------------------------------------
-- 사업장(농장) / 온실(동)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS site (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    code        TEXT    NOT NULL UNIQUE,
    name        TEXT    NOT NULL,
    timezone    TEXT    NOT NULL DEFAULT 'Asia/Seoul',
    latitude    REAL,
    longitude   REAL,
    created_at  TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE TABLE IF NOT EXISTS house (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    site_id    INTEGER NOT NULL REFERENCES site(id) ON DELETE CASCADE,
    name       TEXT    NOT NULL,              -- 예: 1동, 2동
    crop       TEXT,                          -- 재배 작물
    sort_order INTEGER NOT NULL DEFAULT 0,
    UNIQUE (site_id, name)
);

-- ---------------------------------------------------------------------
-- 센서 / 계측값
--   scope: internal(내부 센서, 동 소속) | external(외부 센서, 사업장 소속)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS sensor (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    site_id      INTEGER NOT NULL REFERENCES site(id) ON DELETE CASCADE,
    house_id     INTEGER          REFERENCES house(id) ON DELETE CASCADE,
    code         TEXT    NOT NULL,            -- 예: EXT_TEMP, H1_TEMP1
    name         TEXT    NOT NULL,            -- 예: 외부온도, 온도1
    sensor_type  TEXT    NOT NULL
                 CHECK (sensor_type IN ('temperature', 'humidity', 'soil_temperature',
                                        'soil_moisture', 'ec', 'ph', 'co2', 'rain',
                                        'wind_speed', 'wind_direction', 'solar')),
    scope        TEXT    NOT NULL DEFAULT 'internal'
                 CHECK (scope IN ('internal', 'external')),
    unit         TEXT    NOT NULL DEFAULT '',
    value_kind   TEXT    NOT NULL DEFAULT 'numeric'
                 CHECK (value_kind IN ('numeric', 'state')),   -- state: 감우(비/비안옴)
    min_value    REAL,
    max_value    REAL,
    sort_order   INTEGER NOT NULL DEFAULT 0,
    is_active    INTEGER NOT NULL DEFAULT 1,
    UNIQUE (site_id, code),
    CHECK (scope = 'external' OR house_id IS NOT NULL)
);

CREATE TABLE IF NOT EXISTS sensor_reading (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    sensor_id   INTEGER NOT NULL REFERENCES sensor(id) ON DELETE CASCADE,
    measured_at TEXT    NOT NULL,             -- ISO-8601 UTC
    value       REAL    NOT NULL,             -- state 센서는 0/1 로 저장
    state_text  TEXT                          -- 예: '비안옴', '비내림'
);

CREATE INDEX IF NOT EXISTS ix_reading_sensor_time
    ON sensor_reading (sensor_id, measured_at DESC);

-- 센서별 최신 계측값
CREATE VIEW IF NOT EXISTS v_sensor_latest AS
SELECT  s.id            AS sensor_id,
        s.site_id       AS site_id,
        s.house_id      AS house_id,
        s.code          AS code,
        s.name          AS name,
        s.sensor_type   AS sensor_type,
        s.scope         AS scope,
        s.unit          AS unit,
        s.value_kind    AS value_kind,
        s.sort_order    AS sort_order,
        r.value         AS value,
        r.state_text    AS state_text,
        r.measured_at   AS measured_at
FROM sensor s
LEFT JOIN sensor_reading r
       ON r.id = (SELECT r2.id
                    FROM sensor_reading r2
                   WHERE r2.sensor_id = s.id
                   ORDER BY r2.measured_at DESC, r2.id DESC
                   LIMIT 1)
WHERE s.is_active = 1;

-- ---------------------------------------------------------------------
-- 제어 장비
--   control_kind: onoff(켜짐/꺼짐) | openclose(열림/닫힘) | level(단계)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS device (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    house_id     INTEGER NOT NULL REFERENCES house(id) ON DELETE CASCADE,
    code         TEXT    NOT NULL,
    name         TEXT    NOT NULL,            -- 예: 조명, 경보기, 선풍기, PC
    device_type  TEXT    NOT NULL
                 CHECK (device_type IN ('light', 'fan', 'alarm', 'pc', 'window',
                                        'curtain', 'pump', 'heater', 'switch')),
    control_kind TEXT    NOT NULL DEFAULT 'onoff'
                 CHECK (control_kind IN ('onoff', 'openclose', 'level')),
    state        TEXT    NOT NULL DEFAULT 'off',
    level        INTEGER NOT NULL DEFAULT 0,
    is_quick     INTEGER NOT NULL DEFAULT 0,  -- 빠른 제어 패널 노출 여부
    sort_order   INTEGER NOT NULL DEFAULT 0,
    is_active    INTEGER NOT NULL DEFAULT 1,
    updated_at   TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
    UNIQUE (house_id, code)
);

-- ---------------------------------------------------------------------
-- 자동 제어(조건 기반)
--   조건은 automation_condition 에 행 단위로 저장하고 logic_op 로 결합한다.
--   예) 감우 = 비안옴 | 온도1 > 30
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS automation_rule (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    house_id       INTEGER NOT NULL REFERENCES house(id) ON DELETE CASCADE,
    device_id      INTEGER NOT NULL REFERENCES device(id) ON DELETE CASCADE,
    name           TEXT    NOT NULL,
    action         TEXT    NOT NULL
                   CHECK (action IN ('on', 'off', 'open', 'close', 'stop')),
    logic_op       TEXT    NOT NULL DEFAULT 'AND'
                   CHECK (logic_op IN ('AND', 'OR')),
    cooldown_sec   INTEGER NOT NULL DEFAULT 60,
    enabled        INTEGER NOT NULL DEFAULT 1,
    last_fired_at  TEXT,
    sort_order     INTEGER NOT NULL DEFAULT 0,
    created_at     TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

CREATE TABLE IF NOT EXISTS automation_condition (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    rule_id    INTEGER NOT NULL REFERENCES automation_rule(id) ON DELETE CASCADE,
    sensor_id  INTEGER NOT NULL REFERENCES sensor(id) ON DELETE CASCADE,
    operator   TEXT    NOT NULL
               CHECK (operator IN ('>', '>=', '<', '<=', '=', '!=')),
    value_num  REAL,
    value_text TEXT,
    seq        INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS ix_condition_rule ON automation_condition (rule_id, seq);

-- ---------------------------------------------------------------------
-- 일정 제어(시간 기반)
--   schedule_type: daily(매일) | weekly(요일) | once(1회)
--   days_of_week: '0,1,2' (0=월 ... 6=일)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS schedule_rule (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    house_id      INTEGER NOT NULL REFERENCES house(id) ON DELETE CASCADE,
    device_id     INTEGER NOT NULL REFERENCES device(id) ON DELETE CASCADE,
    name          TEXT    NOT NULL,
    action        TEXT    NOT NULL
                  CHECK (action IN ('on', 'off', 'open', 'close', 'stop')),
    schedule_type TEXT    NOT NULL DEFAULT 'daily'
                  CHECK (schedule_type IN ('daily', 'weekly', 'once')),
    run_time      TEXT    NOT NULL,           -- 'HH:MM' (사업장 표준시)
    run_date      TEXT,                       -- once 전용 'YYYY-MM-DD'
    days_of_week  TEXT,                       -- weekly 전용
    duration_min  INTEGER,                    -- 지정 시 종료 동작 자동 예약
    enabled       INTEGER NOT NULL DEFAULT 1,
    last_run_at   TEXT,
    sort_order    INTEGER NOT NULL DEFAULT 0,
    created_at    TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now'))
);

-- ---------------------------------------------------------------------
-- 제어 이력
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS control_log (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id    INTEGER NOT NULL REFERENCES device(id) ON DELETE CASCADE,
    action       TEXT    NOT NULL,
    source       TEXT    NOT NULL
                 CHECK (source IN ('manual', 'auto', 'schedule', 'system')),
    rule_id      INTEGER,                     -- automation_rule / schedule_rule id
    actor        TEXT,                        -- 수동 제어 사용자
    prev_state   TEXT,
    next_state   TEXT,
    result       TEXT    NOT NULL DEFAULT 'success'
                 CHECK (result IN ('success', 'failed', 'skipped')),
    message      TEXT,
    created_at   TEXT    NOT NULL
);

CREATE INDEX IF NOT EXISTS ix_control_log_time ON control_log (created_at DESC);

-- ---------------------------------------------------------------------
-- 알람 (임계치 위반)
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS alarm_threshold (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    sensor_id  INTEGER NOT NULL REFERENCES sensor(id) ON DELETE CASCADE,
    level      TEXT    NOT NULL DEFAULT 'warning'
               CHECK (level IN ('info', 'warning', 'critical')),
    operator   TEXT    NOT NULL CHECK (operator IN ('>', '>=', '<', '<=', '=', '!=')),
    value_num  REAL    NOT NULL,
    message    TEXT,
    enabled    INTEGER NOT NULL DEFAULT 1
);

CREATE TABLE IF NOT EXISTS alarm (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    sensor_id       INTEGER NOT NULL REFERENCES sensor(id) ON DELETE CASCADE,
    threshold_id    INTEGER          REFERENCES alarm_threshold(id) ON DELETE SET NULL,
    level           TEXT    NOT NULL DEFAULT 'warning'
                    CHECK (level IN ('info', 'warning', 'critical')),
    value           REAL,
    message         TEXT    NOT NULL,
    occurred_at     TEXT    NOT NULL,
    acknowledged_at TEXT
);

CREATE INDEX IF NOT EXISTS ix_alarm_time ON alarm (occurred_at DESC);

-- ---------------------------------------------------------------------
-- 공지사항
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS notice (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    site_id      INTEGER          REFERENCES site(id) ON DELETE CASCADE,
    category     TEXT    NOT NULL DEFAULT '공지'
                 CHECK (category IN ('공지', '안내', '점검')),
    title        TEXT    NOT NULL,
    body         TEXT,
    published_at TEXT    NOT NULL,
    is_pinned    INTEGER NOT NULL DEFAULT 0
);

-- ---------------------------------------------------------------------
-- 기상 정보
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weather_current (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    site_id       INTEGER NOT NULL REFERENCES site(id) ON DELETE CASCADE,
    observed_at   TEXT    NOT NULL,
    temperature   REAL,
    humidity      REAL,
    condition     TEXT,                        -- 맑음/흐림/비 ...
    precipitation TEXT,                        -- 강수없음 / 1.2mm
    wind_speed    REAL,
    wind_dir      TEXT,
    UNIQUE (site_id, observed_at)
);

CREATE TABLE IF NOT EXISTS weather_forecast (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    site_id       INTEGER NOT NULL REFERENCES site(id) ON DELETE CASCADE,
    forecast_date TEXT    NOT NULL,            -- 'YYYY-MM-DD'
    condition     TEXT,
    temp_min      REAL,
    temp_max      REAL,
    UNIQUE (site_id, forecast_date)
);
