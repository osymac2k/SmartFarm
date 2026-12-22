"""자동·일정·수동 제어가 부딪힐 때의 규칙.

실제 장비가 연결되는 부분이라 상황별로 시간을 흘려보내며 확인한다.
java/src/test/java/kr/smartfarm/ControlPolicyTest.java 와 같은 시나리오를 유지한다.
"""

from __future__ import annotations

from datetime import datetime, timedelta

import pytest

from app.db import Database
from app.repositories import automation as rule_repo
from app.repositories import devices as device_repo
from app.repositories import logs as log_repo
from app.repositories import schedules as schedule_repo
from app.repositories import timers as timer_repo
from app.services.alarms import AlarmService
from app.services.dashboard import DashboardService
from app.services.engine import ControlEngine
from app.timeutil import UTC, to_iso

LIGHT, FAN, SWITCH = 1, 4, 5
RAIN_SENSOR, TEMPERATURE_SENSOR = 3, 4
OPEN_WHEN_DRY_OR_HOT = 1


class Farm:
    """시계를 직접 움직이며 엔진을 돌리는 도우미. 시작 시각은 한국 시간 9월 6일(일) 12:00."""

    def __init__(self, db) -> None:
        self.db = db
        self.now = datetime(2026, 9, 6, 3, 0, tzinfo=UTC)
        self.engine = ControlEngine(db, simulate=False)
        db.execute("UPDATE schedule_rule SET enabled = 0")
        self.weather(raining=False, temperature=22.0)
        self.dead: set[int] = set()              # 값을 보내지 않는 센서

    def weather(self, raining: bool, temperature: float) -> None:
        self.raining, self.temperature = raining, temperature

    def sense(self) -> None:
        at = to_iso(self.now)
        rows = [(3, at, float(self.raining), None), (4, at, self.temperature, None), (5, at, 50.0, None)]
        self.db.execute_many(
            "INSERT INTO sensor_reading (sensor_id, measured_at, value, state_text) VALUES (?, ?, ?, ?)",
            [row for row in rows if row[0] not in self.dead],
        )

    def tick(self, sense: bool = True) -> None:
        if sense:
            self.sense()
        self.engine.tick(self.now)

    def run(self, minutes: float, sense: bool = True) -> None:
        step = 10 if minutes < 30 else 30       # 긴 구간은 주기를 늘려 빠르게 확인한다
        for _ in range(int(minutes * 60 / step)):
            self.now += timedelta(seconds=step)
            self.tick(sense)

    def manual(self, device_id: int, action: str) -> None:
        self.engine.control.execute(device_id, action, source="manual", now_iso=to_iso(self.now))

    def schedule(self, device_id: int, action: str, run_time: str, **extra) -> int:
        schedule_id = schedule_repo.create_schedule(self.db, 1, device_id, "시험", action, run_time, **extra)
        self.db.execute("UPDATE schedule_rule SET created_at = ? WHERE id = ?", (to_iso(self.now), schedule_id))
        return schedule_id

    def state(self, device_id: int) -> str:
        return device_repo.get_device(self.db, device_id)["state"]

    def rule(self, device_id: int, action: str, sensor_id: int, operator: str, value: float) -> int:
        condition = {"sensor_id": sensor_id, "operator": operator, "value_num": value}
        return rule_repo.create_rule(self.db, 1, device_id, "시험", action, conditions=[condition])

    def switches(self, device_id: int) -> int:
        logs = log_repo.list_logs(self.db, limit=5000, device_id=device_id)
        return sum(log["result"] == "success" for log in logs)


@pytest.fixture()
def db():
    """시간을 많이 흘려보내므로 메모리 DB 를 쓴다."""
    database = Database(":memory:")
    database.init_schema()
    database.load_seed()
    return database


@pytest.fixture()
def farm(db) -> Farm:
    return Farm(db)


def _fail(device, action):
    """응답하지 않는 장비."""
    raise TimeoutError("응답 없음")


# -- 수동 제어와 자동 제어 ----------------------------------------------------
def test_manual_control_is_not_undone_while_condition_stays_true(farm):
    farm.run(1)
    assert farm.state(LIGHT) == "open"          # 감우 = 비안옴 → 열림

    farm.manual(LIGHT, "close")
    farm.run(180)
    assert farm.state(LIGHT) == "closed"        # 조건이 계속 충족돼 있어도 되돌리지 않는다


def test_new_condition_overrides_earlier_manual_control(farm):
    farm.run(1)
    farm.manual(LIGHT, "open")
    farm.weather(raining=True, temperature=22.0)
    farm.run(1)
    assert farm.state(LIGHT) == "closed"        # 비가 새로 내리면 바로 닫는다


def test_noise_around_threshold_does_not_undo_manual_control(farm):
    farm.weather(raining=False, temperature=28.5)
    farm.run(1)
    assert farm.state(FAN) == "open"            # 온도1 > 28 → 열림
    farm.manual(FAN, "close")
    for step in range(12):                      # 24분 동안 27.9 / 28.1 로 흔들린다
        farm.weather(raining=False, temperature=27.9 if step % 2 == 0 else 28.1)
        farm.run(2)
        assert farm.state(FAN) == "closed"
    farm.run(10)
    assert farm.state(FAN) == "open"            # 유지 시간(30분) 뒤에는 새 충족으로 본다


