package io.github.kauri_off.xroute;

import java.util.Random;

import static java.lang.Math.*;

final class LapSimulation {
    record Settings(double meters, double pacePercent, double gpsMeters) {
        Settings {
            if (!(meters >= 1 && meters <= 100_000)) throw new IllegalArgumentException("Дистанция от 1 до 100 000 м");
            if (!(pacePercent >= 0 && pacePercent <= 80)) throw new IllegalArgumentException("Колебания темпа от 0 до 80%");
            if (!(gpsMeters >= 0 && gpsMeters <= 50)) throw new IllegalArgumentException("Разброс GPS от 0 до 50 м");
        }
    }

    final Settings settings;
    private final double pacePhase, detailPhase, northPhase, eastPhase;
    private final double paceFrequency, detailFrequency;

    LapSimulation(Settings settings, long seed) {
        this.settings = settings;
        var random = new Random(seed);
        pacePhase = random.nextDouble() * 2 * PI;
        detailPhase = random.nextDouble() * 2 * PI;
        northPhase = random.nextDouble() * 2 * PI;
        eastPhase = random.nextDouble() * 2 * PI;
        paceFrequency = 2 * PI * max(1, round(settings.meters / 24));
        detailFrequency = 2 * PI * max(2, round(settings.meters / 7));
    }

    double progress(double fraction) {
        return fraction + settings.pacePercent / 100 * (
                .7 * (sin(paceFrequency * fraction + pacePhase) - sin(pacePhase)) / paceFrequency
                + .3 * (sin(detailFrequency * fraction + detailPhase) - sin(detailPhase)) / detailFrequency);
    }

    double rate(double fraction) {
        return 1 + settings.pacePercent / 100 * (.7 * cos(paceFrequency * fraction + pacePhase)
                + .3 * cos(detailFrequency * fraction + detailPhase));
    }

    Route.Point observed(Route.Point point, double distance) {
        if (settings.gpsMeters == 0) return point;
        double north = sin(distance / 8.1 + northPhase);
        double east = sin(distance / 13.7 + eastPhase);
        return Route.advance(point, atan2(east, north), settings.gpsMeters * hypot(north, east)
                / (sqrt(2) * Route.RADIUS));
    }
}
