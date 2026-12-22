package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonValue;

/** 센서 유형 (화면 아이콘/표시 자릿수 포함). */
public enum SensorType {
    TEMPERATURE("temperature", "thermometer", 1),
    HUMIDITY("humidity", "droplet", 1),
    SOIL_TEMPERATURE("soil_temperature", "thermometer", 1),
    SOIL_MOISTURE("soil_moisture", "droplet", 1),
    EC("ec", "flask", 2),
    PH("ph", "flask", 1),
    CO2("co2", "wind", 1),
    RAIN("rain", "rain", 1),
    WIND_SPEED("wind_speed", "wind", 1),
    WIND_DIRECTION("wind_direction", "compass", 1),
    SOLAR("solar", "sun", 1);

    private final String code;
    private final String icon;
    private final int decimals;

    SensorType(String code, String icon, int decimals) {
        this.code = code;
        this.icon = icon;
        this.decimals = decimals;
    }

    @JsonValue
    public String code() {
        return code;
    }

    public String icon() {
        return icon;
    }

    public int decimals() {
        return decimals;
    }

    public static SensorType of(String code) {
        for (SensorType type : values()) {
            if (type.code.equalsIgnoreCase(code)) {
                return type;
            }
        }
        throw new IllegalArgumentException("알 수 없는 센서 유형: " + code);
    }
}