def test_long_outage_rearms_rule(farm):
    farm.weather(raining=False, temperature=33.0)
    farm.run(1)
    farm.manual(FAN, "close")
    farm.now += timedelta(hours=8)              # 서버가 꺼져 있던 동안 상황을 알 수 없다
    farm.run(1)
    assert farm.state(FAN) == "open"


def test_short_restart_keeps_manual_control(farm):
    farm.weather(raining=False, temperature=33.0)
    farm.run(1)
    farm.manual(FAN, "close")
    farm.now += timedelta(minutes=3)
    farm.engine = ControlEngine(farm.db, simulate=False)
    farm.run(2)
    assert farm.state(FAN) == "closed"


def test_reenabled_rule_acts_on_current_condition(farm):
    farm.run(1)
    farm.manual(LIGHT, "close")
    rule_repo.set_enabled(farm.db, OPEN_WHEN_DRY_OR_HOT, False)
    farm.run(1)
    rule_repo.set_enabled(farm.db, OPEN_WHEN_DRY_OR_HOT, True)
    farm.run(3)
    assert farm.state(LIGHT) == "open"


def test_close_command_does_not_silence_rain_rule(farm):
    farm.weather(raining=True, temperature=22.0)
    farm.run(1)
    farm.manual(LIGHT, "close")                    # 이미 닫혀 있는데 한 번 더 닫는다
    farm.weather(raining=False, temperature=22.0)
    farm.run(3)
    assert farm.state(LIGHT) == "open"
    farm.weather(raining=True, temperature=22.0)
    farm.run(3)
    assert farm.state(LIGHT) == "closed"           # 비가 다시 오면 기다리지 않고 닫는다


def test_later_command_also_stops_a_waiting_rule(farm):
    farm.weather(raining=False, temperature=29.0)
    farm.run(1)
    farm.manual(FAN, "close")                      # 12:31 까지 유지
    farm.weather(raining=False, temperature=27.5)
    farm.run(1)
    farm.weather(raining=False, temperature=29.0)
    farm.schedule(FAN, "close", "12:28")
    farm.run(60)
    assert farm.state(FAN) == "closed"             # 12:28 의 닫기가 12:31 에 뒤집히지 않는다


def test_unsupported_rule_from_older_version_is_ignored(farm):
    farm.db.execute(
        "INSERT INTO automation_rule (id, house_id, device_id, name, action) VALUES (90, 1, ?, '옛 규칙', 'off')", (FAN,)
    )
    farm.db.execute(
        "INSERT INTO automation_condition (rule_id, sensor_id, operator, value_num) VALUES (90, 4, '>', 0)"
    )
    farm.weather(raining=False, temperature=33.0)
    farm.run(1)
    assert farm.state(FAN) == "open"


# -- 서로 반대되는 규칙 --------------------------------------------------------
def test_closing_rule_wins_and_device_does_not_flap(farm):
    farm.weather(raining=True, temperature=31.0)   # 온도는 열림, 비는 닫힘을 요구
    farm.run(60)
    assert farm.state(LIGHT) == "closed"
    assert farm.switches(LIGHT) == 0


def test_overruled_rule_acts_when_conflict_ends(farm):
    farm.weather(raining=False, temperature=31.0)
    farm.run(3)
    farm.weather(raining=True, temperature=31.0)
    farm.run(3)
    assert farm.state(LIGHT) == "closed"
    farm.weather(raining=False, temperature=31.0)
    farm.run(3)
    assert farm.state(LIGHT) == "open"
    assert farm.switches(LIGHT) == 3


# -- 오래된 계측값 -------------------------------------------------------------
def test_stale_reading_does_not_switch_or_alarm(farm, reading):
    three_days_ago = to_iso(farm.now - timedelta(days=3))
    reading("H1_TEMP1", 40.0, measured_at=three_days_ago)
    farm.tick(sense=False)
    assert farm.switches(FAN) == 0
    assert AlarmService(farm.db).run_once(now_iso=to_iso(farm.now)) == []


def test_sensor_dropout_is_not_treated_as_condition_change(farm):
    farm.weather(raining=False, temperature=33.0)
    farm.run(1)
    farm.manual(FAN, "close")
    farm.dead = {TEMPERATURE_SENSOR}
    farm.run(4)
    farm.dead = set()
    farm.run(35)
    assert farm.state(FAN) == "closed"


def test_dead_rain_sensor_keeps_device_closed(farm):
    farm.weather(raining=True, temperature=31.0)
    farm.run(3)
    farm.schedule(LIGHT, "open", "12:20")
    farm.dead = {RAIN_SENSOR}                      # 비가 오는 중에 감우 센서가 끊겼다
    farm.run(60)
    assert farm.state(LIGHT) == "closed"
    farm.dead = set()
    farm.weather(raining=False, temperature=31.0)
    farm.run(3)
    assert farm.state(LIGHT) == "open"             # 비가 그친 것이 확인되면 연다


def test_unknown_closing_condition_does_not_block_opening(farm):
    farm.dead = {RAIN_SENSOR}                      # 한 번도 비가 확인된 적이 없다
    farm.weather(raining=False, temperature=31.0)
    farm.run(3)
    assert farm.state(LIGHT) == "open"


