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

    private record PaceWave(double frequency, double end, double swing) {
        static PaceWave create(double distance, double wavelength, double swing) {
            double period = min(distance, wavelength);
            return new PaceWave(2 * PI / period, floor(distance / period) * period, swing);
        }

        double offset(double distance) {
            return distance >= end ? 0 : swing * (1 - cos(frequency * distance)) / frequency;
        }

        double rateDelta(double distance) {
            return distance >= end ? 0 : swing * sin(frequency * distance);
        }
    }

    private final Settings settings;
    private final double northPhase, eastPhase;
    private final PaceWave pace, detail;

    LapSimulation(Settings settings, long seed) {
        this.settings = settings;
        var random = new Random(seed);
        double swing = settings.pacePercent / 100;
        pace = PaceWave.create(settings.meters, 21 + 6 * random.nextDouble(),
                random.nextBoolean() ? .7 * swing : -.7 * swing);
        detail = PaceWave.create(settings.meters, 6 + 2 * random.nextDouble(),
                random.nextBoolean() ? .3 * swing : -.3 * swing);
        northPhase = random.nextDouble() * 2 * PI;
        eastPhase = random.nextDouble() * 2 * PI;
    }

    double progress(double fraction) {
        double distance = fraction * settings.meters;
        return fraction + (pace.offset(distance) + detail.offset(distance)) / settings.meters;
    }

    double rate(double fraction) {
        double distance = fraction * settings.meters;
        return 1 + pace.rateDelta(distance) + detail.rateDelta(distance);
    }

    Route.Point observed(Route.Point point, double distance) {
        if (settings.gpsMeters == 0) return point;
        double north = sin(distance / max(8.1, settings.gpsMeters * 2) + northPhase);
        double east = sin(distance / max(13.7, settings.gpsMeters * 3) + eastPhase);
        return Route.advance(point, atan2(east, north), settings.gpsMeters * hypot(north, east)
                / (sqrt(2) * Route.RADIUS));
    }
}
