package kr.smartfarm.domain;

/** 감우 센서 상태 표기. */
public final class RainState {

    public static final String RAINING = "비내림";
    public static final String DRY = "비안옴";

    private RainState() {
    }

    public static String of(double value) {
        return value >= 0.5 ? RAINING : DRY;
    }
}