def test_future_or_broken_readings_do_not_hide_good_ones(farm, reading):
    reading("EXT_RAIN", 0.0, measured_at="2036-01-01T00:00:00Z")
    farm.manual(LIGHT, "open")
    farm.weather(raining=True, temperature=22.0)
    farm.run(1)
    assert farm.state(LIGHT) == "closed"

    reading("H1_TEMP1", "ERR", measured_at=to_iso(farm.now + timedelta(seconds=1)))
    farm.dead = {TEMPERATURE_SENSOR}
    farm.run(1)
    assert farm.state(FAN) == "closed"             # 'ERR' 를 0도로 읽거나 멈추지 않는다
    assert DashboardService(farm.db).sensors()["internal"][0]["sensors"][0]["display"] == "-"


def test_clock_jump_does_not_block_control(farm):
    farm.weather(raining=False, temperature=33.0)
    farm.now += timedelta(days=400)
    farm.run(1)
    farm.manual(FAN, "close")
    farm.now -= timedelta(days=400)                # 틀어졌던 시계가 바로잡혔다
    farm.schedule(SWITCH, "on", "12:05")
    farm.db.execute("UPDATE schedule_rule SET last_run_at = '2027-10-11T03:05:00Z' WHERE run_time = '12:05'")
    farm.run(8)
    assert (farm.state(FAN), farm.state(SWITCH)) == ("open", "on")


def test_health_reports_any_stale_sensor(db, reading):
    for code in ("EXT_TEMP", "EXT_HUMI", "EXT_RAIN", "H1_HUMI1", "H1_STEMP", "H1_SMOIS", "H1_EC"):
        reading(code, 1.0)
    reading("H1_TEMP1", 20.0, measured_at="2026-01-01T00:00:00Z")
    health = DashboardService(db).health()
    assert (health["state"], health["stale_sensors"]) == ("stale", ["온도1"])


def test_rain_value_without_text_triggers_rain_rule(farm):
    farm.manual(LIGHT, "open")
    farm.weather(raining=True, temperature=22.0)   # tick 은 state_text 없이 0/1 만 적재한다
    farm.run(1)
    assert farm.state(LIGHT) == "closed"


# -- 일정 제어 ----------------------------------------------------------------
def test_new_or_reenabled_schedule_ignores_past_time(farm):
    created = farm.schedule(SWITCH, "on", "11:40")          # 20분 전 시각으로 등록
    farm.run(1)
    assert farm.state(SWITCH) == "off"

    farm.db.execute("UPDATE schedule_rule SET created_at = '2020-01-01T00:00:00Z' WHERE id = ?", (created,))
    schedule_repo.set_enabled(farm.db, created, False, to_iso(farm.now))
    schedule_repo.set_enabled(farm.db, created, True, to_iso(farm.now))
    farm.run(1)
    assert farm.state(SWITCH) == "off"


def test_enabling_an_enabled_schedule_does_not_cancel_it(farm):
    schedule_id = farm.schedule(SWITCH, "on", "12:05")
    farm.now += timedelta(minutes=6)
    schedule_repo.set_enabled(farm.db, schedule_id, True, to_iso(farm.now))
    farm.run(1)
    assert farm.state(SWITCH) == "on"


def test_missed_schedules_end_in_the_latest_state(farm):
    farm.schedule(SWITCH, "off", "12:20")                   # 먼저 등록했지만 나중 시각
    farm.schedule(SWITCH, "on", "12:10")
    farm.now += timedelta(minutes=30)                       # 12:00~12:30 서버 중단
    farm.run(1)
    assert farm.state(SWITCH) == "off"
    assert farm.switches(SWITCH) == 0                       # 켰다 끄는 불필요한 동작도 없다


def test_scheduled_close_is_not_reopened_by_automation(farm):
    farm.run(1)
    farm.schedule(LIGHT, "close", "12:05")
    farm.run(120)
    assert farm.state(LIGHT) == "closed"


def test_schedule_does_not_open_against_closing_rule(farm):
    farm.weather(raining=True, temperature=22.0)
    farm.schedule(LIGHT, "open", "12:05", duration_min=10)
    farm.run(30)
    assert farm.state(LIGHT) == "closed"
    log = log_repo.list_logs(farm.db, limit=1, device_id=LIGHT)[0]
    assert log["result"] == "failed" and "감우 = 비내림" in log["message"]


def test_duration_ends_with_opposite_action(farm):
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.run(10)
    assert farm.state(SWITCH) == "on"
    farm.run(6)
    assert farm.state(SWITCH) == "off"
    assert farm.switches(SWITCH) == 2


def test_duration_survives_long_outage_and_disable(farm):
    schedule_id = farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.run(6)
    schedule_repo.set_enabled(farm.db, schedule_id, False, to_iso(farm.now))
    farm.now += timedelta(hours=5)
    farm.tick()
    assert farm.state(SWITCH) == "off"


def test_manual_off_is_not_reopened_by_duration_end(farm):
    farm.manual(SWITCH, "on")
    farm.schedule(SWITCH, "off", "12:05", duration_min=10)
    farm.run(6)
    farm.manual(SWITCH, "off")
    farm.run(20)
    assert farm.state(SWITCH) == "off"


