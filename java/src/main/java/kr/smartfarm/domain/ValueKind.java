package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonValue;

/** 계측값 종류. state 는 감우처럼 문자열 상태를 갖는 센서. */
public enum ValueKind {
    NUMERIC("numeric"),
    STATE("state");

    private final String code;

    ValueKind(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }

    public static ValueKind of(String code) {
        return STATE.code.equalsIgnoreCase(code) ? STATE : NUMERIC;
    }
}
