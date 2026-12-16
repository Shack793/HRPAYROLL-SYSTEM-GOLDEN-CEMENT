// Forecast arithmetic without a trained model: weekday pattern, moving average, exponential smoothing, damped trend and Croston's method, chosen by how well each predicted the recent past.
package com.pms.finance.inventory.internal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class ForecastMath {

    static final int MIN_HISTORY = 14;
    static final int WARM_UP = 7;
    static final int EVALUATION_DAYS = 28;
    static final int AVERAGE_DAYS = 28;
    static final double INTERMITTENT = 1.32;
    static final double RANGE_Z = 1.2816;
    private static final double PHI = 0.9;
    private static final double[] ALPHAS = {0.05, 0.1, 0.15, 0.2, 0.3, 0.4, 0.5, 0.6, 0.8};
    private static final double[] TREND_ALPHAS = {0.1, 0.2, 0.3, 0.5};
    private static final double[] BETAS = {0.05, 0.1, 0.2};
    private static final double[] CROSTON_ALPHAS = {0.05, 0.1, 0.2, 0.3};

    enum Method { NONE, AVERAGE, MOVING_AVERAGE, SMOOTHING, TREND, INTERMITTENT }

    record Result(Method method, double[] daily, double sigma, Double weekError, double[] weekday, Double alpha, Double beta,
                  int historyDays, int evaluatedDays) {

        double total() {
            return Arrays.stream(daily).sum();
        }

        double rate() {
            return daily.length == 0 ? 0 : total() / daily.length;
        }

        double low() {
            return Math.max(0, total() - RANGE_Z * sigma * Math.sqrt(daily.length));
        }

        double high() {
            return total() + RANGE_Z * sigma * Math.sqrt(daily.length);
        }
    }

    private interface Path {

        double ahead(int origin, int steps);
    }

    private record Candidate(Method method, Path path, Double alpha, Double beta) {
    }

    private ForecastMath() {
    }

    static Result forecast(double[] history, LocalDate first, int horizon) {
        int n = history.length;
        double[] flat = new double[7];
        Arrays.fill(flat, 1);
        if (n == 0) {
            return new Result(Method.NONE, new double[horizon], 0, null, flat, null, null, 0, 0);
        }
        LocalDate start = first.plusDays(n);
        long demandDays = Arrays.stream(history).filter(v -> v > 0).count();
        if (n < MIN_HISTORY || demandDays == 0) {
            double mean = Arrays.stream(history).average().orElse(0);
            double[] daily = new double[horizon];
            Arrays.fill(daily, mean);
            return new Result(Method.AVERAGE, daily, standardDeviation(history), null, flat, null, null, n, 0);
        }
        int evaluation = Math.min(EVALUATION_DAYS, n - WARM_UP);
        boolean intermittent = (double) n / demandDays > INTERMITTENT;
        double[] weekday = intermittent ? flat : weekdayFactors(history, first);
        double[] adjusted = new double[n];
        for (int t = 0; t < n; t++) {
            adjusted[t] = history[t] / weekday[dayIndex(first, t)];
        }
        List<Candidate> candidates = new ArrayList<>();
        if (intermittent) {
            candidates.add(croston(history));
        } else {
            candidates.add(new Candidate(Method.MOVING_AVERAGE, movingAverage(adjusted), null, null));
            candidates.add(smoothing(adjusted));
            if (n >= 2 * EVALUATION_DAYS) {
                candidates.add(trend(adjusted));
            }
        }
        Candidate best = candidates.get(0);
        double[] bestErrors = oneStepErrors(best.path(), history, weekday, first, evaluation);
        double bestError = Arrays.stream(bestErrors).map(Math::abs).average().orElse(0);
        for (Candidate c : candidates.subList(1, candidates.size())) {
            double[] errors = oneStepErrors(c.path(), history, weekday, first, evaluation);
            double mae = Arrays.stream(errors).map(Math::abs).average().orElse(0);
            if (mae < bestError - 1e-9) {
                best = c;
                bestError = mae;
                bestErrors = errors;
            }
        }
        double[] daily = new double[horizon];
        for (int s = 1; s <= horizon; s++) {
            daily[s - 1] = Math.max(0, best.path().ahead(n, s)) * weekday[dayIndex(start, s - 1)];
        }
        double sigma = Math.sqrt(Arrays.stream(bestErrors).map(e -> e * e).average().orElse(0));
        return new Result(best.method(), daily, sigma, weekError(best.path(), history, weekday, first, evaluation), weekday, best.alpha(),
                best.beta(), n, evaluation);
    }

    static double[] weekdayFactors(double[] history, LocalDate first) {
        double[] factors = new double[7];
        Arrays.fill(factors, 1);
        int n = history.length;
        if (n < EVALUATION_DAYS) {
            return factors;
        }
        List<List<Double>> ratios = new ArrayList<>();
        for (int d = 0; d < 7; d++) {
            ratios.add(new ArrayList<>());
        }
        for (int t = 3; t + 3 < n; t++) {
            double centred = mean(history, t - 3, t + 4);
            if (centred > 0) {
                ratios.get(dayIndex(first, t)).add(history[t] / centred);
            }
        }
        double[] means = new double[7];
        int[] counts = new int[7];
        double within = 0;
        int spreadDays = 0;
        int observed = 0;
        int observations = 0;
        for (int d = 0; d < 7; d++) {
            List<Double> r = ratios.get(d);
            counts[d] = r.size();
            means[d] = r.isEmpty() ? 1 : r.stream().mapToDouble(Double::doubleValue).average().orElse(1);
            if (r.size() >= 2) {
                double m = means[d];
                within += r.stream().mapToDouble(x -> (x - m) * (x - m)).sum() / (r.size() - 1);
                spreadDays++;
            }
            if (!r.isEmpty()) {
                observed++;
                observations += r.size();
            }
        }
        within = spreadDays == 0 ? 0 : within / spreadDays;
        double spread = 0;
        for (double m : means) {
            spread += (m - 1) * (m - 1);
        }
        spread /= 7;
        double between = Math.max(0, spread - within / Math.max(1.0, (double) observations / Math.max(1, observed)));
        double total = 0;
        for (int d = 0; d < 7; d++) {
            double noise = counts[d] == 0 ? 0 : within / counts[d];
            double weight = counts[d] == 0 ? 0 : between + noise <= 0 ? 1 : between / (between + noise);
            factors[d] = Math.max(0.01, 1 + weight * (means[d] - 1));
            total += factors[d];
        }
        for (int d = 0; d < 7; d++) {
            factors[d] = factors[d] * 7 / total;
        }
        return factors;
    }

    static double z(double p) {
        if (p <= 0 || p >= 1) {
            throw new IllegalArgumentException("A probability between 0 and 1 is needed");
        }
        double[] a = {-3.969683028665376e+01, 2.209460984245205e+02, -2.759285104469687e+02, 1.383577518672690e+02, -3.066479806614716e+01,
                2.506628277459239e+00};
        double[] b = {-5.447609879822406e+01, 1.615858368580409e+02, -1.556989798598866e+02, 6.680131188771972e+01, -1.328068155288572e+01};
        double[] c = {-7.784894002430293e-03, -3.223964580411365e-01, -2.400758277161838e+00, -2.549732539343734e+00, 4.374664141464968e+00,
                2.938163982698783e+00};
        double[] d = {7.784695709041462e-03, 3.224671290700398e-01, 2.445134137142996e+00, 3.754408661907416e+00};
        double low = 0.02425;
        if (p < low) {
            double q = Math.sqrt(-2 * Math.log(p));
            return (((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) / ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1);
        }
        if (p > 1 - low) {
            double q = Math.sqrt(-2 * Math.log(1 - p));
            return -(((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) / ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1);
        }
        double q = p - 0.5;
        double r = q * q;
        return (((((a[0] * r + a[1]) * r + a[2]) * r + a[3]) * r + a[4]) * r + a[5]) * q
                / (((((b[0] * r + b[1]) * r + b[2]) * r + b[3]) * r + b[4]) * r + 1);
    }

    static double roundUp(double quantity, Double multiple) {
        if (quantity <= 0) {
            return 0;
        }
        if (multiple == null || multiple <= 0) {
            return Math.ceil(quantity - 1e-9);
        }
        return Math.ceil(quantity / multiple - 1e-9) * multiple;
    }

    private static Path movingAverage(double[] a) {
        return (origin, steps) -> {
            int from = Math.max(0, origin - AVERAGE_DAYS);
            if (origin <= from) {
                return 0;
            }
            double sum = 0;
            for (int t = from; t < origin; t++) {
                sum += a[t];
            }
            return sum / (origin - from);
        };
    }

    private static Candidate smoothing(double[] a) {
        double bestAlpha = ALPHAS[0];
        double bestSse = Double.MAX_VALUE;
        for (double alpha : ALPHAS) {
            double[] level = smoothingLevels(a, alpha);
            double sse = 0;
            for (int t = WARM_UP; t < a.length; t++) {
                sse += (a[t] - level[t]) * (a[t] - level[t]);
            }
            if (sse < bestSse - 1e-9) {
                bestSse = sse;
                bestAlpha = alpha;
            }
        }
        double[] level = smoothingLevels(a, bestAlpha);
        return new Candidate(Method.SMOOTHING, (origin, steps) -> level[origin], bestAlpha, null);
    }

    private static double[] smoothingLevels(double[] a, double alpha) {
        double[] level = new double[a.length + 1];
        level[0] = mean(a, 0, Math.min(WARM_UP, a.length));
        for (int t = 0; t < a.length; t++) {
            level[t + 1] = alpha * a[t] + (1 - alpha) * level[t];
        }
        return level;
    }

    private static Candidate trend(double[] a) {
        double bestAlpha = TREND_ALPHAS[0];
        double bestBeta = BETAS[0];
        double bestSse = Double.MAX_VALUE;
        for (double alpha : TREND_ALPHAS) {
            for (double beta : BETAS) {
                double[][] state = trendStates(a, alpha, beta);
                double sse = 0;
                for (int t = 2 * WARM_UP; t < a.length; t++) {
                    double f = state[0][t] + PHI * state[1][t];
                    sse += (a[t] - f) * (a[t] - f);
                }
                if (sse < bestSse - 1e-9) {
                    bestSse = sse;
                    bestAlpha = alpha;
                    bestBeta = beta;
                }
            }
        }
        double[][] state = trendStates(a, bestAlpha, bestBeta);
        return new Candidate(Method.TREND, (origin, steps) -> {
            double damped = 0;
            double power = 1;
            for (int i = 1; i <= steps; i++) {
                power *= PHI;
                damped += power;
            }
            return state[0][origin] + damped * state[1][origin];
        }, bestAlpha, bestBeta);
    }

    private static double[][] trendStates(double[] a, double alpha, double beta) {
        double[] level = new double[a.length + 1];
        double[] slope = new double[a.length + 1];
        level[0] = mean(a, 0, WARM_UP);
        slope[0] = (mean(a, WARM_UP, 2 * WARM_UP) - level[0]) / WARM_UP;
        for (int t = 0; t < a.length; t++) {
            double forecast = level[t] + PHI * slope[t];
            level[t + 1] = alpha * a[t] + (1 - alpha) * forecast;
            slope[t + 1] = beta * (level[t + 1] - level[t]) + (1 - beta) * PHI * slope[t];
        }
        return new double[][] {level, slope};
    }

    private static Candidate croston(double[] y) {
        double bestAlpha = CROSTON_ALPHAS[0];
        double bestSse = Double.MAX_VALUE;
        for (double alpha : CROSTON_ALPHAS) {
            double[] rate = crostonRates(y, alpha);
            double sse = 0;
            for (int t = WARM_UP; t < y.length; t++) {
                sse += (y[t] - rate[t]) * (y[t] - rate[t]);
            }
            if (sse < bestSse - 1e-9) {
                bestSse = sse;
                bestAlpha = alpha;
            }
        }
        double[] rate = crostonRates(y, bestAlpha);
        return new Candidate(Method.INTERMITTENT, (origin, steps) -> rate[origin], bestAlpha, null);
    }

    private static double[] crostonRates(double[] y, double alpha) {
        int n = y.length;
        long demands = Arrays.stream(y).filter(v -> v > 0).count();
        double interval = (double) n / Math.max(1, demands);
        double size = 0;
        for (double v : y) {
            if (v > 0) {
                size = v;
                break;
            }
        }
        double[] rate = new double[n + 1];
        int since = 1;
        for (int t = 0; t < n; t++) {
            rate[t] = (1 - alpha / 2) * size / interval;
            if (y[t] > 0) {
                size = alpha * y[t] + (1 - alpha) * size;
                interval = alpha * since + (1 - alpha) * interval;
                since = 1;
            } else {
                since++;
            }
        }
        rate[n] = (1 - alpha / 2) * size / interval;
        return rate;
    }

    private static double[] oneStepErrors(Path path, double[] y, double[] weekday, LocalDate first, int evaluation) {
        int n = y.length;
        double[] errors = new double[evaluation];
        for (int i = 0; i < evaluation; i++) {
            int t = n - evaluation + i;
            errors[i] = y[t] - Math.max(0, path.ahead(t, 1)) * weekday[dayIndex(first, t)];
        }
        return errors;
    }

    private static Double weekError(Path path, double[] y, double[] weekday, LocalDate first, int evaluation) {
        int n = y.length;
        double miss = 0;
        double actual = 0;
        for (int origin = n - evaluation; origin + 7 <= n; origin += 7) {
            double forecast = 0;
            double sold = 0;
            for (int s = 1; s <= 7; s++) {
                forecast += Math.max(0, path.ahead(origin, s)) * weekday[dayIndex(first, origin + s - 1)];
                sold += y[origin + s - 1];
            }
            miss += Math.abs(forecast - sold);
            actual += sold;
        }
        return actual > 0 ? miss / actual : null;
    }

    private static int dayIndex(LocalDate first, int offset) {
        return first.plusDays(offset).getDayOfWeek().getValue() - 1;
    }

    private static double mean(double[] v, int from, int to) {
        if (to <= from) {
            return 0;
        }
        double sum = 0;
        for (int i = from; i < to; i++) {
            sum += v[i];
        }
        return sum / (to - from);
    }

    private static double standardDeviation(double[] v) {
        if (v.length < 2) {
            return 0;
        }
        double m = Arrays.stream(v).average().orElse(0);
        double sum = 0;
        for (double x : v) {
            sum += (x - m) * (x - m);
        }
        return Math.sqrt(sum / (v.length - 1));
    }
}
