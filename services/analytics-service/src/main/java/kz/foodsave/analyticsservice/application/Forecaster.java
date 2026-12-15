package kz.foodsave.analyticsservice.application;

import java.util.List;

/** Простой baseline-прогноз: скользящее среднее последних W значений, продлённое на horizon дней. */
public final class Forecaster {

    private Forecaster() {}

    /**
     * @param series   исторический ряд (по дням)
     * @param window   окно скользящего среднего (>=1)
     * @param horizon  сколько дней прогнозировать
     * @return прогнозные значения длиной horizon (все равны MA последних window точек)
     */
    public static double[] movingAverageForecast(List<Long> series, int window, int horizon) {
        if (horizon <= 0) return new double[0];
        double ma;
        if (series == null || series.isEmpty()) {
            ma = 0.0;
        } else {
            int w = Math.min(Math.max(window, 1), series.size());
            long sum = 0;
            for (int i = series.size() - w; i < series.size(); i++) sum += series.get(i);
            ma = (double) sum / w;
        }
        double[] out = new double[horizon];
        for (int i = 0; i < horizon; i++) out[i] = ma;
        return out;
    }
}
