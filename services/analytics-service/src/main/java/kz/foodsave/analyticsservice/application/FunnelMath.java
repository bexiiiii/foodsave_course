package kz.foodsave.analyticsservice.application;

import kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelSteps;

/** Чистая математика воронки: step-to-step и overall конверсии, drop-off. */
public final class FunnelMath {

    private FunnelMath() {}

    public record StepConversion(String name, long count, double fromPrevPct, double fromTopPct) {}

    public static StepConversion[] analyze(FunnelSteps f) {
        long top = f.created();
        return new StepConversion[] {
                step("created",   f.created(),   f.created(),   top),
                step("confirmed", f.confirmed(), f.created(),   top),
                step("ready",     f.ready(),     f.confirmed(), top),
                step("completed", f.completed(), f.ready(),     top),
        };
    }

    private static StepConversion step(String name, long count, long prev, long top) {
        double fromPrev = prev == 0 ? 0.0 : (double) count / prev * 100.0;
        double fromTop = top == 0 ? 0.0 : (double) count / top * 100.0;
        return new StepConversion(name, count, fromPrev, fromTop);
    }

    /** Доля потерь между prev и curr (например 0.68 = −68%). */
    public static double dropOff(long prev, long curr) {
        if (prev == 0) return 0.0;
        return 1.0 - (double) curr / prev;
    }
}
