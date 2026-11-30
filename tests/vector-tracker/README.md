# XRoute GPS fixture

This separate APK uses Android's public GPS listener. Its foreground location service stays subscribed while the XRoute editor is on screen. It logs the provider, coordinates, and monotonic timestamp of each fix under `XRouteGpsFixture`.

Build with JDK 17 and Android SDK Platform and Build Tools 36. Set `FIXTURE_APK` to the desired output file.

```sh
tests/vector-tracker/build "$FIXTURE_APK"
```

Install on a disposable Android 12 or newer emulator using its explicit serial and isolated ADB server. The build signs the APK with a temporary key. Uninstall the old fixture before installing a fresh build on the same disposable emulator.

```sh
adb -s "$ANDROID_SERIAL" install -g "$FIXTURE_APK"
adb -s "$ANDROID_SERIAL" shell am start -n io.github.kauri_off.xroute.testtracker/.Tracker
adb -s "$ANDROID_SERIAL" emu geo fix -122.084 37.422
adb -s "$ANDROID_SERIAL" logcat -s XRouteGpsFixture:I
```

For a Vector check, enable XRoute with only the fixture in its scope and relaunch the fixture after applying that scope. Confirm the initial coordinates match the emulator fix. In XRoute, start a route far from those coordinates and check that the editor reports a loaded module and the fixture receives multiple changing route fixes. Stop playback, send a new emulator fix, and check that the same fixture process returns to native GPS coordinates.