@pytest.mark.parametrize("run_date", ["2026-02-30", "0001-01-01", "9999-12-31"])
def test_broken_schedule_does_not_stop_others(farm, run_date):
    farm.schedule(SWITCH, "off", "00:00", schedule_type="once", run_date=run_date)
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.run(6)
    assert farm.state(SWITCH) == "on"
    farm.run(10)
    assert farm.state(SWITCH) == "off"


def test_duration_of_a_stop_from_an_older_version_is_ignored(farm):
    farm.schedule(SWITCH, "stop", "12:05", duration_min=5)
    farm.schedule(SWITCH, "off", "12:05", duration_min=10)
    farm.manual(SWITCH, "on")
    farm.run(29)
    assert farm.state(SWITCH) == "off"
    assert farm.switches(SWITCH) == 2


def test_manual_command_keeps_pending_off(farm):
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.run(6)
    farm.manual(SWITCH, "on")                      # 켜져 있는데 한 번 더 켠다
    farm.run(12)
    assert farm.state(SWITCH) == "off"


@pytest.mark.parametrize("offset", [0, 3, 9])
def test_back_to_back_durations_run_to_the_last_end(farm, offset):
    farm.now += timedelta(seconds=offset)          # 확인 주기가 정각과 어긋나 있어도 같아야 한다
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.schedule(SWITCH, "on", "12:15", duration_min=10)
    farm.run(21)
    assert farm.state(SWITCH) == "on"
    farm.run(6)
    assert farm.state(SWITCH) == "off"


def test_shorter_overlapping_run_does_not_cut_the_longer_one(farm):
    farm.schedule(SWITCH, "on", "12:05", duration_min=60)
    farm.schedule(SWITCH, "on", "12:15", duration_min=5)
    farm.run(29)
    assert farm.state(SWITCH) == "on"
    farm.run(37)
    assert farm.state(SWITCH) == "off"


def test_open_ended_run_outlives_an_earlier_duration(farm):
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.schedule(SWITCH, "on", "12:10")
    farm.run(29)
    assert farm.state(SWITCH) == "on"


def test_all_day_duration_does_not_switch_off_its_next_run(farm):
    farm.now += timedelta(seconds=4)
    farm.schedule(SWITCH, "on", "12:05", duration_min=1440)
    farm.run(6)
    farm.now += timedelta(hours=23, minutes=55)
    farm.run(29)
    assert farm.state(SWITCH) == "on"


def test_end_of_a_cut_run_does_not_undo_a_manual_open(farm):
    farm.schedule(LIGHT, "open", "12:05", duration_min=20)
    farm.run(6)
    farm.weather(raining=True, temperature=22.0)
    farm.run(3)
    assert farm.state(LIGHT) == "closed"           # 비가 와서 실행이 끊겼다
    farm.manual(LIGHT, "open")
    farm.run(28)
    assert farm.state(LIGHT) == "open"             # 끊긴 실행의 종료 시각(12:25)에 다시 닫지 않는다


def test_superseded_start_leaves_no_end(farm):
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.schedule(SWITCH, "on", "12:20")
    farm.now += timedelta(minutes=30)
    farm.run(29)
    assert farm.state(SWITCH) == "on"              # 나중 일정에는 종료 시각이 없다


def test_late_reopening_is_dropped(farm):
    farm.manual(SWITCH, "on")
    farm.schedule(SWITCH, "off", "12:05", duration_min=10)
    farm.run(6)
    farm.now += timedelta(hours=3)
    farm.run(1)
    assert farm.state(SWITCH) == "off"


def test_reopening_works_on_time(farm):
    farm.manual(SWITCH, "on")
    farm.schedule(SWITCH, "off", "12:05", duration_min=10)
    farm.run(17)
    assert farm.state(SWITCH) == "on"


# -- 명령이 남긴 효과가 끝나는 시점 -------------------------------------------
def test_hold_ends_when_the_device_moves_again(farm):
    farm.weather(raining=True, temperature=22.0)
    farm.run(1)
    farm.manual(LIGHT, "open")                     # 비 규칙이 12:31 까지 쉰다
    farm.run(1)
    farm.manual(LIGHT, "close")
    farm.run(1)
    farm.weather(raining=False, temperature=22.0)
    farm.run(3)
    assert farm.state(LIGHT) == "open"             # 비가 그쳐 자동 제어가 열었다
    farm.weather(raining=True, temperature=22.0)
    farm.run(3)
    assert farm.state(LIGHT) == "closed"           # 취소된 열기 명령 때문에 비를 맞지 않는다


def test_close_command_during_rain_is_kept_after_the_rain(farm):
    farm.weather(raining=False, temperature=31.0)
    farm.run(1)
    farm.weather(raining=True, temperature=31.0)
    farm.run(2)
    farm.manual(LIGHT, "close")                    # 이미 비 때문에 닫혀 있지만 닫아 두라고 했다
    farm.run(2)
    farm.weather(raining=False, temperature=31.0)
    farm.db.execute("DELETE FROM automation_condition WHERE rule_id = 1 AND sensor_id = 3")  # 더우면 열림만 남긴다
    farm.run(120)
    assert farm.state(LIGHT) == "closed"


