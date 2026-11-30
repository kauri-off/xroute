package io.github.kauri_off.xroute;

import android.Manifest;
import android.app.AppComponentFactory;
import android.app.AppOpsManager;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Process;
import android.os.ResultReceiver;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.GrantPermissionRule;
import com.google.android.gms.location.Granularity;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedInterface.Chain;
import io.github.libxposed.api.XposedInterface.HookBuilder;
import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedInterface.Hooker;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;
import io.github.libxposed.api.error.HookFailedError;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ModuleEntryTest {
    private static final String TARGET = "org.example.tracker";
    private static final String OTHER = "org.example.other";
    private static final String GPS = LocationManager.GPS_PROVIDER;
    private static final Executor DIRECT = Runnable::run;

    private final ClassLoader loader = ModuleEntryTest.class.getClassLoader();
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final SharedPreferences preferences = context.getSharedPreferences("module-entry-test", Context.MODE_PRIVATE);
    private final Route route = new Route(Arrays.asList(new Route.Point(10, 20), new Route.Point(10.02, 20)),
            10, Route.Profile.LINEAR);
    private long start;

    @Rule public final GrantPermissionRule locationPermission = GrantPermissionRule.grant(
            Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION);

    @Before public void publish() throws Exception {
        start = System.currentTimeMillis() - 10_000;
        publishRoute();
    }

    private void publishRoute() throws Exception {
        assertTrue(preferences.edit().putString(Session.KEY, new Session(TARGET, start, route).encode()).commit());
    }

    @After public void clear() {
        assertTrue(preferences.edit().clear().commit());
    }

    @Test public void packageReadySkipsCompanionAndSecondaryPackage() throws Exception {
        var companion = load(context.getPackageName(), true);
        assertTrue(companion.hooks.isEmpty());
        assertEquals(0, companion.preferencesReads);

        var secondary = load(TARGET, false);
        assertTrue(secondary.hooks.isEmpty());
        assertEquals(0, secondary.preferencesReads);
    }

    @Test public void queuedFixUsesPublishedRouteOffset() throws Exception {
        double offset = 30;
        var session = new Session(TARGET, start, route, offset);
        assertTrue(preferences.edit().putString(Session.KEY, session.encode()).commit());
        var source = new SessionPlayback(TARGET, preferences, error -> fail(error.toString()));
        var snapshot = source.snapshot();
        var queued = snapshot.sampleForDelivery(GPS, start - 1_000, 1_000_000_000L);
        Location fix = queued.location();
        assertNotNull(fix);
        var expected = route.sample(offset).point();
        assertEquals(expected.lat(), fix.getLatitude(), 1e-9);
        assertEquals(expected.lon(), fix.getLongitude(), 1e-9);
        assertEquals(start - 1_000, fix.getTime());
        assertEquals(1_000_000_000L, fix.getElapsedRealtimeNanos());
        fix.setTime(start + 10_000);
        source.delivered(queued);
        var receipt = source.lastDelivery(start);
        assertEquals(start, receipt.fixWallTimeMs());
        assertEquals(expected, receipt.fix(session).point());

        var updated = session.updatedAt(start + 2_000, route);
        assertTrue(preferences.edit().putString(Session.KEY, updated.encode()).commit());
        var late = snapshot.sampleForDelivery(GPS, start + 3_000, 2_000_000_000L);
        assertEquals(start, late.sessionStartMs());
        assertNull(source.lastDelivery(start));
        var current = source.sampleForDelivery(GPS, start + 3_000, 2_000_000_000L);
        assertEquals(updated.startMs(), current.sessionStartMs());
        source.delivered(current);
        var newReceipt = source.lastDelivery(updated.startMs());
        assertNotNull(newReceipt);
        source.delivered(late);
        assertSame(newReceipt, source.lastDelivery(updated.startMs()));
        assertNull(source.lastDelivery(start));
    }

    @Test public void androidLastAndListenerDeliveryUseRuntimeSignatures() throws Throwable {
        try (ActivityScenario<Editor> screen = ActivityScenario.launch(Editor.class)) {
            screen.onActivity(activity -> assertFineLocationAllowed());
            assertAndroidDelivery();
        }
    }

    private void assertAndroidDelivery() throws Throwable {
        var framework = load(TARGET, true);
        assertEquals(1, framework.preferencesReads);
        var manager = context.getSystemService(LocationManager.class);
        assertNotNull(manager);
        var app = attachTracker(framework, TARGET);

        Location first = fix(GPS, start - 1_000, 1_000_000_000L);
        Location second = fix(GPS, start + 2_000, 2_000_000_000L);
        List<Location> originals = Build.VERSION.SDK_INT >= 31 ? Arrays.asList(first, second) : Collections.singletonList(first);
        Method last = LocationManager.class.getMethod("getLastKnownLocation", String.class);
        assertRouteLast((Location) framework.dispatch(last, manager, (receiver, args) -> first, GPS));
        assertRouteLast((Location) framework.dispatch(last, manager, (receiver, args) -> null, GPS));
        if (Build.VERSION.SDK_INT >= 31) assertCurrentWithoutHardware(framework, manager);

        var received = new ArrayList<Location>();
        var timed = new LinkedBlockingQueue<Location>();
        LocationListener receiver = new LocationListener() {
            @Override public void onLocationChanged(Location fix) {
                if (fix.getElapsedRealtimeNanos() > second.getElapsedRealtimeNanos()) timed.add(fix);
                else received.add(fix);
            }
            @Override public void onLocationChanged(List<Location> fixes) { received.addAll(fixes); }
        };
        var upstream = new AtomicReference<LocationListener>();
        Origin request = (object, args) -> {
            upstream.set((LocationListener) args[args.length - 1]);
            assertNull(app.receipt(start));
            deliverGps(upstream.get(), originals);
            assertEquals(Math.max(start, originals.get(originals.size() - 1).getTime()),
                    app.receipt(start).fixWallTimeMs());
            return null;
        };
        if (Build.VERSION.SDK_INT >= 31) {
            Method updates = LocationManager.class.getMethod("requestLocationUpdates",
                    String.class, LocationRequest.class, Executor.class, LocationListener.class);
            framework.dispatch(updates, manager, request, GPS, new LocationRequest.Builder(1_000).build(), DIRECT, receiver);
        } else if (Build.VERSION.SDK_INT == 30) {
            Method updates = LocationManager.class.getMethod("requestLocationUpdates",
                    String.class, long.class, float.class, Executor.class, LocationListener.class);
            framework.dispatch(updates, manager, request, GPS, 1_000L, 0f, DIRECT, receiver);
        } else {
            Method updates = LocationManager.class.getMethod("requestLocationUpdates",
                    String.class, long.class, float.class, LocationListener.class);
            framework.dispatch(updates, manager, request, GPS, 1_000L, 0f, receiver);
        }
        assertBatch(originals, received);

        Location tick = timed.poll(4, TimeUnit.SECONDS);
        assertNotNull("Expected a route fix without an upstream callback", tick);
        assertEquals(GPS, tick.getProvider());
        assertEquals(20, tick.getLongitude(), .000001);
        assertTrue(tick.getLatitude() > 10);

        received.clear();
        app.allowFine = false;
        deliverGps(upstream.get(), originals);
        assertOriginals(originals, received);

        received.clear();
        app.allowFine = true;
        clear();
        deliverGps(upstream.get(), originals);
        assertOriginals(originals, received);

        Method remove = LocationManager.class.getMethod("removeUpdates", LocationListener.class);
        framework.dispatch(remove, manager, (object, args) -> {
            assertSame(upstream.get(), args[0]);
            return null;
        }, receiver);
        timed.clear();
        assertNull(timed.poll(1500, TimeUnit.MILLISECONDS));
    }

    private static void deliverGps(LocationListener listener, List<Location> fixes) {
        if (Build.VERSION.SDK_INT >= 31) listener.onLocationChanged(fixes);
        else listener.onLocationChanged(fixes.get(0));
    }

    @android.annotation.TargetApi(31)
    @SuppressWarnings("unchecked")
    private void assertCurrentWithoutHardware(Dispatcher framework, LocationManager manager) throws Throwable {
        Method current = LocationManager.class.getMethod("getCurrentLocation", String.class, LocationRequest.class,
                CancellationSignal.class, Executor.class, Consumer.class);
        var original = new AtomicReference<Consumer<Location>>();
        Origin neverFix = (object, args) -> {
            original.set((Consumer<Location>) args[4]);
            return null;
        };
        var queue = new ArrayList<Runnable>();
        var fixes = new ArrayList<Location>();
        Executor queued = queue::add;
        Consumer<Location> receiver = fixes::add;
        LocationRequest request = new LocationRequest.Builder(1000).build();
        framework.dispatch(current, manager, neverFix, GPS, request, null, queued, receiver);
        assertTrue(fixes.isEmpty());
        assertEquals(1, queue.size());
        queue.remove(0).run();
        assertEquals(1, fixes.size());
        assertRouteLast(fixes.get(0));
        original.get().accept(null);
        assertEquals(1, fixes.size());

        CancellationSignal cancel = new CancellationSignal();
        framework.dispatch(current, manager, neverFix, GPS, request, cancel, queued, receiver);
        cancel.cancel();
        queue.remove(0).run();
        original.get().accept(null);
        assertEquals(1, fixes.size());
    }

    @Test public void fusedLastAndBatchedCallbackRespectPublishedTarget() throws Throwable {
        try (ActivityScenario<Editor> screen = ActivityScenario.launch(Editor.class)) {
            screen.onActivity(activity -> assertFineLocationAllowed());
            Location first = fix("fused", start - 1_000, 1_000_000_000L);
            Location second = fix("fused", start + 2_000, 2_000_000_000L);
            var batch = LocationResult.create(Arrays.asList(first, second));
            assertFusedDelivery(TARGET, true, batch);
            assertFusedDelivery(OTHER, false, batch);
        }
    }

    @Test public void fusedFactoryReturnsOriginalClientWhenHookRegistrationFails() throws Throwable {
        for (Throwable failure : List.of(new HookFailedError("rejected"), new IllegalStateException("rejected"),
                new NoClassDefFoundError("unavailable"))) {
            var framework = load(TARGET, true);
            framework.fusedClientHookFailure = failure;
            Method factory = LocationServices.class.getMethod("getFusedLocationProviderClient", Context.class);
            Object client = LocationServices.getFusedLocationProviderClient(context);
            assertSame(client, framework.dispatch(factory, null, (receiver, args) -> client, context));
            assertSame(client, framework.dispatch(factory, null, (receiver, args) -> client, context));
            assertEquals(1, framework.rejectedClientHooks);
        }
    }

    private void assertFusedDelivery(String pkg, boolean mapped, LocationResult batch) throws Throwable {
        var framework = load(pkg, true);
        var app = attachTracker(framework, pkg);
        Method factory = LocationServices.class.getMethod("getFusedLocationProviderClient", Context.class);
        Object client = framework.dispatch(factory, null,
                (receiver, args) -> LocationServices.getFusedLocationProviderClient((Context) args[0]), context);
        assertSame(loader, client.getClass().getClassLoader());
        Location original = batch.getLastLocation();
        Method last = client.getClass().getMethod("getLastLocation");
        Object task = framework.dispatch(last, client, (receiver, args) -> Tasks.forResult(original));
        Location lastFix = (Location) ((Task<?>) task).getResult();
        if (mapped) assertRouteLast(lastFix);
        else assertSame(original, lastFix);
        assertNull(app.receipt(start));

        var delivered = new AtomicReference<LocationResult>();
        var callback = new LocationCallback() {
            @Override public void onLocationResult(LocationResult result) { delivered.set(result); }
        };
        var upstream = new AtomicReference<LocationCallback>();
        var request = new com.google.android.gms.location.LocationRequest.Builder(1_000).build();
        Method updates = client.getClass().getMethod("requestLocationUpdates",
                com.google.android.gms.location.LocationRequest.class, Executor.class, LocationCallback.class);
        Origin subscribe = (receiver, args) -> {
            upstream.set((LocationCallback) args[2]);
            return Tasks.forResult(null);
        };
        framework.dispatch(updates, client, subscribe, request, DIRECT, callback);
        LocationCallback registered = upstream.get();
        Method deliver = registered.getClass().getMethod("onLocationResult", LocationResult.class);
        Origin delivery = (receiver, args) -> {
            ((LocationCallback) receiver).onLocationResult((LocationResult) args[0]);
            return null;
        };
        var callbackError = new IllegalStateException("Callback failed");
        assertSame(callbackError, assertThrows(IllegalStateException.class,
                () -> framework.dispatch(deliver, registered, (receiver, args) -> { throw callbackError; }, batch)));
        assertNull(app.receipt(start));
        framework.dispatch(deliver, registered, delivery, batch);
        LocationResult result = delivered.get();
        assertNotNull(result);
        if (mapped) {
            assertBatch(batch.getLocations(), result.getLocations());
            assertEquals(original.getTime(), app.receipt(start).fixWallTimeMs());
        } else {
            assertSame(batch, result);
            assertNull(app.receipt(start));
        }

        if (mapped) {
            clear();
            framework.dispatch(deliver, registered, delivery, batch);
            assertSame(batch, delivered.get());
            assertNull(app.receipt(start));
            publishRoute();

            var coarse = new com.google.android.gms.location.LocationRequest.Builder(request)
                    .setGranularity(Granularity.GRANULARITY_COARSE).build();
            framework.dispatch(updates, client, subscribe, coarse, DIRECT, callback);
            framework.dispatch(deliver, registered, delivery, batch);
            assertSame(batch, delivered.get());
            assertNull(app.receipt(start));
            framework.dispatch(updates, client, subscribe, request, DIRECT, callback);
            framework.dispatch(deliver, registered, delivery, batch);
            assertBatch(batch.getLocations(), delivered.get().getLocations());

            var distance = new com.google.android.gms.location.LocationRequest.Builder(request)
                    .setMinUpdateDistanceMeters(60).build();
            framework.dispatch(updates, client, subscribe, distance, DIRECT, callback);
            framework.dispatch(deliver, registered, delivery, batch);
            assertEquals(1, delivered.get().getLocations().size());
            assertEquals(start, app.receipt(start).fixWallTimeMs());
            delivered.set(null);
            framework.dispatch(deliver, registered, delivery, LocationResult.create(List.of(original)));
            assertNull(delivered.get());
            assertEquals(start, app.receipt(start).fixWallTimeMs());
        }

        Method remove = client.getClass().getMethod("removeLocationUpdates", LocationCallback.class);
        framework.dispatch(remove, client, (receiver, args) -> {
            assertSame(registered, args[0]);
            return Tasks.forResult(null);
        }, callback);
        framework.dispatch(deliver, registered, delivery, batch);
        assertSame(batch, delivered.get());
    }

    @Test public void fusedListenerConfirmsQueuedFixForThePublicationItSamples() throws Throwable {
        try (ActivityScenario<Editor> screen = ActivityScenario.launch(Editor.class)) {
            screen.onActivity(activity -> assertFineLocationAllowed());
            var framework = load(TARGET, true);
            var app = attachTracker(framework, TARGET);
            Method factory = LocationServices.class.getMethod("getFusedLocationProviderClient", Context.class);
            Object client = framework.dispatch(factory, null,
                    (receiver, args) -> LocationServices.getFusedLocationProviderClient((Context) args[0]), context);
            var received = new AtomicReference<Location>();
            var listener = new com.google.android.gms.location.LocationListener() {
                @Override public void onLocationChanged(Location location) { received.set(location); }
            };
            Method updates = client.getClass().getMethod("requestLocationUpdates",
                    com.google.android.gms.location.LocationRequest.class, Executor.class,
                    com.google.android.gms.location.LocationListener.class);
            var request = new com.google.android.gms.location.LocationRequest.Builder(1_000).build();
            framework.dispatch(updates, client, (receiver, args) -> Tasks.forResult(null), request, DIRECT, listener);
            Method deliver = listener.getClass().getMethod("onLocationChanged", Location.class);
            Location queued = fix("fused", start - 1_000, 1_000_000_000L);
            var updated = new Session(TARGET, start + 1, route, 30);
            framework.dispatch(deliver, listener, (receiver, args) -> {
                listener.onLocationChanged((Location) args[0]);
                assertNull(app.receipt(start));
                assertTrue(preferences.edit().putString(Session.KEY, updated.encode()).commit());
                return null;
            }, queued);
            assertRouteLast(received.get());
            assertNull(app.receipt(start));
            assertNull(app.receipt(updated.startMs()));

            framework.dispatch(deliver, listener, (receiver, args) -> {
                listener.onLocationChanged((Location) args[0]);
                return null;
            }, queued);
            assertEquals(queued.getTime(), received.get().getTime());
            assertEquals(queued.getElapsedRealtimeNanos(), received.get().getElapsedRealtimeNanos());
            var receipt = app.receipt(updated.startMs());
            assertNotNull(receipt);
            assertEquals(updated.startMs(), receipt.fixWallTimeMs());
            assertEquals(received.get().getLatitude(), receipt.fix(updated).point().lat(), 1e-9);
            assertEquals(received.get().getLongitude(), receipt.fix(updated).point().lon(), 1e-9);
        }
    }

    private void assertRouteLast(Location fix) {
        assertNotNull(fix);
        var expected = route.sample(Math.max(0, fix.getTime() - start) / 1_000.0).point();
        assertEquals(expected.lat(), fix.getLatitude(), 1e-9);
        assertEquals(expected.lon(), fix.getLongitude(), 1e-9);
    }

    private void assertBatch(List<Location> input, List<Location> delivered) {
        assertEquals(input.size(), delivered.size());
        for (int i = 0; i < input.size(); i++) {
            Location original = input.get(i);
            Location fix = delivered.get(i);
            assertNotSame(original, fix);
            assertEquals(55, original.getLatitude(), 0);
            assertEquals(original.getTime(), fix.getTime());
            assertEquals(original.getElapsedRealtimeNanos(), fix.getElapsedRealtimeNanos());
            assertRouteLast(fix);
        }
    }

    private static void assertOriginals(List<Location> input, List<Location> delivered) {
        assertEquals(input.size(), delivered.size());
        for (int i = 0; i < input.size(); i++) assertSame(input.get(i), delivered.get(i));
    }

    private void assertFineLocationAllowed() {
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        var appOps = context.getSystemService(AppOpsManager.class);
        assertEquals(AppOpsManager.MODE_ALLOWED, appOps.checkOpNoThrow(AppOpsManager.OPSTR_FINE_LOCATION,
                Process.myUid(), context.getOpPackageName()));
    }

    private Dispatcher load(String pkg, boolean first) throws Exception {
        var dispatcher = new Dispatcher();
        var module = (XposedModule) Class.forName("io.github.kauri_off.xroute.RouteModule", true, loader).getConstructor().newInstance();
        module.attachFramework(dispatcher.framework(), dispatcher.hooks::clear);
        assertEquals(XposedInterface.API_102, module.getApiVersion());
        module.onPackageReady(new Ready(pkg, first, loader));
        return dispatcher;
    }

    private TrackerApplication attachTracker(Dispatcher framework, String pkg) throws Throwable {
        var app = new TrackerApplication(pkg);
        Method attach = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
        framework.dispatch(attach, app, (receiver, args) -> {
            ((TrackerApplication) receiver).attach((Context) args[0]);
            return null;
        }, context);
        return app;
    }

    private static Location fix(String provider, long time, long elapsed) {
        Location fix = new Location(provider);
        fix.setLatitude(55);
        fix.setLongitude(37);
        fix.setTime(time);
        fix.setElapsedRealtimeNanos(elapsed);
        return fix;
    }

    private static final class TrackerApplication extends Application {
        private final String pkg;
        private BroadcastReceiver probe;
        volatile boolean allowFine = true;

        TrackerApplication(String pkg) { this.pkg = pkg; }

        void attach(Context context) { attachBaseContext(context); }
        @Override public String getPackageName() { return pkg; }

        @Override public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter,
                String permission, Handler scheduler) {
            probe = receiver;
            return null;
        }

        @Override public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter,
                String permission, Handler scheduler, int flags) {
            probe = receiver;
            return null;
        }

        DeliveryReceipt receipt(long sessionStartMs) {
            var captured = new AtomicReference<DeliveryReceipt>();
            var reply = new ResultReceiver(null) {
                @Override protected void onReceiveResult(int result, Bundle data) {
                    assertEquals(1, result);
                    captured.set(new DeliveryReceipt(data.getLong("fix"), data.getLong("elapsed")));
                }
            };
            probe.onReceive(this, new Intent().putExtra("session", sessionStartMs).putExtra("reply", reply));
            return captured.get();
        }

        @Override public int checkSelfPermission(String permission) {
            if (!allowFine && Manifest.permission.ACCESS_FINE_LOCATION.equals(permission)) {
                return PackageManager.PERMISSION_DENIED;
            }
            return super.checkSelfPermission(permission);
        }
    }

    private record Ready(String pkg, boolean first, ClassLoader loader) implements PackageReadyParam {
        @Override public String getPackageName() { return pkg; }
        @Override public ApplicationInfo getApplicationInfo() {
            var info = new ApplicationInfo();
            info.packageName = pkg;
            return info;
        }
        @Override public boolean isFirstPackage() { return first; }
        @Override public ClassLoader getDefaultClassLoader() { return loader; }
        @Override public ClassLoader getClassLoader() { return loader; }
        @Override public AppComponentFactory getAppComponentFactory() { return new AppComponentFactory(); }
    }

    private final class Dispatcher {
        final Map<Executable, Hooker> hooks = new HashMap<>();
        int preferencesReads;
        Throwable fusedClientHookFailure;
        int rejectedClientHooks;

        XposedInterface framework() {
            return (XposedInterface) Proxy.newProxyInstance(loader, new Class<?>[]{XposedInterface.class}, (p, method, args) -> {
                return switch (method.getName()) {
                    case "getApiVersion" -> XposedInterface.API_102;
                    case "getFrameworkProperties" -> XposedInterface.PROP_CAP_REMOTE;
                    case "getModuleApplicationInfo" -> context.getApplicationInfo();
                    case "getRemotePreferences" -> {
                        assertEquals(Session.GROUP, args[0]);
                        preferencesReads++;
                        yield preferences;
                    }
                    case "hook" -> builder((Executable) args[0]);
                    case "log" -> null;
                    default -> throw new AssertionError(method);
                };
            });
        }

        private HookBuilder builder(Executable executable) {
            return new HookBuilder() {
                private String id;

                @Override public HookBuilder setPriority(int priority) { return this; }
                @Override public HookBuilder setExceptionMode(XposedInterface.ExceptionMode mode) { return this; }
                @Override public HookBuilder setId(String name) {
                    id = name;
                    return this;
                }
                @Override public HookHandle intercept(Hooker hooker) {
                    if (fusedClientHookFailure != null && id.startsWith("xroute.fused.") && !id.equals("xroute.fused.factory")) {
                        rejectedClientHooks++;
                        if (fusedClientHookFailure instanceof RuntimeException error) throw error;
                        throw (Error) fusedClientHookFailure;
                    }
                    assertNull("Duplicate hook for " + executable, hooks.put(executable, hooker));
                    return new HookHandle() {
                        @Override public Executable getExecutable() { return executable; }
                        @Override public String getId() { return id; }
                        @Override public void unhook() { hooks.remove(executable); }
                        @Override public HookHandle replaceHook(Hooker replacement) {
                            hooks.put(executable, replacement);
                            return this;
                        }
                    };
                }
            };
        }

        Object dispatch(Method method, Object receiver, Origin origin, Object... arguments) throws Throwable {
            Hooker hook = hooks.get(method);
            assertNotNull("Missing hook for " + method, hook);
            return hook.intercept(new Invocation(method, receiver, origin, arguments));
        }
    }

    private record Invocation(Executable executable, Object receiver, Origin origin, Object[] arguments) implements Chain {
        @Override public Executable getExecutable() { return executable; }
        @Override public Object getThisObject() { return receiver; }
        @Override public List<Object> getArgs() { return Collections.unmodifiableList(Arrays.asList(arguments)); }
        @Override public Object getArg(int index) { return arguments[index]; }
        @Override public Object proceed() throws Throwable { return origin.call(receiver, arguments); }
        @Override public Object proceed(Object[] args) throws Throwable { return origin.call(receiver, args); }
        @Override public Object proceedWith(Object object) throws Throwable { return origin.call(object, arguments); }
        @Override public Object proceedWith(Object object, Object[] args) throws Throwable { return origin.call(object, args); }
    }

    private interface Origin {
        Object call(Object receiver, Object[] arguments) throws Throwable;
    }
}
