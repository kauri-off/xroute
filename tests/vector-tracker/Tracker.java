package io.github.kauri_off.xroute.testtracker;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import android.widget.TextView;
import java.util.Locale;

public final class Tracker extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status = new TextView(this);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startForegroundService(new Intent(this, GpsService.class));
            status.setText("Listening for GPS fixes in logcat (XRouteGpsFixture).");
        } else {
            status.setText("Grant precise location and relaunch the fixture.");
        }
        setContentView(status);
    }

    public static final class GpsService extends Service {
        private LocationManager locations;
        private final LocationListener listener = fix -> Log.i("XRouteGpsFixture", String.format(Locale.ROOT,
                "fix provider=%s lat=%.7f lon=%.7f elapsedNs=%d", fix.getProvider(), fix.getLatitude(),
                fix.getLongitude(), fix.getElapsedRealtimeNanos()));

        @Override public void onCreate() {
            super.onCreate();
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("gps", "GPS fixture", NotificationManager.IMPORTANCE_LOW));
            startForeground(1, new Notification.Builder(this, "gps")
                    .setContentTitle("XRoute GPS fixture").setSmallIcon(android.R.drawable.ic_menu_mylocation).build());
            locations = getSystemService(LocationManager.class);
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, new LocationRequest.Builder(1000).build(),
                    getMainExecutor(), listener);
        }

        @Override public IBinder onBind(Intent intent) {
            return null;
        }

        @Override public void onDestroy() {
            locations.removeUpdates(listener);
            super.onDestroy();
        }
    }
}
