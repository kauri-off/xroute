package io.github.kauri_off.xroute

import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class EditorModel(application: Application) : AndroidViewModel(application) {
    val store = DraftStore(application)
    var draft by mutableStateOf(store.read())
        private set
    var route by mutableStateOf(runCatching { draft.buildRoute() }.getOrNull())
        private set
    var previewProgress by mutableFloatStateOf(0f)
    var dragging by mutableStateOf(false)
    var preview by mutableStateOf(false)
    var routing by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var fitRequest by mutableIntStateOf(0)
    var names by mutableStateOf(store.titles())
        private set
    private var directionsRevision = 0L
    private var directionsJob: Job? = null

    var state by mutableStateOf<PlaybackState?>(null)
        private set
    val controller = PlaybackController(application as Companion, store.editor.getString("target", "").orEmpty()) {
        state = it
    }

    init {
        state = controller.state()
    }

    fun select(index: Int) {
        if (index !in draft.points.indices) return
        draft = draft.copy(selected = index)
    }

    fun edit(next: Draft) {
        if (next.points != draft.points || next.waypoints != draft.waypoints) cancelDirections()
        draft = next
        route = runCatching { next.buildRoute() }.getOrNull()
        preview = false
        if (!routing) message = ""
    }

    fun tap(point: Route.Point) {
        if (draft.points.size < 2000) {
            edit(draft.copy(points = draft.points + point, selected = draft.points.size))
        } else message = "Достигнут лимит в 2000 точек"
    }

    fun replaceWithStroke(stroke: List<Route.Point>): Boolean {
        val minimumSpacingMeters = 0.02
        val points = buildList<Route.Point> {
            for (point in stroke) {
                val last = lastOrNull()
                if (last == null || last.geoPoint().distanceToAsDouble(point.geoPoint()) >= minimumSpacingMeters) {
                    add(point)
                }
            }
        }
        if (points.size < 3 ||
            runCatching { Route(points, 1.0, Route.Profile.LINEAR, false, true, false, false, 0) }.isFailure
        ) return false
        cancelDirections()
        edit(draft.copy(points = points, selected = points.lastIndex, waypoints = emptyList(),
            waypointSelection = 0, closed = true, repeat = true))
        return true
    }

    fun move(index: Int, point: Route.Point) {
        if (index !in draft.points.indices) return
        edit(draft.copy(points = draft.points.toMutableList().apply { set(index, point) }, selected = index))
    }

    fun delete(all: Boolean) {
        val points = if (all) emptyList() else draft.points.filterIndexed { index, _ -> index != draft.selected }
        edit(draft.copy(points = points, selected = minOf(draft.selected, points.lastIndex),
            waypoints = if (all) emptyList() else draft.waypoints))
    }

    fun save(title: String) {
        store.save(title, draft)
        names = store.titles()
        message = "Маршрут сохранён"
    }

    fun deleteSave(title: String) {
        store.delete(title)
        names = store.titles()
    }

    fun open(title: String) {
        val saved = store.open(title) ?: return
        edit(saved)
        fitRequest++
    }

    fun restoreWaypoints() {
        if (draft.waypoints.isEmpty()) return
        replacePath(draft.copy(points = draft.waypoints, selected = draft.waypointSelection, waypoints = emptyList()))
        message = "Исходные точки восстановлены"
    }

    private fun replacePath(next: Draft) {
        edit(next)
        fitRequest++
    }

    private fun cancelDirections() {
        directionsRevision++
        directionsJob?.cancel()
        directionsJob = null
        routing = false
    }

    fun buildWalkingRoute() = buildWalkingRoute { points ->
        withContext(Dispatchers.IO) { WalkingDirections.fetch(points) }
    }

    internal fun buildWalkingRoute(fetch: suspend (List<Route.Point>) -> List<Route.Point>) {
        if (routing || draft.points.size !in 2..WalkingDirections.MAX_WAYPOINTS) return
        val request = ++directionsRevision
        val old = draft
        routing = true
        message = "Строим пешеходный путь…"
        directionsJob = viewModelScope.launch {
            try {
                val points = fetch(old.points)
                Route(points, 1.0, Route.Profile.LINEAR)
                if (directionsRevision == request) {
                    directionsJob = null
                    replacePath(draft.copy(
                        points = points,
                        selected = 0,
                        waypoints = old.waypoints.ifEmpty { old.points },
                        waypointSelection = if (old.waypoints.isEmpty()) draft.selected else old.waypointSelection,
                    ))
                    message = "Пешеходный путь добавлен"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (directionsRevision == request) message = "Путь не построен: ${e.message.orEmpty()}"
            } finally {
                if (directionsRevision == request) {
                    routing = false
                    directionsJob = null
                }
            }
        }
    }
}
