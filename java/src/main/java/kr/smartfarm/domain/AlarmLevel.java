package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonValue;

/** 알람 등급. */
public enum AlarmLevel {
    INFO("info", "안내"),
    WARNING("warning", "알림"),
    CRITICAL("critical", "경고");

    private final String code;
    private final String label;

    AlarmLevel(String code, String label) {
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

    public static AlarmLevel of(String code) {
        for (AlarmLevel level : values()) {
            if (level.code.equalsIgnoreCase(code)) {
                return level;
            }
        }
        return WARNING;
    }
}
