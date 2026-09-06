"""API 요청/응답 스키마."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

Action = Literal["on", "off", "open", "close", "stop"]
Operator = Literal[">", ">=", "<", "<=", "=", "!="]


class ControlRequest(BaseModel):
    action: Action
    actor: str | None = None
    force: bool = False


class EnabledRequest(BaseModel):
    enabled: bool


class ConditionInput(BaseModel):
    sensor_id: int
    operator: Operator
    value_num: float | None = None
    value_text: str | None = None
    seq: int = 0


class AutomationCreate(BaseModel):
    house_id: int
    device_id: int
    name: str = Field(min_length=1, max_length=60)
    action: Action
    logic_op: Literal["AND", "OR"] = "AND"
    cooldown_sec: int = Field(default=60, ge=0, le=86_400)
    enabled: bool = True
    sort_order: int = 0
    conditions: list[ConditionInput] = Field(default_factory=list, min_length=1)


class ScheduleCreate(BaseModel):
    house_id: int
    device_id: int
    name: str = Field(min_length=1, max_length=60)
    action: Action
    run_time: str = Field(pattern=r"^([01]\d|2[0-3]):[0-5]\d$")
    schedule_type: Literal["daily", "weekly", "once"] = "daily"
    days_of_week: str | None = Field(default=None, pattern=r"^[0-6](,[0-6])*$")
    run_date: str | None = Field(default=None, pattern=r"^\d{4}-\d{2}-\d{2}$")
    duration_min: int | None = Field(default=None, ge=1, le=1440)
    enabled: bool = True
    sort_order: int = 0


class LoginRequest(BaseModel):
    username: str
    password: str


class NoticeCreate(BaseModel):
    category: Literal["공지", "안내", "점검"] = "공지"
    title: str = Field(min_length=1, max_length=120)
    body: str | None = None
    is_pinned: bool = False
