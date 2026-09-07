package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonValue;

/** 장비 상태. */
public enum DeviceState {
    ON("on", "켜짐"),
    OFF("off", "꺼짐"),
    OPEN("open", "열림"),
    CLOSED("closed", "닫힘"),
    UNKNOWN("unknown", "알수없음");

    private final String code;
    private final String label;

    DeviceState(String code, String label) {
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

    /** 열림/켜짐 계열이면 true (화면에서 활성 상태로 강조). */
    public boolean active() {
        return this == ON || this == OPEN;
    }

    public static DeviceState of(String code) {
        for (DeviceState state : values()) {
            if (state.code.equalsIgnoreCase(code)) {
                return state;
            }
        }
        return UNKNOWN;
    }
}
