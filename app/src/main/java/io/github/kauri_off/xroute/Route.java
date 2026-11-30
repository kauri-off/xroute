package io.github.kauri_off.xroute;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;

import static java.lang.Math.*;

public final class Route {
    public record Point(double lat, double lon) {
        public Point {
            if (!(abs(lat) <= 90 && abs(lon) <= 180)) throw new IllegalArgumentException("Координаты вне диапазона");
        }
    }

    public enum Profile {
        LINEAR, SMOOTH, WAVE;

        double progress(double t) {
            return switch (this) {
                case LINEAR -> t;
                case SMOOTH -> t * t * (3 - 2 * t);
                case WAVE -> t - 0.25 * sin(4 * PI * t) / (4 * PI);
            };
        }

        double rate(double t) {
            return switch (this) {
                case LINEAR -> 1;
                case SMOOTH -> 6 * t * (1 - t);
                case WAVE -> 1 - 0.25 * cos(4 * PI * t);
            };
        }
    }

    public record Fix(Point point, double speedMps, double bearingDegrees) {}

    static final double RADIUS = 6371008.8;
    private static final double MIN_EDGE_METERS = 0.01;
    private static final double PACE_SWING = 0.14;
    private static final double PACE_DETAIL = 0.06;
    public final List<Point> points;
    public final double meanMps;
    public final Profile profile;
    public final boolean roundTurns;
    public final boolean closed;
    public final boolean varyPath;
    public final boolean varyPace;
    public final long seed;
    final LapSimulation.Settings laps;
    private final LapSimulation simulation;
    private final List<Point> geometry;
    private final double[] cumulative;
    private final double pacePhase;
    private final double paceDetailPhase;

    public Route(List<Point> points, double meanMps, Profile profile) {
        this(points, meanMps, profile, false);
    }

    public Route(List<Point> points, double meanMps, Profile profile, boolean roundTurns) {
        this(points, meanMps, profile, roundTurns, false, false, false, 0);
    }

    public Route(List<Point> points, double meanMps, Profile profile, boolean roundTurns,
                 boolean closed, boolean varyPath, boolean varyPace, long seed) {
        this(points, meanMps, profile, roundTurns, closed, varyPath, varyPace, seed, null);
    }

    Route(List<Point> points, double meanMps, Profile profile, boolean roundTurns,
          boolean closed, boolean varyPath, boolean varyPace, long seed, LapSimulation.Settings laps) {
        if (points.size() < 2 || points.size() > 2000) throw new IllegalArgumentException("Нужно от 2 до 2000 точек");
        if (!(meanMps > 0 && meanMps <= 100)) throw new IllegalArgumentException("Скорость должна быть больше 0 и не выше 360 км/ч");
        this.points = Collections.unmodifiableList(new ArrayList<>(points));
        this.meanMps = meanMps;
        this.profile = Objects.requireNonNull(profile);
        this.roundTurns = roundTurns;
        this.closed = closed || laps != null;
        this.varyPath = varyPath;
        this.varyPace = varyPace;
        this.seed = seed;
        this.laps = laps;
        simulation = laps == null ? null : new LapSimulation(laps, seed);

        List<Point> circuit = this.closed ? close(this.points) : this.points;
        double[] edges = new double[circuit.size() - 1];
        for (int i = 0; i < edges.length; i++) {
            edges[i] = arc(circuit.get(i), circuit.get(i + 1));
            if (edges[i] * RADIUS < MIN_EDGE_METERS || PI - edges[i] < 1e-7)
                throw new IllegalArgumentException("Уточните соседние точки маршрута");
        }
        List<Point> shape = roundTurns ? rounded(circuit, edges) : circuit;
        long mixedSeed = seed ^ (seed >>> 32);
        geometry = laps == null && varyPath ? varied(shape, new Random(mixedSeed)) : shape;
        Random pace = varyPace ? new Random(~mixedSeed) : null;
        pacePhase = pace == null ? 0 : pace.nextDouble() * 2 * PI;
        paceDetailPhase = pace == null ? 0 : pace.nextDouble() * 2 * PI;
        cumulative = new double[geometry.size()];
        for (int i = 1; i < geometry.size(); i++)
            cumulative[i] = cumulative[i - 1] + arc(geometry.get(i - 1), geometry.get(i)) * RADIUS;
        if (!Double.isFinite(durationSeconds())) throw new IllegalArgumentException("Укажите большую скорость");
    }