def test_level_device_off_agrees_with_closing_rule(farm):
    farm.db.execute("UPDATE device SET control_kind = 'level' WHERE id = ?", (LIGHT,))
    farm.weather(raining=True, temperature=22.0)
    farm.run(1)
    farm.manual(LIGHT, "off")                      # 화면은 단계 제어 장비에 켜짐/꺼짐을 보낸다
    farm.weather(raining=False, temperature=22.0)
    farm.run(3)
    farm.weather(raining=True, temperature=22.0)
    farm.run(3)
    assert farm.state(LIGHT) == "closed"


def test_last_command_decides_what_happens_after_the_rain(farm):
    farm.weather(raining=False, temperature=31.0)
    farm.run(1)
    farm.manual(LIGHT, "close")
    farm.run(1)
    farm.manual(LIGHT, "open")
    farm.weather(raining=True, temperature=31.0)
    farm.run(3)
    assert farm.state(LIGHT) == "closed"
    farm.weather(raining=False, temperature=31.0)
    farm.run(3)
    assert farm.state(LIGHT) == "open"             # 이미 취소된 닫기 명령에 묶이지 않는다


def test_repeated_command_does_not_shorten_the_hold(farm):
    farm.weather(raining=False, temperature=29.0)
    farm.run(1)
    farm.manual(FAN, "close")                      # 12:31 까지 유지
    farm.weather(raining=False, temperature=27.0)
    farm.run(4)
    farm.manual(FAN, "close")
    farm.run(1)
    farm.weather(raining=False, temperature=29.0)
    farm.run(20)
    assert farm.state(FAN) == "closed"


def test_waiting_rule_does_not_act_on_an_old_reading(farm):
    farm.weather(raining=False, temperature=29.0)
    farm.run(1)
    farm.manual(FAN, "close")                      # 12:31 까지 유지
    farm.weather(raining=False, temperature=27.0)
    farm.run(1)
    farm.weather(raining=False, temperature=29.0)
    farm.run(20)
    farm.dead = {TEMPERATURE_SENSOR}
    farm.run(60)
    assert farm.state(FAN) == "closed"


# -- 한 주기에 여러 제어가 겹칠 때 --------------------------------------------
def test_device_moves_at_most_once_per_tick(farm):
    farm.weather(raining=True, temperature=22.0)
    farm.run(1)
    before = farm.switches(LIGHT)
    farm.schedule(LIGHT, "close", "12:05")
    farm.now += timedelta(minutes=8)
    farm.weather(raining=False, temperature=22.0)  # 꺼져 있던 동안 비가 그치고 닫힘 일정도 지났다
    farm.tick()
    assert (farm.state(LIGHT), farm.switches(LIGHT)) == ("closed", before)


@pytest.mark.parametrize("durations", [(60, 10), (10, 60), (None, 10), (10, None)])
def test_same_time_runs_last_as_long_as_the_longest(farm, durations):
    for minutes in durations:
        farm.schedule(SWITCH, "on", "12:05", duration_min=minutes)
    farm.run(29)
    assert farm.state(SWITCH) == "on"
    farm.run(50)
    assert farm.state(SWITCH) == ("on" if None in durations else "off")
    assert farm.switches(SWITCH) == (1 if None in durations else 2)


@pytest.mark.parametrize("by", ["manual", "schedule", "rule"])
def test_run_that_was_cut_short_does_not_extend_later_runs(farm, by):
    farm.schedule(SWITCH, "on", "12:05", duration_min=60)
    farm.schedule(SWITCH, "on", "12:20", duration_min=5)
    if by == "schedule":
        farm.schedule(SWITCH, "off", "12:10")
    if by == "rule":
        farm.rule(SWITCH, "off", TEMPERATURE_SENSOR, ">", 40)
    farm.run(10)
    if by == "manual":
        farm.manual(SWITCH, "off")
    if by == "rule":
        farm.weather(raining=False, temperature=45.0)
    farm.run(5)
    assert farm.state(SWITCH) == "off"
    farm.weather(raining=False, temperature=22.0)
    farm.run(8)
    assert farm.state(SWITCH) == "on"
    farm.run(5)
    assert farm.state(SWITCH) == "off"             # 12:25. 끊긴 실행의 종료 시각(13:05)을 기다리지 않는다


@pytest.mark.parametrize(("minutes", "after", "switches"), [(5, "off", 2), (20, "off", 2), (2, "on", 4)])
def test_pause_resumes_only_while_the_run_lasts(farm, minutes, after, switches):
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.schedule(SWITCH, "off", "12:10", duration_min=minutes)
    farm.run(12.5)
    assert farm.state(SWITCH) == after
    farm.run(29)
    assert farm.state(SWITCH) == "off"             # 원래 실행이 끝날 시각을 넘겨 켜 두지 않는다
    assert farm.switches(SWITCH) == switches


def test_reopening_is_refused_while_a_closing_rule_holds(farm):
    farm.rule(SWITCH, "off", TEMPERATURE_SENSOR, ">", 40)
    farm.manual(SWITCH, "on")
    farm.schedule(SWITCH, "off", "12:05", duration_min=10)
    farm.run(8)
    farm.weather(raining=False, temperature=45.0)
    farm.run(10)
    farm.weather(raining=False, temperature=22.0)
    farm.run(28)
    assert farm.state(SWITCH) == "off"             # 거부된 '다시 켜기'를 나중에 실행하지도 않는다
    assert [log["result"] for log in log_repo.list_logs(farm.db, device_id=SWITCH)].count("failed") == 1


