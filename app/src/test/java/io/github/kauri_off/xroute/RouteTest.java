package io.github.kauri_off.xroute;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class RouteTest {
    @Test public void followsDistanceAcrossUnequalLegsAndDateLine() {
        Route route = new Route(List.of(new Route.Point(0, 179), new Route.Point(0, -180),
                new Route.Point(0, -178)), 2, Route.Profile.LINEAR);
        double degree = Math.toRadians(1) * 6371008.8;
        assertEquals(-179.5, route.sample(1.5 * degree / 2).point().lon(), 1e-8);
        assertEquals(90, route.sample(degree).bearingDegrees(), 1e-8);
        assertEquals(179, route.sample(-1).point().lon(), 1e-8);
        assertEquals(new Route.Fix(new Route.Point(0, -178), 0, 0), route.sample(2 * degree));
    }

    @Test public void leavesNorthPoleAlongDestinationMeridian() {
        Route route = new Route(List.of(new Route.Point(90, 5), new Route.Point(80, 125)),
                1, Route.Profile.LINEAR);
        var midpoint = route.sample(route.durationSeconds() / 2).point();
        assertEquals(85, midpoint.lat(), 1e-8);
        assertEquals(125, midpoint.lon(), 1e-8);
    }

    @Test public void speedMatchesTravelledDistance() {
        for (Route.Profile profile : Route.Profile.values()) {
            Route route = new Route(List.of(new Route.Point(0, 0), new Route.Point(0, 1)), 2, profile);
            for (int time : new int[]{100, 12000, 51000}) {
                double delta = route.sample(time + 0.5).point().lon() - route.sample(time - 0.5).point().lon();
                assertEquals(Math.toRadians(delta) * 6371008.8, route.sample(time).speedMps(), 1e-6);
            }
        }
    }

    @Test public void closesTheRouteExactlyOnce() {
        var start = new Route.Point(55, 37);
        var finish = new Route.Point(55, 37.01);
        var points = List.of(start, new Route.Point(55.01, 37), finish);
        var closedPoints = List.of(start, points.get(1), finish, start);
        Route open = new Route(points, 2, Route.Profile.LINEAR);
        Route closed = new Route(points, 2, Route.Profile.LINEAR, false, true, false, false, 0);
        Route alreadyClosed = new Route(closedPoints, 2, Route.Profile.LINEAR, false, true, false, false, 0);
        assertEquals(points, closed.points);
        assertEquals(closedPoints, closed.geometry());
        assertEquals(closed.geometry(), alreadyClosed.geometry());
        assertEquals(closed.durationSeconds(), alreadyClosed.durationSeconds(), 0);
        assertEquals(finish, closed.sample(open.durationSeconds()).point());
        var returning = closed.sample((open.durationSeconds() + closed.durationSeconds()) / 2).point();
        assertTrue(returning.lon() > start.lon() && returning.lon() < finish.lon());
        var stopped = new Route.Fix(start, 0, 0);
        assertEquals(stopped, closed.sample(closed.durationSeconds()));
        assertEquals(stopped, closed.sample(closed.durationSeconds() * 2 + 5));
    }

    @Test public void treatsDateLineAliasesAsTheSameClosurePoint() {
        var start = new Route.Point(50, 180);
        var middle = new Route.Point(50.01, 179.99);
        var finish = new Route.Point(50, -180);
        Route route = new Route(List.of(start, middle, finish), 2, Route.Profile.LINEAR,
                false, true, false, false, 0);
        assertEquals(List.of(start, middle, start), route.geometry());
        assertEquals(start, route.sample(0).point());
    }

    @Test public void closesAndVariesTheMaximumSizeRouteWithBoundedGeometry() {
        var points = new ArrayList<Route.Point>();
        for (int i = 0; i < 2000; i++) points.add(new Route.Point((i % 2) * .0001, i * .0002));
        var rounded = new Route(points, 2, Route.Profile.LINEAR, true, true, false, false, 0);
        var varied = new Route(points, 2, Route.Profile.LINEAR, true, true, true, true, 0);
        assertEquals(points, varied.points);
        assertTrue(varied.geometry().size() > rounded.geometry().size());
        assertTrue(varied.geometry().size() <= 4 * rounded.geometry().size());
        assertEquals(points.get(0), varied.sample(0).point());
        assertEquals(points.get(0), varied.sample(varied.durationSeconds()).point());
    }

    @Test public void pathVariationIsSeededBoundedAndIndependentOfPace() {
        var points = List.of(new Route.Point(0, 0), new Route.Point(0, .005), new Route.Point(0, .009));
        Route path = new Route(points, 2, Route.Profile.LINEAR, false, false, true, false, 42);
        Route both = new Route(points, 2, Route.Profile.LINEAR, false, false, true, true, 42);
        Route rerolled = new Route(points, 2, Route.Profile.LINEAR, false, false, true, false, 43);
        assertEquals(path.geometry(), both.geometry());
        assertNotEquals(points, path.geometry());
        assertNotEquals(path.geometry(), rerolled.geometry());
        assertTrue(path.geometry().contains(points.get(1)));
        assertEquals(points.get(0), path.sample(0).point());
        assertEquals(points.get(2), path.sample(path.durationSeconds()).point());
        for (int i = 0; i <= 100; i++) {
            var fix = path.sample(path.durationSeconds() * i / 100);
            assertTrue(Math.abs(Math.toRadians(fix.point().lat()) * 6371008.8) <= 4);
            assertEquals(i == 100 ? 0 : 2, fix.speedMps(), 0);
        }
    }

    @Test public void paceVariationPreservesDurationAndMatchesMonotonicTravel() {
        var points = List.of(new Route.Point(0, 0), new Route.Point(0, .01));
        for (Route.Profile profile : Route.Profile.values()) {
            Route base = new Route(points, 2, profile);
            Route varied = new Route(points, 2, profile, false, false, false, true, 42);
            Route rerolled = new Route(points, 2, profile, false, false, false, true, 43);
            double duration = base.durationSeconds();
            assertEquals(duration, varied.durationSeconds(), 0);
            assertEquals(points, varied.geometry());
            assertNotEquals(base.sample(duration / 3), varied.sample(duration / 3));
            assertNotEquals(varied.sample(duration / 3), rerolled.sample(duration / 3));
            var previous = varied.sample(0).point();
            assertEquals(points.get(0), previous);
            for (int i = 1; i < 100; i++) {
                double t = i * duration / 100;
                var fix = varied.sample(t);
                assertTrue(fix.point().lon() > previous.lon());
                double speed = base.sample(t).speedMps();
                assertTrue(fix.speedMps() >= speed * .8 && fix.speedMps() <= speed * 1.2);
                double delta = varied.sample(t + .01).point().lon() - varied.sample(t - .01).point().lon();
                assertEquals(fix.speedMps(), Math.toRadians(delta) * 6371008.8 / .02, 1e-5);
                previous = fix.point();
            }
            assertEquals(new Route.Fix(points.get(1), 0, 0), varied.sample(duration));
        }
    }

    @Test public void repeatsUntilDistanceAndStopsAtPartialLap() {
        var points = loopPoints();
        var once = new Route(points, 2, Route.Profile.LINEAR, false, true, false, false, 0);
        double lap = once.distanceMeters();
        var repeated = repeat(points, lap * 2.25, 0, 0, 42);
        assertEquals(lap * 2.25 / 2, repeated.durationSeconds(), 1e-9);
        assertEquals(points.get(0), repeated.sample(lap / 2).point());
        assertEquals(2, repeated.sample(lap / 2).speedMps(), 0);
        assertEquals(once.sample(lap / 8).point().lat(), repeated.sample(repeated.durationSeconds()).point().lat(), 1e-9);
        assertEquals(once.sample(lap / 8).point().lon(), repeated.sample(repeated.durationSeconds()).point().lon(), 1e-9);
        assertEquals(0, repeated.sample(repeated.durationSeconds()).speedMps(), 0);
        assertEquals(repeated.sample(repeated.durationSeconds()), repeated.sample(repeated.durationSeconds() + 100));
    }

    @Test public void observedTracksStayCloseAndDifferOnTheNextLap() {
        var points = loopPoints();
        double lap = repeat(points, 1000, 0, 0, 42).lapMeters();
        var ideal = repeat(points, lap * 2.25, 0, 0, 42);
        var noisy = repeat(points, lap * 2.25, 0, 8, 42);
        var restored = repeat(points, lap * 2.25, 0, 8, 42);
        var rerolled = repeat(points, lap * 2.25, 0, 8, 43);
        assertNotEquals(noisy.sample(10).point(), noisy.sample(lap / 2 + 10).point());
        assertNotEquals(noisy.sample(10).point(), rerolled.sample(10).point());
        for (int second = 0; second < noisy.durationSeconds(); second++) {
            var fix = noisy.sample(second);
            var exact = ideal.sample(second);
            assertEquals(restored.sample(second), fix);
            assertTrue(metersBetween(fix.point(), exact.point()) <= 8.00001);
            assertEquals(exact.speedMps(), fix.speedMps(), 0);
        }
        assertTrue(metersBetween(noisy.sample(lap / 2 - .01).point(), noisy.sample(lap / 2 + .01).point()) < .15);
        assertTrue(noisy.displayGeometry().size() <= 2501);
    }

    @Test public void paceSliderBoundsTheSpeedAndPreservesTheFinishTime() {
        var constant = repeat(loopPoints(), 1000, 0, 0, 42);
        var variable = repeat(loopPoints(), 1000, 40, 0, 42);
        assertEquals(constant.durationSeconds(), variable.durationSeconds(), 0);
        assertEquals(constant.sample(constant.durationSeconds()), variable.sample(variable.durationSeconds()));
        assertNotEquals(constant.sample(10).speedMps(), variable.sample(10).speedMps());
        for (int t = 1; t < 500; t++) {
            double speed = variable.sample(t).speedMps();
            assertTrue(speed >= 1.2 && speed <= 2.8);
            assertEquals(t, variable.elapsedAtProgress(variable.progressAt(t)), 1e-9);
        }
    }

    @Test public void preservesCornersInTheDisplayedPartialLap() {
        var corner = new Route.Point(.0002, 0);
        var points = List.of(new Route.Point(0, 0), corner, new Route.Point(.0002, 1));
        var route = repeat(points, 100_000, 0, 0, 42);
        assertEquals(corner, route.displayGeometry().get(1));
        assertEquals(route.sample(route.durationSeconds()).point(), route.displayGeometry().get(2));
    }

    @Test public void largeGpsSpreadDriftsGraduallyAlongStraightSections() {
        var route = repeat(loopPoints(), 1000, 0, 50, 42);
        for (int t = 1; t < 50; t++) {
            assertTrue(route.sample(t).point().lon() > route.sample(t - 1).point().lon());
        }
    }

    private static List<Route.Point> loopPoints() {
        return List.of(new Route.Point(0, 0), new Route.Point(0, .001),
                new Route.Point(.001, .001), new Route.Point(.001, 0));
    }

    private static Route repeat(List<Route.Point> points, double meters, double pace, double gps, long seed) {
        return new Route(points, 2, Route.Profile.LINEAR, false, false, false, false, seed,
                new LapSimulation.Settings(meters, pace, gps));
    }

    private static double metersBetween(Route.Point a, Route.Point b) {
        return Math.toRadians(Math.hypot(a.lat() - b.lat(), a.lon() - b.lon())) * Route.RADIUS;
    }

    @Test(expected = IllegalArgumentException.class) public void rejectsRepeatedWaypoint() {
        new Route(List.of(new Route.Point(1, 2), new Route.Point(1, 2)), 1, Route.Profile.WAVE);
    }
}
