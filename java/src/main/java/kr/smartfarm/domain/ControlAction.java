package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** 제어 동작. */
public enum ControlAction {
    ON("on", "켜짐"),
    OFF("off", "꺼짐"),
    OPEN("open", "열림"),
    CLOSE("close", "닫힘"),
    STOP("stop", "정지");

    private final String code;
    private final String label;

    ControlAction(String code, String label) {
        this.code = code;
        this.label = label;
    }

    @JsonValue
    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    @JsonCreator
    public static ControlAction of(String code) {
        for (ControlAction action : values()) {
            if (action.code.equals(code)) {
                return action;
            }
        }
        throw new IllegalArgumentException("지원하지 않는 제어 동작입니다: " + code);
    }

    /** 제어 동작을 장비 상태 값으로 변환한다. */
    public DeviceState resolveState(ControlKind kind) {
        return switch (this) {
            case OPEN -> DeviceState.OPEN;
            case CLOSE -> DeviceState.CLOSED;
            case ON -> DeviceState.ON;
            case OFF -> DeviceState.OFF;
            case STOP -> kind == ControlKind.OPENCLOSE ? DeviceState.CLOSED : DeviceState.OFF;
        };
    }

    /** 장비를 열거나 켜는 동작인지. 닫힘·꺼짐·정지는 false. */
    public boolean activates(ControlKind kind) {
        return resolveState(kind).active();
    }

    /** 지속 시간(duration_min)이 끝났을 때 실행할 반대 동작. 정지는 반대 동작이 없어 null. */
    public ControlAction opposite() {
        return switch (this) {
            case OPEN -> CLOSE;
            case CLOSE -> OPEN;
            case ON -> OFF;
            case OFF -> ON;
            case STOP -> null;
        };
    }

    /** 장비 제어 방식과 맞는 동작인지 확인한다. */
    public boolean supportedBy(ControlKind kind) {
        return switch (kind) {
            case ONOFF -> this != OPEN && this != CLOSE;
            case OPENCLOSE -> this != ON && this != OFF;
            case LEVEL -> true;
        };
    }
}
