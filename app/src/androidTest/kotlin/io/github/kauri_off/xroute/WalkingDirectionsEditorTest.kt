package io.github.kauri_off.xroute

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WalkingDirectionsEditorTest {
    private val anchors = listOf(Route.Point(1.0, 1.0), Route.Point(1.1, 1.1))
    private val via = listOf(anchors.first(), Route.Point(1.0, 1.1), anchors.last())
    private val alternate = listOf(anchors.first(), Route.Point(1.1, 1.0), anchors.last())

    @Test fun keepsMotionEditsAndOriginalWaypointsAcrossRebuilds() = onEditor {
        val first = CompletableDeferred<List<Route.Point>>()
        buildWalkingRoute { first.await() }
        edit(draft.copy(speed = "12", profile = Route.Profile.WAVE))
        first.complete(via)
        awaitIdle()
        assertEquals(via, draft.points)
        assertEquals("12", draft.speed)
        assertEquals(Route.Profile.WAVE, draft.profile)
        buildWalkingRoute { alternate }
        awaitIdle()
        assertEquals(alternate, draft.points)
        restoreWaypoints()
        assertEquals(anchors, draft.points)
        assertEquals(1, draft.selected)
        assertEquals("12", draft.speed)
    }

    @Test fun allowsImmediateRetryAfterEditAndIgnoresStaleResponse() = onEditor {
        val stale = CompletableDeferred<List<Route.Point>>()
        val staleCompleted = CompletableDeferred<Unit>()
        buildWalkingRoute {
            withContext(NonCancellable) {
                stale.await().also { staleCompleted.complete(Unit) }
            }
        }
        assertTrue(routing)
        move(1, Route.Point(1.2, 1.2))
        assertFalse(routing)
        buildWalkingRoute { throw IOException("offline") }
        awaitIdle()
        assertTrue(message.contains("offline"))
        val retry = draft.points
        buildWalkingRoute { points ->
            assertEquals(retry, points)
            listOf(points.first(), via[1], points.last())
        }
        awaitIdle()
        stale.complete(alternate)
        withTimeout(5000) { staleCompleted.await() }
        assertEquals(retry.last(), draft.points.last())
        assertEquals(retry, draft.waypoints)
        assertEquals("Пешеходный путь добавлен", message)
    }

    private fun onEditor(test: suspend EditorModel.() -> Unit) = runBlocking {
        withContext(Dispatchers.Main) {
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
            val model = EditorModel(app)
            model.edit(Draft(points = anchors, selected = 1))
            model.test()
        }
    }

    private suspend fun EditorModel.awaitIdle() = withTimeout(5000) {
        while (routing) delay(10)
    }
}
