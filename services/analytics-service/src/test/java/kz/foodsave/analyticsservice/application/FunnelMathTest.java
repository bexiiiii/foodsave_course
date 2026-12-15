package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.application.FunnelMath.StepConversion;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelSteps;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FunnelMathTest {

    @Test
    void stepAndOverallConversions() {
        FunnelSteps f = new FunnelSteps(1000, 800, 600, 300);
        StepConversion[] s = FunnelMath.analyze(f);

        assertEquals(4, s.length);
        // confirmed: 800/1000 prev, 800/1000 top
        assertEquals(80.0, s[1].fromPrevPct(), 0.001);
        assertEquals(80.0, s[1].fromTopPct(), 0.001);
        // ready: 600/800 prev = 75%, 600/1000 top = 60%
        assertEquals(75.0, s[2].fromPrevPct(), 0.001);
        assertEquals(60.0, s[2].fromTopPct(), 0.001);
        // completed: 300/600 prev = 50%, 300/1000 top = 30%
        assertEquals(50.0, s[3].fromPrevPct(), 0.001);
        assertEquals(30.0, s[3].fromTopPct(), 0.001);
    }

    @Test
    void dropOffBetweenSteps() {
        assertEquals(0.20, FunnelMath.dropOff(1000, 800), 0.001);
        assertEquals(0.0, FunnelMath.dropOff(0, 0), 0.001);
    }

    @Test
    void zeroTopYieldsZeroPercents() {
        StepConversion[] s = FunnelMath.analyze(new FunnelSteps(0, 0, 0, 0));
        assertEquals(0.0, s[1].fromTopPct(), 0.001);
    }
}
