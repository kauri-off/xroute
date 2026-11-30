package io.github.kauri_off.xroute

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

@JvmRecord
internal data class Session @JvmOverloads constructor(
    val target: String, val startMs: Long, val route: Route, val offsetSeconds: Double = 0.0,
) {
    init {
        require(PACKAGE_NAME.matches(target) && target != BuildConfig.APPLICATION_ID) {
            "Укажите имя пакета целевого приложения"
        }
        require(startMs > 0) { "Некорректное время старта" }
        require(offsetSeconds in 0.0..route.durationSeconds()) { "Некорректная позиция воспроизведения" }
    }

    fun elapsedAt(wallTimeMs: Long): Double = (offsetSeconds + (wallTimeMs - startMs) / 1000.0)
        .coerceIn(0.0, route.durationSeconds())

    fun updatedAt(wallTimeMs: Long, next: Route): Session {
        val elapsed = elapsedAt(wallTimeMs)
        check(elapsed < route.durationSeconds()) { "Маршрут уже завершён." }
        val start = maxOf(wallTimeMs, startMs + 1)
        val progress = route.progressAt(elapsed)
        val nextProgress = if (route.laps != null && next.laps != null) {
            val traveled = progress * route.distanceMeters()
            require(traveled <= next.distanceMeters()) { "Новая дистанция меньше уже пройденной." }
            traveled / next.distanceMeters()
        } else progress
        return Session(target, start, next, next.elapsedAtProgress(nextProgress))
    }

    @Throws(JSONException::class)
    fun encode(): String {
        val points = JSONArray().apply {
            for (point in route.points) put(JSONArray().put(point.lat()).put(point.lon()))
        }
        val version = when {
            route.laps != null -> 5
            route.closed || route.varyPath || route.varyPace || route.seed != 0L -> 4
            offsetSeconds != 0.0 -> 3
            else -> 2
        }
        return JSONObject()
            .put("v", version)
            .apply {
                if (version >= 3) put("offsetSeconds", offsetSeconds)
                if (version >= 4) {
                    put("closed", route.closed)
                    put("varyPath", route.varyPath)
                    put("varyPace", route.varyPace)
                    put("seed", route.seed.toString())
                }
                route.laps?.let {
                    put("distanceMeters", it.meters())
                    put("pacePercent", it.pacePercent())
                    put("gpsMeters", it.gpsMeters())
                }
            }
            .put("roundTurns", route.roundTurns)
            .put("target", target)
            .put("startMs", startMs)
            .put("meanMps", route.meanMps)
            .put("profile", route.profile.name)
            .put("points", points)
            .toString()
    }

    companion object {
        const val GROUP = "playback"
        const val KEY = "session"
        private val PACKAGE_NAME = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+""")

        @JvmStatic
        @Throws(JSONException::class)
        fun decode(raw: String): Session {
            val json = JSONObject(raw)
            val version = json.getInt("v")
            if (version !in 1..5) throw JSONException("Неизвестная версия маршрута")
            val array = json.getJSONArray("points")
            if (array.length() > 2000) throw JSONException("Слишком много точек")
            val points = List(array.length()) {
                val point = array.getJSONArray(it)
                Route.Point(point.getDouble(0), point.getDouble(1))
            }
            val seed = if (version >= 4) {
                json.getString("seed").toLongOrNull() ?: throw JSONException("Некорректное зерно вариации")
            } else 0L
            val route = Route(
                points,
                json.getDouble("meanMps"),
                Route.Profile.valueOf(json.getString("profile")),
                version >= 2 && json.getBoolean("roundTurns"),
                version >= 4 && json.getBoolean("closed"),
                version >= 4 && json.getBoolean("varyPath"),
                version >= 4 && json.getBoolean("varyPace"),
                seed,
                if (version == 5) LapSimulation.Settings(
                    json.getDouble("distanceMeters"), json.getDouble("pacePercent"), json.getDouble("gpsMeters"),
                ) else null,
            )
            val offset = if (version >= 3) json.getDouble("offsetSeconds") else 0.0
            return Session(json.getString("target"), json.getLong("startMs"), route, offset)
        }
    }
}
