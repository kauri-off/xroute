# XRoute

Редактор и проигрыватель маршрутов для Android 10+. Для передачи координат выбранному приложению нужен Vector с libxposed API 102 и Remote Preferences.

1. Включите XRoute в Vector, добавьте трекер в область действия и перезапустите трекер.
2. Добавьте точки на карте или нарисуйте путь кнопкой с карандашом. Рисунок замыкается и включает повторение до заданной дистанции.
3. В настройках задайте скорость, дистанцию, колебания темпа и разброс GPS. Маршрут можно сохранить и проверить в предпросмотре.
4. Нажмите «Старт». «Применить правки» обновляет активный маршрут, «Заново» возвращает на старт, «Стоп» завершает сессию.

Модуль поддерживает GPS через Android LocationManager и публичный Fused Location Provider. [Проверка доставки](docs/playback-verification.md).

## Сборка

Нужны JDK 17 и Android SDK Platform 37.2. Для подписанного релиза настройте `keystore/keystore.properties` с полями `storeFile`, `keyAlias`, `storePassword` и `keyPassword`.

```sh
./gradlew :app:assembleRelease
```

APK находится в `app/build/outputs/apk/release/app-release.apk`.
