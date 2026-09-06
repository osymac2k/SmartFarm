-- =====================================================================
-- 스마트팜 관제 시스템 - 기준정보(마스터) 시드 데이터
--   * 시계열(센서 계측/기상/알람)은 scripts 시드 명령에서 생성한다.
--   * 데모 계정: evk0402 / smartfarm
-- =====================================================================

PRAGMA foreign_keys = ON;

INSERT OR IGNORE INTO app_user (id, username, display_name, password_hash, role) VALUES
    (1, 'evk0402', '관리자', 'pbkdf2_sha256$120000$7f3a9c1b5e2d4086$2ac383e5b0e73f7d5db4d8273038ca4c4d28befc8a6aca70b317f3b999e54cc7', 'admin');

INSERT OR IGNORE INTO site (id, code, name, timezone, latitude, longitude) VALUES
    (1, 'DAON-HQ', '다온정보기술 사무실', 'Asia/Seoul', 35.8242, 127.1480);

INSERT OR IGNORE INTO house (id, site_id, name, crop, sort_order) VALUES
    (1, 1, '1동', '토마토', 1);

-- ---------------------------------------------------------------------
-- 센서 (외부 3 + 내부 5 = 8)
-- ---------------------------------------------------------------------
INSERT OR IGNORE INTO sensor
    (id, site_id, house_id, code, name, sensor_type, scope, unit, value_kind, min_value, max_value, sort_order) VALUES
    (1, 1, NULL, 'EXT_TEMP',  '외부온도', 'temperature',      'external', '°C', 'numeric', -20, 50,  1),
    (2, 1, NULL, 'EXT_HUMI',  '외부습도', 'humidity',         'external', '%',  'numeric',   0, 100, 2),
    (3, 1, NULL, 'EXT_RAIN',  '감우',     'rain',             'external', '',   'state',     0, 1,   3),
    (4, 1, 1,    'H1_TEMP1',  '온도1',    'temperature',      'internal', '°C', 'numeric', -20, 60,  1),
    (5, 1, 1,    'H1_HUMI1',  '습도1',    'humidity',         'internal', '%',  'numeric',   0, 100, 2),
    (6, 1, 1,    'H1_STEMP',  '지온',     'soil_temperature', 'internal', '°C', 'numeric',  -5, 50,  3),
    (7, 1, 1,    'H1_SMOIS',  '지습',     'soil_moisture',    'internal', '',   'numeric',   0, 200, 4),
    (8, 1, 1,    'H1_EC',     'EC',       'ec',               'internal', 'dS/m','numeric',  0, 10,  5);

-- ---------------------------------------------------------------------
-- 제어 장비
-- ---------------------------------------------------------------------
INSERT OR IGNORE INTO device
    (id, house_id, code, name, device_type, control_kind, state, is_quick, sort_order) VALUES
    (1, 1, 'LIGHT',    '조명',        'light',  'openclose', 'closed', 1, 1),
    (2, 1, 'ALARM',    '경보기',      'alarm',  'openclose', 'open',   1, 2),
    (3, 1, 'PC',       'PC',          'pc',     'openclose', 'open',   1, 3),
    (4, 1, 'FAN',      '선풍기',      'fan',    'openclose', 'closed', 1, 4),
    (5, 1, 'LIGHT_SW', '조명(스위치)', 'switch', 'onoff',     'off',    0, 5);

-- ---------------------------------------------------------------------
-- 자동 제어 (7건)
-- ---------------------------------------------------------------------
INSERT OR IGNORE INTO automation_rule
    (id, house_id, device_id, name, action, logic_op, cooldown_sec, enabled, sort_order) VALUES
    (1, 1, 1, '조명',   'open',  'OR',  120, 1, 1),
    (2, 1, 1, '조명',   'close', 'AND', 120, 1, 2),
    (3, 1, 1, '조명',   'close', 'AND', 120, 1, 3),
    (4, 1, 2, '경보기', 'open',  'OR',  180, 1, 4),
    (5, 1, 4, '선풍기', 'open',  'AND', 300, 1, 5),
    (6, 1, 4, '선풍기', 'close', 'AND', 300, 1, 6),
    (7, 1, 3, 'PC',     'open',  'AND', 600, 1, 7);

