package kz.foodsave.analyticsservice.application;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ForecasterTest {

    @Test
    void movingAverageOfLastWindow() {
        // last 3 of [10,20,30,40,50] = (30+40+50)/3 = 40
        double[] f = Forecaster.movingAverageForecast(List.of(10L, 20L, 30L, 40L, 50L), 3, 2);
        assertEquals(2, f.length);
        assertEquals(40.0, f[0], 0.001);
        assertEquals(40.0, f[1], 0.001);
    }

    @Test
    void emptySeriesForecastsZero() {
        double[] f = Forecaster.movingAverageForecast(List.of(), 7, 3);
        assertEquals(3, f.length);
        assertEquals(0.0, f[0], 0.001);
    }

    @Test
    void windowLargerThanSeriesUsesAll() {
        // window 10 but only 2 points → avg(4,6)=5
        double[] f = Forecaster.movingAverageForecast(List.of(4L, 6L), 10, 1);
        assertEquals(5.0, f[0], 0.001);
    }

    @Test
    void zeroHorizonEmpty() {
        assertEquals(0, Forecaster.movingAverageForecast(List.of(1L, 2L), 2, 0).length);
    }
}
