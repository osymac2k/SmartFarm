"""장비 제어 서비스 테스트."""

from __future__ import annotations

import pytest

from app.domain import resolve_state
from app.repositories import devices as device_repo
from app.repositories import logs as log_repo
from app.services.control import ControlError, ControlService


def test_open_close_device_updates_state_and_logs(db):
    service = ControlService(db)
    result = service.execute(1, "open", source="manual", actor="tester")

    assert result.changed is True
    assert result.next_state == "open"
    assert device_repo.get_device(db, 1)["state"] == "open"

    logs = log_repo.list_logs(db, limit=1)
    assert logs[0]["action"] == "open"
    assert logs[0]["source"] == "manual"
    assert logs[0]["result"] == "success"


def test_repeated_action_is_skipped(db):
    service = ControlService(db)
    service.execute(1, "open")
    result = service.execute(1, "open")

    assert result.changed is False
    assert result.result == "skipped"


def test_force_reissues_action(db):
    service = ControlService(db)
    service.execute(1, "open")
    result = service.execute(1, "open", force=True)

    assert result.changed is True
    assert result.result == "success"


def test_control_kind_is_enforced(db):
    service = ControlService(db)
    with pytest.raises(ControlError):
        service.execute(1, "on")          # 조명은 열림/닫힘 장비
    with pytest.raises(ControlError):
        service.execute(5, "open")        # 조명(스위치)는 켜짐/꺼짐 장비


def test_unknown_action_and_device(db):
    service = ControlService(db)
    with pytest.raises(ControlError):
        service.execute(1, "blink")
    with pytest.raises(ControlError):
        service.execute(9999, "open")


def test_toggle_switches_state(db):
    service = ControlService(db)
    first = service.toggle(4)             # 선풍기: closed -> open
    second = service.toggle(4)

    assert (first.next_state, second.next_state) == ("open", "closed")


@pytest.mark.parametrize(
    ("action", "kind", "expected"),
    [
        ("open", "openclose", "open"),
        ("close", "openclose", "closed"),
        ("stop", "openclose", "closed"),
        ("on", "onoff", "on"),
        ("off", "onoff", "off"),
        ("stop", "onoff", "off"),
    ],
)
def test_resolve_state(action, kind, expected):
    assert resolve_state(action, kind) == expected