INSERT OR IGNORE INTO automation_condition (id, rule_id, sensor_id, operator, value_num, value_text, seq) VALUES
    -- 1) 감우 = 비안옴 | 온도1 > 30  → 조명 열림
    (1, 1, 3, '=', 0,    '비안옴', 1),
    (2, 1, 4, '>', 30,   NULL,     2),
    -- 2) 온도1 < 10 → 조명 닫힘
    (3, 2, 4, '<', 10,   NULL,     1),
    -- 3) 감우 = 비내림 → 조명 닫힘
    (4, 3, 3, '=', 1,    '비내림', 1),
    -- 4) 감우 = 비안옴 | 온도1 > 20 → 경보기 열림
    (5, 4, 3, '=', 0,    '비안옴', 1),
    (6, 4, 4, '>', 20,   NULL,     2),
    -- 5) 온도1 > 28 → 선풍기 열림
    (7, 5, 4, '>', 28,   NULL,     1),
    -- 6) 온도1 < 18 → 선풍기 닫힘
    (8, 6, 4, '<', 18,   NULL,     1),
    -- 7) 습도1 > 85 → PC 열림
    (9, 7, 5, '>', 85,   NULL,     1);

-- ---------------------------------------------------------------------
-- 일정 제어 (19건)
-- ---------------------------------------------------------------------
INSERT OR IGNORE INTO schedule_rule
    (id, house_id, device_id, name, action, schedule_type, run_time, days_of_week, enabled, sort_order) VALUES
    ( 1, 1, 1, '조명',        'close', 'daily',  '10:55', NULL,      1,  1),
    ( 2, 1, 4, '선풍기',      'stop',  'daily',  '11:08', NULL,      1,  2),
    ( 3, 1, 5, '조명(스위치)', 'stop',  'daily',  '11:57', NULL,      1,  3),
    ( 4, 1, 1, '조명',        'stop',  'daily',  '12:53', NULL,      1,  4),
    ( 5, 1, 1, '조명',        'open',  'daily',  '06:00', NULL,      1,  5),
    ( 6, 1, 1, '조명',        'close', 'daily',  '19:30', NULL,      1,  6),
    ( 7, 1, 4, '선풍기',      'open',  'daily',  '13:00', NULL,      1,  7),
    ( 8, 1, 4, '선풍기',      'close', 'daily',  '15:30', NULL,      1,  8),
    ( 9, 1, 3, 'PC',          'open',  'daily',  '08:30', NULL,      1,  9),
    (10, 1, 3, 'PC',          'close', 'daily',  '18:00', NULL,      1, 10),
    (11, 1, 2, '경보기',      'close', 'daily',  '07:00', NULL,      1, 11),
    (12, 1, 2, '경보기',      'open',  'daily',  '20:00', NULL,      1, 12),
    (13, 1, 5, '조명(스위치)', 'on',    'daily',  '05:30', NULL,      1, 13),
    (14, 1, 5, '조명(스위치)', 'off',   'daily',  '21:00', NULL,      1, 14),
    (15, 1, 4, '선풍기',      'open',  'weekly', '14:00', '0,2,4',   1, 15),
    (16, 1, 4, '선풍기',      'close', 'weekly', '16:00', '0,2,4',   1, 16),
    (17, 1, 1, '조명',        'open',  'weekly', '09:00', '5,6',     1, 17),
    (18, 1, 1, '조명',        'close', 'weekly', '17:00', '5,6',     0, 18),
    (19, 1, 3, 'PC',          'stop',  'daily',  '23:50', NULL,      0, 19);

-- ---------------------------------------------------------------------
-- 알람 임계치
-- ---------------------------------------------------------------------
INSERT OR IGNORE INTO alarm_threshold (id, sensor_id, level, operator, value_num, message, enabled) VALUES
    (1, 4, 'warning',  '>',  25.5, '온도1 상한 초과',   1),
    (2, 4, 'critical', '>',  35.0, '온도1 위험 수준',   1),
    (3, 4, 'warning',  '<',   8.0, '온도1 하한 미만',   1),
    (4, 5, 'warning',  '>',  90.0, '습도1 상한 초과',   1),
    (5, 8, 'warning',  '>',   3.5, 'EC 상한 초과',      1),
    (6, 1, 'info',     '>',  35.0, '외부온도 폭염 주의', 1);

-- ---------------------------------------------------------------------
-- 공지사항
-- ---------------------------------------------------------------------
INSERT OR IGNORE INTO notice (id, site_id, category, title, body, published_at, is_pinned) VALUES
    (1, 1, '안내', '기상정보 서비스 안내', '기상청 단기예보 연동으로 사업장 좌표 기준 기상정보를 제공합니다.', '2026-08-04T00:00:00Z', 1),
    (2, 1, '공지', '칠월, 밭에 스며들다',   '여름철 관수 일정 및 고온기 환경관리 요령 안내입니다.',            '2026-07-20T00:00:00Z', 0);
