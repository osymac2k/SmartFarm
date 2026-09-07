package kr.smartfarm.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;

/** 조건 비교 연산자. */
public enum Operator {
    GT(">"),
    GTE(">="),
    LT("<"),
    LTE("<="),
    EQ("="),
    NEQ("!=");

    private final String symbol;

    Operator(String symbol) {
        this.symbol = symbol;
    }

    @JsonValue
    public String symbol() {
        return symbol;
    }

    @JsonCreator
    public static Operator of(String symbol) {
        for (Operator operator : values()) {
            if (operator.symbol.equals(symbol)) {
                return operator;
            }
        }
        throw new IllegalArgumentException("알 수 없는 연산자: " + symbol);
    }

    public boolean test(double left, double right) {
        return switch (this) {
            case GT -> left > right;
            case GTE -> left >= right;
            case LT -> left < right;
            case LTE -> left <= right;
            case EQ -> left == right;
            case NEQ -> left != right;
        };
    }

    /** 문자열(감우 등 상태값) 비교는 =, != 만 지원한다. */
    public boolean test(String left, String right) {
        return switch (this) {
            case EQ -> Objects.equals(left, right);
            case NEQ -> !Objects.equals(left, right);
            default -> false;
        };
    }

    public boolean supportsText() {
        return this == EQ || this == NEQ;
    }
}