def test_manual_on_during_a_pause_cancels_the_resume(farm):
    farm.manual(SWITCH, "on")
    farm.schedule(SWITCH, "off", "12:05", duration_min=10)
    farm.run(6)
    assert farm.state(SWITCH) == "off"
    farm.manual(SWITCH, "on")
    assert timer_repo.list_timers(farm.db) == []


@pytest.mark.parametrize("ended_by", ["manual", "rule", "refused", "outage", "unresponsive"])
def test_pause_does_not_revive_a_run_that_is_over(farm, monkeypatch, ended_by):
    farm.rule(SWITCH, "off", TEMPERATURE_SENSOR, ">", 40)
    farm.schedule(SWITCH, "on", "12:05", duration_min=60)
    farm.schedule(SWITCH, "off", "12:20", duration_min=10)
    if ended_by == "refused":
        farm.weather(raining=False, temperature=45.0)
    if ended_by == "outage":
        farm.now += timedelta(minutes=22)
    with monkeypatch.context() as patch:
        if ended_by == "unresponsive":
            patch.setattr(farm.engine.control, "send", _fail)
        farm.run(8)
        if ended_by == "manual":
            farm.manual(SWITCH, "off")
        if ended_by == "rule":
            farm.weather(raining=False, temperature=45.0)
        farm.run(4)
        farm.weather(raining=False, temperature=22.0)
        farm.run(9)
    farm.run(120)
    assert farm.state(SWITCH) == "off"             # 이미 꺼져 있던 장비를 켜 두고 잊어버리지 않는다


def test_overlapping_pauses_resume_after_the_last_one(farm):
    farm.manual(SWITCH, "on")
    farm.schedule(SWITCH, "off", "12:05", duration_min=10)
    farm.schedule(SWITCH, "off", "12:10", duration_min=10)
    farm.run(18)
    assert farm.state(SWITCH) == "off"
    farm.run(3)
    assert farm.state(SWITCH) == "on"


def test_only_runs_after_the_last_off_are_merged(farm):
    farm.schedule(SWITCH, "on", "12:05", duration_min=60)
    farm.schedule(SWITCH, "off", "12:06")
    farm.schedule(SWITCH, "on", "12:08", duration_min=5)
    farm.now += timedelta(minutes=10)              # 셋 다 놓쳤다가 한꺼번에 도래한다
    farm.run(1)
    assert farm.state(SWITCH) == "on"
    farm.run(6)
    assert farm.state(SWITCH) == "off"


# -- 장비 고장 ----------------------------------------------------------------
def test_unresponsive_device_is_retried_and_does_not_stop_others(farm, monkeypatch):
    broken = set()

    def send(device, action):
        if device["id"] in broken:
            raise TimeoutError("응답 없음")

    monkeypatch.setattr(farm.engine.control, "send", send)
    farm.schedule(FAN, "open", "12:05", duration_min=10)
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    broken = {FAN}
    farm.run(7)
    assert (farm.state(FAN), farm.state(SWITCH)) == ("closed", "on")
    broken = set()
    farm.run(1)
    assert farm.state(FAN) == "open"               # 응답하면 놓친 시작을 실행하고, 종료도 예약한다
    broken = {FAN}
    farm.run(20)
    assert (farm.state(FAN), farm.state(SWITCH)) == ("open", "off")
    broken = set()
    farm.run(1)
    assert farm.state(FAN) == "closed"
    failures = [log for log in log_repo.list_logs(farm.db, limit=5000, device_id=FAN) if log["result"] == "failed"]
    assert len(failures) == 2                      # 재시도할 때마다 이력을 남기지 않는다


def test_schedule_left_out_for_a_failed_one_is_still_retried(farm, monkeypatch):
    farm.schedule(FAN, "close", "12:05")
    farm.schedule(FAN, "close", "12:55", duration_min=30)
    farm.manual(FAN, "open")
    with monkeypatch.context() as patch:
        patch.setattr(farm.engine.control, "send", _fail)
        farm.run(70)
    farm.run(1)
    assert farm.state(FAN) == "closed"             # 12:05 일정의 재시도는 끝났지만 12:55 일정은 13:55 까지 한다


def _failures(farm, device_id):
    logs = log_repo.list_logs(farm.db, limit=5000, device_id=device_id)
    return [log for log in logs if log["result"] == "failed"]


def test_unresponsive_device_does_not_flood_the_history(farm, monkeypatch):
    sent = []

    def fail(device, action):
        if device["id"] == SWITCH:
            sent.append(action)
            raise TimeoutError("응답 없음")

    farm.rule(SWITCH, "off", TEMPERATURE_SENSOR, ">", 40)
    farm.rule(SWITCH, "stop", TEMPERATURE_SENSOR, ">", 40)
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.run(10)
    monkeypatch.setattr(farm.engine.control, "send", fail)
    farm.weather(raining=False, temperature=45.0)
    farm.run(29)                                   # 규칙과 일정 종료가 번갈아 실패한다
    assert len(_failures(farm, SWITCH)) == 2
    farm.run(60)
    assert len(_failures(farm, SWITCH)) == 4       # 계속 응답하지 않으면 한 시간에 한 번씩만 남긴다
    sent.clear()
    farm.now += timedelta(seconds=10)
    farm.tick()
    assert sent == ["off", "off"]                  # 한 주기에 규칙마다 다시 시도하느라 기다리지 않는다


