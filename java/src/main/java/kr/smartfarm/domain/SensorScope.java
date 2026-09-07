package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonValue;

/** 센서 위치 구분. */
public enum SensorScope {
    EXTERNAL("external"),
    INTERNAL("internal");

    private final String code;

    SensorScope(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }

    public static SensorScope of(String code) {
        return EXTERNAL.code.equalsIgnoreCase(code) ? EXTERNAL : INTERNAL;
    }
}
