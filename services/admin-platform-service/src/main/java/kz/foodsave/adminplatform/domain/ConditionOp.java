package kz.foodsave.adminplatform.domain;

import java.math.BigDecimal;

public enum ConditionOp {
    LE, GE, EQ;

    public boolean test(BigDecimal actual, BigDecimal threshold) {
        if (actual == null || threshold == null) return false;
        int cmp = actual.compareTo(threshold);
        return switch (this) {
            case LE -> cmp <= 0;
            case GE -> cmp >= 0;
            case EQ -> cmp == 0;
        };
    }
}