def test_each_kind_of_failure_is_logged(farm, monkeypatch):
    farm.rule(SWITCH, "off", TEMPERATURE_SENSOR, ">", 40)
    farm.schedule(SWITCH, "on", "12:05")
    farm.schedule(SWITCH, "on", "12:20")
    farm.schedule(SWITCH, "on", "12:30")
    farm.weather(raining=False, temperature=45.0)
    farm.run(10)                                   # 12:05 일정은 규칙 때문에 거부된다
    farm.weather(raining=False, temperature=22.0)
    with monkeypatch.context() as patch:
        patch.setattr(farm.engine.control, "send", _fail)
        farm.run(12)
        assert len(_failures(farm, SWITCH)) == 2
    farm.run(2)
    assert farm.state(SWITCH) == "on"
    farm.manual(SWITCH, "off")
    monkeypatch.setattr(farm.engine.control, "send", _fail)
    farm.run(8)
    assert len(_failures(farm, SWITCH)) == 3       # 응답했다가 다시 끊기면 새로 남긴다


def test_unresponsive_device_is_closed_by_rule_when_it_answers(farm, monkeypatch):
    farm.run(1)
    with monkeypatch.context() as patch:
        patch.setattr(farm.engine.control, "send", _fail)
        farm.weather(raining=True, temperature=22.0)
        farm.run(5)
        assert farm.state(LIGHT) == "open"         # 닫지 못했으면 닫힌 것으로 기록하지 않는다
    farm.run(1)
    assert farm.state(LIGHT) == "closed"


def test_rule_for_a_disabled_device_reports_once(farm):
    farm.db.execute("UPDATE device SET is_active = 0 WHERE id = ?", (FAN,))
    farm.weather(raining=False, temperature=33.0)
    errors = []
    for _ in range(12):
        farm.now += timedelta(seconds=10)
        farm.sense()
        errors += [entry for entry in farm.engine.tick(farm.now)["automation"] if "error" in entry]
    assert len(errors) == 1


@pytest.mark.parametrize("by", ["rule", "schedule"])
def test_error_on_one_device_does_not_stop_the_others(farm, monkeypatch, by):
    farm.run(1)
    if by == "schedule":
        farm.schedule(FAN, "open", "12:05")
        farm.schedule(SWITCH, "on", "12:05")
    execute = farm.engine.control.execute

    def broken(device_id, *args, **kwargs):
        if device_id == (LIGHT if by == "rule" else FAN):
            raise RuntimeError("고장")
        return execute(device_id, *args, **kwargs)

    monkeypatch.setattr(farm.engine.control, "execute", broken)
    if by == "rule":
        farm.weather(raining=True, temperature=33.0)
    farm.run(6)
    assert farm.state(FAN if by == "rule" else SWITCH) in {"open", "on"}


# -- 응답이 느린 장비 ---------------------------------------------------------
def test_deleting_a_schedule_while_it_starts_still_ends_it(farm, monkeypatch):
    farm.run(1)
    schedule_id = farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    monkeypatch.setattr(
        farm.engine.control, "send", lambda device, action: schedule_repo.delete_schedule(farm.db, schedule_id)
    )
    farm.run(5)
    assert farm.state(SWITCH) == "on"
    farm.run(10)
    assert farm.state(SWITCH) == "off"


def test_condition_met_while_a_command_is_sent_still_counts(farm, monkeypatch):
    farm.weather(raining=True, temperature=22.0)
    farm.run(1)
    farm.weather(raining=False, temperature=22.0)
    farm.run(0.5)
    farm.manual(LIGHT, "close")

    def rain_starts(device, action):
        farm.weather(raining=True, temperature=22.0)
        farm.sense()
        farm.engine.automation.observe(1, to_iso(farm.now))

    with monkeypatch.context() as patch:
        patch.setattr(farm.engine.control, "send", rain_starts)
        farm.manual(LIGHT, "open")
    farm.run(1)
    assert farm.state(LIGHT) == "closed"           # 명령을 내릴 때는 오지 않던 비다