    public List<Point> geometry() { return geometry; }

    public double durationSeconds() { return distanceMeters() / meanMps; }

    public double distanceMeters() { return laps == null ? lapMeters() : laps.meters(); }

    public double lapMeters() { return cumulative[cumulative.length - 1]; }

    public List<Point> displayGeometry() {
        if (laps == null) return geometry;
        if (laps.gpsMeters() == 0) {
            if (laps.meters() >= lapMeters()) return geometry;
            int endpoint = Arrays.binarySearch(cumulative, laps.meters());
            if (endpoint >= 0) return geometry.subList(0, endpoint + 1);
            var trace = new ArrayList<>(geometry.subList(0, -endpoint - 1));
            trace.add(pointAtDistance(laps.meters(), 0).point());
            return trace;
        }
        double shown = min(distanceMeters(), lapMeters() * 5);
        int steps = (int) max(1, min(2500, ceil(shown / 2)));
        var trace = new ArrayList<Point>(steps + 1);
        for (int i = 0; i <= steps; i++) trace.add(pointAtDistance(shown * i / steps, 0).point());
        return trace;
    }

    double progressAt(double elapsedSeconds) {
        double fraction = max(0, min(1, elapsedSeconds / durationSeconds()));
        return pacedProgress(profile.progress(fraction));
    }

    double elapsedAtProgress(double progress) {
        if (progress <= 0) return 0;
        if (progress >= 1) return durationSeconds();
        double low = 0, high = 1;
        for (int i = 0; i < 48; i++) {
            double middle = (low + high) / 2;
            if (pacedProgress(profile.progress(middle)) < progress) low = middle;
            else high = middle;
        }
        return durationSeconds() * ((low + high) / 2);
    }

    private double pacedProgress(double progress) {
        if (progress <= 0 || progress >= 1) return progress;
        if (simulation != null) return simulation.progress(progress);
        if (!varyPace) return progress;
        double phase = 2 * PI * progress + pacePhase;
        double detail = 6 * PI * progress + paceDetailPhase;
        return max(0, min(1, progress + PACE_SWING * (sin(phase) - sin(pacePhase)) / (2 * PI)
                + PACE_DETAIL * (sin(detail) - sin(paceDetailPhase)) / (6 * PI)));
    }

    private static List<Point> close(List<Point> points) {
        Point start = points.get(0);
        Point finish = points.get(points.size() - 1);
        if (start.equals(finish)) return points;
        var circuit = new ArrayList<>(points);
        if (arc(start, finish) * RADIUS < MIN_EDGE_METERS) circuit.set(circuit.size() - 1, start);
        else circuit.add(start);
        return Collections.unmodifiableList(circuit);
    }

    private static double arc(Point a, Point b) {
        double h = pow(sin(toRadians(b.lat - a.lat) / 2), 2)
                + cos(toRadians(a.lat)) * cos(toRadians(b.lat)) * pow(sin(toRadians(b.lon - a.lon) / 2), 2);
        return 2 * asin(sqrt(min(1, h)));
    }

    private static List<Point> rounded(List<Point> points, double[] edges) {
        var shape = new ArrayList<Point>();
        shape.add(points.get(0));
        for (int i = 1; i < points.size() - 1; i++) {
            Point corner = points.get(i);
            double cut = min(5 / RADIUS, 0.2 * min(edges[i - 1], edges[i]));
            Point entry = advance(corner, bearing(corner, points.get(i - 1)), cut);
            Point exit = advance(corner, bearing(corner, points.get(i + 1)), cut);
            shape.add(entry);
            for (int step = 1; step < 8; step++) {
                double t = step / 8.0;
                Point left = interpolate(entry, corner, t);
                Point right = interpolate(corner, exit, t);
                shape.add(interpolate(left, right, t));
            }
            shape.add(exit);
        }
        shape.add(points.get(points.size() - 1));
        return Collections.unmodifiableList(shape);
    }

