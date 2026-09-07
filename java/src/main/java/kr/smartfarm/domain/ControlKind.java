package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** 장비 제어 방식. */
public enum ControlKind {
    ONOFF("onoff"),
    OPENCLOSE("openclose"),
    LEVEL("level");

    private final String code;

    ControlKind(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }

    @JsonCreator
    public static ControlKind of(String code) {
        for (ControlKind kind : values()) {
            if (kind.code.equalsIgnoreCase(code)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("알 수 없는 제어 방식: " + code);
    }
}