@pytest.mark.parametrize("change", ["manual", "disable", "schedule", "timer"])
def test_tick_sees_changes_made_while_another_device_was_slow(farm, monkeypatch, change):
    farm.run(1)
    if change in {"manual", "disable"}:
        rule_id = farm.rule(SWITCH, "on", TEMPERATURE_SENSOR, ">", 40)
        farm.db.execute("UPDATE automation_rule SET sort_order = 99 WHERE id = ?", (rule_id,))
        farm.weather(raining=False, temperature=45.0)
    else:
        farm.schedule(FAN, "open", "12:05", duration_min=10)
        schedule_id = farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    if change == "timer":
        farm.run(5)

    def slow(device, action):                      # 창문이 움직이는 동안 사람이 스위치 쪽을 바꾼다
        if device["id"] != FAN:
            return
        if change == "manual":
            farm.manual(SWITCH, "off")
        elif change == "disable":
            rule_repo.set_enabled(farm.db, rule_id, False)
        elif change == "schedule":
            schedule_repo.delete_schedule(farm.db, schedule_id)
        else:
            farm.manual(SWITCH, "off")
            farm.manual(SWITCH, "on")

    monkeypatch.setattr(farm.engine.control, "send", slow)
    before = farm.state(FAN)
    farm.run(12 if change == "timer" else 5)
    assert farm.state(FAN) != before
    assert farm.state(SWITCH) == ("on" if change == "timer" else "off")


@pytest.mark.parametrize("change", ["register", "enable"])
def test_schedule_added_during_a_slow_tick_waits_for_its_next_time(farm, monkeypatch, change):
    if change == "enable":
        passed_id = farm.schedule(SWITCH, "on", "12:02")
        schedule_repo.set_enabled(farm.db, passed_id, False, to_iso(farm.now))
    farm.schedule(FAN, "open", "12:05")
    farm.schedule(SWITCH, "on", "12:05", duration_min=10)

    def slow(device, action):                      # 창문이 움직이는 3초 동안, 이미 지난 12:02 일정을 넣거나 켠다
        if device["id"] != FAN:
            return
        at = to_iso(farm.now + timedelta(seconds=3))
        if change == "enable":
            schedule_repo.set_enabled(farm.db, passed_id, True, at)
        else:
            schedule_id = farm.schedule(SWITCH, "on", "12:02")
            farm.db.execute("UPDATE schedule_rule SET created_at = ? WHERE id = ?", (at, schedule_id))

    monkeypatch.setattr(farm.engine.control, "send", slow)
    farm.run(6)
    assert (farm.state(FAN), farm.state(SWITCH)) == ("open", "on")
    farm.run(10)
    assert farm.state(SWITCH) == "off"             # 12:05 일정의 지속 시간대로 끝난다


def test_closing_rule_deleted_during_a_slow_tick_does_not_refuse_the_schedule(farm, monkeypatch):
    rule_id = farm.rule(SWITCH, "off", TEMPERATURE_SENSOR, "<", 30)
    farm.schedule(FAN, "open", "12:05")
    farm.schedule(SWITCH, "on", "12:05")

    def slow(device, action):
        if device["id"] == FAN:
            rule_repo.delete_rule(farm.db, rule_id)

    monkeypatch.setattr(farm.engine.control, "send", slow)
    farm.run(6)
    assert (farm.state(FAN), farm.state(SWITCH)) == ("open", "on")


# -- 시계 고장 ----------------------------------------------------------------
def test_schedule_registered_under_a_wrong_clock_still_runs(farm):
    farm.now += timedelta(days=30)
    farm.schedule(SWITCH, "on", "12:05")
    farm.now -= timedelta(days=30)
    farm.run(6)
    assert farm.state(SWITCH) == "on"


def test_end_time_set_by_a_wrong_clock_is_corrected(farm):
    farm.now += timedelta(hours=9)                 # 시계가 9시간 앞서 있었다
    farm.schedule(SWITCH, "on", "21:05", duration_min=30)
    farm.run(6)
    farm.now -= timedelta(hours=9)
    farm.run(29)
    assert farm.state(SWITCH) == "on"
    farm.run(2)
    assert farm.state(SWITCH) == "off"


def test_new_reading_counts_after_the_clock_is_set_back(farm):
    farm.run(25)
    farm.now -= timedelta(minutes=20)
    farm.weather(raining=True, temperature=22.0)
    farm.run(1)
    assert farm.state(LIGHT) == "closed"


def test_alarm_works_after_the_clock_is_set_back(farm):
    farm.now += timedelta(days=400)
    farm.weather(raining=False, temperature=40.0)
    farm.run(1)
    farm.now -= timedelta(days=399)
    farm.run(5)
    raised = farm.db.query("SELECT COUNT(*) AS count FROM alarm GROUP BY threshold_id")
    assert raised and all(5 <= row["count"] - 1 <= 6 for row in raised)


def test_duration_is_real_time_when_daylight_saving_changes(farm):
    farm.db.execute("UPDATE site SET timezone = 'America/New_York'")
    farm.now = datetime(2026, 11, 1, 5, 50, tzinfo=UTC)    # 01:50 EDT. 10분 뒤 01:00 EST 로 돌아간다
    farm.schedule(SWITCH, "on", "01:55", duration_min=30)
    farm.run(29)
    assert farm.state(SWITCH) == "on"
    farm.run(8)
    assert farm.state(SWITCH) == "off"
    farm.run(100)
    assert farm.switches(SWITCH) == 2                      # 되풀이된 01:55 에 다시 실행하지 않는다


def test_deleting_a_running_schedule_still_ends_it(farm):
    schedule_id = farm.schedule(SWITCH, "on", "12:05", duration_min=10)
    farm.run(6)
    schedule_repo.delete_schedule(farm.db, schedule_id)
    farm.run(10)
    assert farm.state(SWITCH) == "off"
    assert timer_repo.list_timers(farm.db) == []
