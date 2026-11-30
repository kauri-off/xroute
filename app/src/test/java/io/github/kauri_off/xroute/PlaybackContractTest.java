package io.github.kauri_off.xroute;

import org.json.JSONObject;
import org.junit.Test;
import java.io.IOException;
import java.util.List;
import static org.junit.Assert.*;

public class PlaybackContractTest {
    private final List<Route.Point> points = List.of(new Route.Point(55.75, 37.6),
            new Route.Point(55.75, 37.61), new Route.Point(55.751, 37.61));

    @Test public void publishesRepeatSettingsAndPreservesDistanceWhenUpdatingTarget() throws Exception {
        var route = new Route(points, 2, Route.Profile.LINEAR, false, false, false, false, 55,
                new LapSimulation.Settings(1000, 30, 6));
        var replacement = new Route(points, 2, Route.Profile.LINEAR, false, false, false, false, 55,
                new LapSimulation.Settings(1500, 30, 6));
        var original = new Session("org.example.tracker", 1000, route);
        long changeTime = 51000;
        var restored = Session.decode(original.updatedAt(changeTime, replacement).encode());
        assertEquals(replacement.laps, restored.route().laps);
        var previous = route.sample(original.elapsedAt(changeTime)).point();
        var next = restored.route().sample(restored.elapsedAt(changeTime)).point();
        assertEquals(previous.lat(), next.lat(), 1e-9);
        assertEquals(previous.lon(), next.lon(), 1e-9);
        assertEquals(route.sample(original.elapsedAt(changeTime)).speedMps(),
                restored.route().sample(restored.elapsedAt(changeTime)).speedMps(), 1e-9);
        assertEquals(750, restored.route().durationSeconds(), 0);
        assertTrue(restored.route().closed);
    }

    @Test public void rejectsReducingTheTargetBelowTheAlreadyTraveledDistance() {
        var route = new Route(points, 2, Route.Profile.LINEAR, false, false, false, false, 55,
                new LapSimulation.Settings(1000, 0, 0));
        var replacement = new Route(points, 2, Route.Profile.LINEAR, false, false, false, false, 55,
                new LapSimulation.Settings(100, 0, 0));
        var original = new Session("org.example.tracker", 1000, route);
        assertThrows(IllegalArgumentException.class, () -> original.updatedAt(101000, replacement));
    }

    @Test public void roundTripKeepsWaypointsAndCurveAcrossProcesses() throws Exception {
        Route curved = new Route(points, 1.5, Route.Profile.SMOOTH, true);
        Session session = new Session("dev.walk.tracker", 12345, curved);
        String encoded = session.encode();
        Route decoded = Session.decode(encoded).route();
        assertEquals(points, decoded.points);
        assertEquals(curved.geometry(), decoded.geometry());
        assertFalse(decoded.geometry().contains(points.get(1)));
        assertEquals(points.get(0), decoded.geometry().get(0));
        assertEquals(points.get(2), decoded.sample(decoded.durationSeconds() + 1).point());
        assertFalse(decoded.closed);
        assertFalse(decoded.varyPath);
        assertFalse(decoded.varyPace);
        assertEquals(0L, decoded.seed);
        var old = new JSONObject(encoded);
        assertEquals(2, old.getInt("v"));
        old.put("v", 1);
        old.remove("roundTurns");
        Route straight = Session.decode(old.toString()).route();
        assertEquals(points, straight.geometry());
        assertTrue(decoded.durationSeconds() < straight.durationSeconds());
    }

