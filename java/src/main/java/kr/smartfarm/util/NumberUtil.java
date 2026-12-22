package kr.smartfarm.util;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/** 숫자 표시. */
public final class NumberUtil {

    private static final int DIGITS = 6;

    private NumberUtil() {
    }

    /** 유효 숫자 6자리로 줄여 쓴다(Python 의 {@code :g} 와 같은 표기). 예) 30, 12.3457, 1e-05 */
    public static String format(double value) {
        BigDecimal rounded = new BigDecimal(value).round(new MathContext(DIGITS, RoundingMode.HALF_EVEN));
        if (rounded.signum() == 0) {
            return "0";
        }
        int exponent = rounded.precision() - rounded.scale() - 1;
        if (exponent >= -4 && exponent < DIGITS) {
            return rounded.stripTrailingZeros().toPlainString();
        }
        String mantissa = rounded.movePointLeft(exponent).stripTrailingZeros().toPlainString();
        return "%se%s%02d".formatted(mantissa, exponent < 0 ? "-" : "+", Math.abs(exponent));
    }
}
