package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** 자동 제어 조건 결합 방식. */
public enum LogicOp {
    AND("AND", " & "),
    OR("OR", " | ");

    private final String code;
    private final String joiner;

    LogicOp(String code, String joiner) {
        this.code = code;
        this.joiner = joiner;
    }

    @JsonValue
    public String code() {
        return code;
    }

    /** 화면 표시용 조건 결합 문자열. */
    public String joiner() {
        return joiner;
    }

    @JsonCreator
    public static LogicOp of(String code) {
        for (LogicOp logicOp : values()) {
            if (logicOp.code.equals(code)) {
                return logicOp;
            }
        }
        throw new IllegalArgumentException("알 수 없는 조건 결합 방식: " + code);
    }
}