    @Test public void liveUpdatePreservesDistanceProgressAcrossProfileAndSpeedChanges() throws Exception {
        var original = new Session("dev.walk.tracker", 1000, new Route(points, 1, Route.Profile.LINEAR));
        long appliedAt = 121000;
        var updated = original.updatedAt(appliedAt, new Route(points, 2, Route.Profile.SMOOTH));
        String encoded = updated.encode();
        assertEquals(3, new JSONObject(encoded).getInt("v"));
        var decoded = Session.decode(encoded);
        var before = original.route().sample(original.elapsedAt(appliedAt)).point();
        var after = decoded.route().sample(decoded.elapsedAt(appliedAt)).point();
        assertEquals(before.lat(), after.lat(), 1e-9);
        assertEquals(before.lon(), after.lon(), 1e-9);
        assertEquals(appliedAt, decoded.startMs());
        assertTrue(decoded.offsetSeconds() > 0);
        assertEquals(decoded.offsetSeconds() + 10, decoded.elapsedAt(appliedAt + 10000), 1e-9);
    }

    @Test(expected = IllegalStateException.class) public void cannotApplyToFinishedSession() {
        var route = new Route(points, 1, Route.Profile.LINEAR);
        var session = new Session("dev.walk.tracker", 1000, route);
        session.updatedAt(1000 + (long) Math.ceil(route.durationSeconds() * 1000), route);
    }

    @Test public void roundTripKeepsTheSeedAndSamplesForThePublishedCircuit() throws Exception {
        long seed = Long.MIN_VALUE + 19;
        Route tuned = new Route(points, 1.5, Route.Profile.SMOOTH, true, true, true, true, seed);
        Session decoded = Session.decode(new Session("dev.walk.tracker", 12345, tuned).encode());
        assertEquals("dev.walk.tracker", decoded.target());
        assertEquals(12345L, decoded.startMs());
        Route published = decoded.route();
        assertTrue(published.closed);
        assertTrue(published.varyPath);
        assertTrue(published.varyPace);
        assertEquals(seed, published.seed);
        assertEquals(points, published.points);
        assertEquals(tuned.geometry(), published.geometry());
        assertEquals(tuned.durationSeconds(), published.durationSeconds(), 0);
        for (int i = 0; i <= 20; i++) {
            double elapsed = i * tuned.durationSeconds() / 20;
            assertEquals(tuned.sample(elapsed), published.sample(elapsed));
        }
        assertEquals(new Route.Fix(points.get(0), 0, 0), published.sample(published.durationSeconds()));
    }

    @Test public void applyingNewPaceKeepsThePublishedPosition() throws Exception {
        var original = new Session("dev.walk.tracker", 1000,
                new Route(points, 1, Route.Profile.LINEAR, false, true, false, true, 41));
        var next = new Route(points, 2, Route.Profile.SMOOTH, false, true, false, true, 42);
        long appliedAt = 121000;
        var updated = original.updatedAt(appliedAt, next);
        var decoded = Session.decode(updated.encode());
        var before = original.route().sample(original.elapsedAt(appliedAt)).point();
        var after = decoded.route().sample(decoded.elapsedAt(appliedAt)).point();
        assertEquals(before.lat(), after.lat(), 1e-9);
        assertEquals(before.lon(), after.lon(), 1e-9);
        assertEquals(updated.offsetSeconds(), decoded.offsetSeconds(), 0);
        assertEquals(next.seed, decoded.route().seed);
    }

    @Test public void repeatedLegJoinIsRemoved() throws Exception {
        var result = WalkingDirections.decode("{\"trip\":{\"legs\":[{\"shape\":\"??AA\"},{\"shape\":\"AAAA\"}]}}");
        assertEquals(List.of(new Route.Point(0, 0), new Route.Point(.000001, .000001),
                new Route.Point(.000002, .000002)), result);
    }

    @Test(expected = IllegalArgumentException.class) public void rejectsOverflowingDuration() {
        new Route(points, Double.MIN_VALUE, Route.Profile.SMOOTH);
    }

    @Test(expected = IOException.class) public void rejectsTruncatedShape() throws Exception {
        WalkingDirections.decode("{\"trip\":{\"legs\":[{\"shape\":\"?_\"}]}}");
    }

    @Test(expected = IllegalArgumentException.class) public void cannotTargetCompanion() {
        new Session(BuildConfig.APPLICATION_ID, 1, new Route(points, 1, Route.Profile.LINEAR));
    }
}