    private static List<Point> varied(List<Point> points, Random random) {
        var shape = new ArrayList<Point>();
        shape.add(points.get(0));
        for (int i = 1; i < points.size(); i++) {
            Point a = points.get(i - 1), b = points.get(i);
            double meters = arc(a, b) * RADIUS;
            if (meters >= MIN_EDGE_METERS) {
                int steps = min(3, 1 + (int) (meters / 20));
                double limit = min(4, meters * 0.05);
                double phase = random.nextDouble() * 2 * PI;
                double detailPhase = random.nextDouble() * 2 * PI;
                for (int step = 1; step <= steps; step++) {
                    double fraction = (double) step / (steps + 1);
                    double offset = limit * sin(PI * fraction) * (0.7 * sin(PI * fraction + phase)
                            + 0.3 * sin(3 * PI * fraction + detailPhase));
                    Point center = interpolate(a, b, fraction);
                    shape.add(advance(center, bearing(center, b) + PI / 2, offset / RADIUS));
                }
            }
            shape.add(b);
        }
        return Collections.unmodifiableList(shape);
    }

    private static Point interpolate(Point a, Point b, double fraction) {
        return advance(a, bearing(a, b), arc(a, b) * fraction);
    }

    private static double bearing(Point a, Point b) {
        double angle = toRadians(b.lon - a.lon);
        double x = cos(toRadians(b.lat)) * sin(angle);
        double y = cos(toRadians(a.lat)) * sin(toRadians(b.lat))
                - sin(toRadians(a.lat)) * cos(toRadians(b.lat)) * cos(angle);
        return atan2(x, y);
    }

    public Fix sample(double elapsedSeconds) {
        double t = max(0, elapsedSeconds / durationSeconds());
        if (t >= 1) {
            return laps == null ? new Fix(geometry.get(geometry.size() - 1), 0, 0)
                    : new Fix(pointAtDistance(distanceMeters(), 0).point(), 0, 0);
        }
        double progress = profile.progress(t);
        double rate = profile.rate(t);
        if (simulation != null) {
            rate *= simulation.rate(progress);
        } else if (varyPace) {
            double phase = 2 * PI * progress + pacePhase;
            double detail = 6 * PI * progress + paceDetailPhase;
            rate *= 1 + PACE_SWING * cos(phase) + PACE_DETAIL * cos(detail);
        }
        return pointAtDistance(distanceMeters() * pacedProgress(progress), meanMps * rate);
    }

    private Fix pointAtDistance(double traveled, double speed) {
        double distance = laps == null ? traveled : traveled % lapMeters();
        int index = Arrays.binarySearch(cumulative, distance);
        int segment = min(geometry.size() - 2, index >= 0 ? index : -index - 2);
        Point a = geometry.get(segment), b = geometry.get(segment + 1);
        double course = bearing(a, b);
        double arc = (distance - cumulative[segment]) / RADIUS;
        Point point = arc == 0 ? a : advance(a, course, arc);
        Point observed = simulation == null ? point : simulation.observed(point, traveled);
        return new Fix(observed, speed, (toDegrees(bearing(point, b)) + 360) % 360);
    }

    static Point advance(Point a, double course, double arc) {
        double lat = toRadians(a.lat);
        double north = sin(arc) * cos(course);
        double east = sin(arc) * sin(course);
        double horizontal = cos(lat) * cos(arc) - sin(lat) * north;
        double vertical = sin(lat) * cos(arc) + cos(lat) * north;
        double nextLat = toDegrees(atan2(vertical, hypot(horizontal, east)));
        double nextLon = a.lon + toDegrees(atan2(east, horizontal));
        return new Point(nextLat, (nextLon + 540) % 360 - 180);
    }
}
