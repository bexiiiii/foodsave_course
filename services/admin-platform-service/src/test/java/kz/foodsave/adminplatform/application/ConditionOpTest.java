package kz.foodsave.adminplatform.application;

import kz.foodsave.adminplatform.domain.ConditionOp;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConditionOpTest {

    private static final BigDecimal FIVE = new BigDecimal("5");

    @Test
    void lessOrEqual() {
        assertTrue(ConditionOp.LE.test(new BigDecimal("4"), FIVE));
        assertTrue(ConditionOp.LE.test(new BigDecimal("5"), FIVE));
        assertFalse(ConditionOp.LE.test(new BigDecimal("6"), FIVE));
    }

    @Test
    void greaterOrEqual() {
        assertTrue(ConditionOp.GE.test(new BigDecimal("6"), FIVE));
        assertTrue(ConditionOp.GE.test(new BigDecimal("5"), FIVE));
        assertFalse(ConditionOp.GE.test(new BigDecimal("4"), FIVE));
    }

    @Test
    void equal() {
        assertTrue(ConditionOp.EQ.test(new BigDecimal("5.00"), FIVE));
        assertFalse(ConditionOp.EQ.test(new BigDecimal("5.01"), FIVE));
    }

    @Test
    void nullsAreFalse() {
        assertFalse(ConditionOp.LE.test(null, FIVE));
        assertFalse(ConditionOp.GE.test(FIVE, null));
    }
}
