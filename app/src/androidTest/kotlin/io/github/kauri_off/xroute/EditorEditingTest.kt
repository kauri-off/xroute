package io.github.kauri_off.xroute

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.view.allViews
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EditorEditingTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun savesClearsAndRestoresTheRouteAcrossFullscreenAndRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("editor", Context.MODE_PRIVATE)
        val name = "Маршрут ${UUID.randomUUID().toString().take(8)}"
        val library = context.getSharedPreferences("routes", Context.MODE_PRIVATE)
        prefs.edit().clear().putString("points", "[[55,37],[55.01,37.02]]").putString("speed", "4,5").commit()
        try {
            ActivityScenario.launch(Editor::class.java).use { screen ->
                compose.onNodeWithText("Сохранения").performClick()
                compose.onNodeWithText("Сохранить…").performClick()
                compose.onNodeWithText("Название маршрута").performTextInput(name)
                compose.onNodeWithText("Сохранить").performClick()
                compose.onNodeWithText("Сохранения").performClick()
                compose.onNodeWithText("Сохранить…").performClick()
                compose.onNodeWithText("Название маршрута").performTextInput(name)
                compose.onNodeWithText("Сохранить").performClick()
                compose.onNodeWithText("Отмена").performClick()
                compose.onNodeWithText("Название маршрута").assertTextContains(name)
                compose.onNodeWithText("Закрыть").performClick()
                compose.onNodeWithText("Закрыть").performClick()
                compose.waitUntil(5000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Удалить ▾")).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Удалить ▾").performClick()
                compose.onNodeWithText("Удалить все точки…").performClick()
                compose.onNodeWithText("Удалить все").performClick()
                compose.onNodeWithText("Точки").assertIsDisplayed()
                compose.onNodeWithText("Сохранения").performClick()
                compose.onNodeWithText(name).performClick()
                compose.onNodeWithText("Точка 2 ▾").assertIsDisplayed()
                screen.clickMapControl("На весь экран")
                compose.onNodeWithText("Сохранения").assertDoesNotExist()
                compose.onNodeWithTag("playback-stop").assertIsDisplayed()
                screen.recreate()
                compose.waitForIdle()
                screen.clickMapControl("Свернуть карту")
                compose.onNodeWithText("Сохранения").performClick()
                compose.onNodeWithText("Удалить").performClick()
                compose.onNodeWithText("Отмена").performClick()
                compose.onNodeWithText(name).assertIsDisplayed()
                compose.onNodeWithText("Удалить").performClick()
                compose.onNodeWithText("Удалить").performClick()
                compose.onNodeWithText(name).assertDoesNotExist()
                assertEquals(null, DraftStore(context).open(name))
            }
            val restored = DraftStore(context).read()
            assertEquals(2, restored.points.size)
            assertEquals("4,5", restored.speed)
        } finally {
            library.getString(name, null)?.let { context.deleteSharedPreferences("route-$it") }
            library.edit().remove(name).commit()
            prefs.edit().clear().commit()
        }
    }

    @Test fun selectingWaypointDoesNotRestartPreview() {
        withTwoWaypoints { _ ->
            compose.onNodeWithText("Предпросмотр").performClick()
            val progress = compose.onNodeWithTag("preview-progress")
            fun current() = progress.fetchSemanticsNode().config[ProgressBarRangeInfo].current
            compose.waitUntil(5000) { current() >= .1f }
            compose.onNodeWithText("Точка 2 ▾").performClick()
            val before = current()
            compose.onNodeWithText("1     55.750000, 37.620000").performClick()
            compose.onNodeWithText("Точка 1 ▾").assertIsDisplayed()
            assertTrue("Preview progress dropped below $before", current() >= before)
        }
    }

    @Test fun settingsScrollToSpeedRoutingAndClose() {
        withTwoWaypoints { _ ->
            compose.onNodeWithText("Настройки").performClick()
            compose.onNodeWithText("По дорожкам").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Скорость, км/ч").performScrollTo().performClick()
            compose.onNodeWithText("Закрыть").performScrollTo().performClick()
            compose.onNodeWithTag("playback-stop").assertIsDisplayed()
        }
    }

    @Test fun cancelledDragRestoresWaypointAndLine() {
        withTwoWaypoints { screen ->
            compose.waitForIdle()
            lateinit var map: MapView
            lateinit var marker: Marker
            lateinit var line: Polyline
            lateinit var original: GeoPoint
            var downTime = 0L
            var x = 0f
            var y = 0f
            fun dispatch(action: Int, x: Float, y: Float) {
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
                try {
                    map.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
            screen.onActivity { activity ->
                map = activity.window.decorView.allViews.filterIsInstance<MapView>().single()
                marker = map.overlays.filterIsInstance<Marker>().first()
                line = map.overlays.filterIsInstance<Polyline>().last()
                original = GeoPoint(marker.position)
                val pixel = map.projection.toPixels(original, null)
                x = pixel.x.toFloat()
                y = pixel.y.toFloat()
                assertTrue(x in 0f..<map.width.toFloat() && y in 0f..<map.height.toFloat())
                downTime = SystemClock.uptimeMillis()
                dispatch(MotionEvent.ACTION_DOWN, x, y)
            }
            compose.waitUntil(5000) {
                var dragging = false
                screen.onActivity { dragging = !line.isGeodesic }
                dragging
            }
            screen.onActivity {
                dispatch(MotionEvent.ACTION_MOVE, x + 70, y + 50)
                assertNotEquals(original, marker.position)
                dispatch(MotionEvent.ACTION_CANCEL, x + 70, y + 50)
                assertEquals(original, marker.position)
                assertTrue(line.isGeodesic)
            }
            compose.onNodeWithText("Точка 2 ▾").assertIsDisplayed()
            screen.recreate()
            compose.onNodeWithText("Точка 2 ▾").performClick()
            compose.onNodeWithText("1     55.750000, 37.620000").assertIsDisplayed()
        }
    }

    @Test fun freehandReplacesTheDraftOnLiftAndRestoresPan() {
        lateinit var expected: List<Route.Point>
        val draft = withTwoWaypoints(rememberWaypoints = true) { screen ->
            screen.clickMapControl("Нарисовать маршрут")
            onView(withText("Отмена")).inRoot(isDialog()).perform(click())
            screen.clickMapControl("На весь экран")
            compose.waitForIdle()
            screen.armDrawing()
            screen.onActivity { activity ->
                val map = activity.editorMap()
                val x = map.width / 3f
                val y = map.height / 3f
                val step = map.resources.displayMetrics.density * 24
                val down = SystemClock.uptimeMillis()
                val center = GeoPoint(map.mapCenter)
                val markers = map.overlays.filterIsInstance<Marker>().map { it.position }
                expected = listOf(x to y, x + step to y, x + step to y + step).map { (px, py) ->
                    val point = map.projection.fromPixels(Math.round(px), Math.round(py))
                    Route.Point(point.latitude, point.longitude)
                }
                map.touch(down, MotionEvent.ACTION_DOWN, x, y)
                map.touch(down, MotionEvent.ACTION_MOVE, x + step, y)
                assertEquals(markers, map.overlays.filterIsInstance<Marker>().map { it.position })
                assertEquals(center, map.mapCenter)
                val preview = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(preview)
                canvas.translate(-(x + step / 2), -y)
                map.overlays.last().draw(canvas, map.projection)
                assertNotEquals(0, preview.getPixel(0, 0))
                preview.recycle()
                map.touch(down, MotionEvent.ACTION_UP, x + step, y + step)
            }
            compose.onNodeWithText("Точка 3 ▾").assertIsDisplayed()
            screen.onActivity { activity ->
                assertTrue(activity.window.decorView.allViews.any { it.contentDescription == "Нарисовать маршрут" })
                val map = activity.editorMap()
                val center = GeoPoint(map.mapCenter)
                val down = SystemClock.uptimeMillis()
                map.touch(down, MotionEvent.ACTION_DOWN, 80f, 100f)
                map.touch(down, MotionEvent.ACTION_MOVE, 160f, 100f)
                map.touch(down, MotionEvent.ACTION_MOVE, 220f, 100f)
                assertNotEquals(center, map.mapCenter)
                map.touch(down, MotionEvent.ACTION_CANCEL, 220f, 100f)
            }
        }
        assertEquals(expected, draft.points)
        assertTrue(draft.closed)
        assertTrue(draft.repeat)
        assertEquals(1000.0, draft.buildRoute().distanceMeters(), 0.0)
        assertTrue(draft.waypoints.isEmpty())
        assertEquals(expected.first(), draft.buildRoute().geometry().last())
    }

    @Test fun shortCancelledAndMultitouchStrokesPreserveTheDraft() {
        val draft = withTwoWaypoints { screen ->
            screen.armDrawing()
            screen.onActivity { activity ->
                val map = activity.editorMap()
                val original = map.overlays.filterIsInstance<Marker>().map { it.position }
                val x = map.width / 3f
                val y = map.height / 3f
                var down = SystemClock.uptimeMillis()
                map.touch(down, MotionEvent.ACTION_DOWN, x, y)
                map.touch(down, MotionEvent.ACTION_UP, x + 1, y + 1)
                down = SystemClock.uptimeMillis()
                map.touch(down, MotionEvent.ACTION_DOWN, x, y)
                map.touch(down, MotionEvent.ACTION_MOVE, x + 80, y)
                map.touch(down, MotionEvent.ACTION_CANCEL, x + 80, y)
                down = SystemClock.uptimeMillis()
                map.touch(down, MotionEvent.ACTION_DOWN, x, y)
                map.touch(down, MotionEvent.ACTION_MOVE, x + 80, y)
                map.touch(down, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    x + 80, y, pointers = 2)
                map.touch(down, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    x + 80, y, pointers = 2)
                map.touch(down, MotionEvent.ACTION_MOVE, x + 120, y + 80)
                map.touch(down, MotionEvent.ACTION_UP, x + 120, y + 80)
                assertEquals(original, map.overlays.filterIsInstance<Marker>().map { it.position })
            }
            screen.clickMapControl("Отменить рисование")
        }
        assertEquals(listOf(Route.Point(55.75, 37.62), Route.Point(55.76, 37.63)), draft.points)
        assertFalse(draft.closed)
        assertFalse(draft.repeat)
    }

    @Test fun freehandThinsLongStrokesIncludingBatchedSamples() {
        val draft = withTwoWaypoints { screen ->
            screen.armDrawing()
            screen.onActivity { activity ->
                val map = activity.editorMap()
                val x = map.width / 3f
                val y = map.height / 3f
                val step = map.resources.displayMetrics.density * 24
                val down = SystemClock.uptimeMillis()
                map.touch(down, MotionEvent.ACTION_DOWN, x, y)
                val move = MotionEvent.obtain(down, down, MotionEvent.ACTION_MOVE, x + step, y, 0)
                try {
                    repeat(2099) { index ->
                        val px = if (index % 3 == 2) x + step else x
                        val py = if (index % 3 == 0) y + step else y
                        move.addBatch(down, px, py, 1f, 1f, 0)
                    }
                    map.dispatchTouchEvent(move)
                } finally {
                    move.recycle()
                }
                map.touch(down, MotionEvent.ACTION_UP, x + step, y + step)
            }
        }
        assertTrue(draft.points.size in 1000..2000)
        assertTrue(draft.points.zipWithNext().all { (a, b) -> a != b })
        assertTrue(draft.closed)
        assertTrue(draft.buildRoute().durationSeconds() > 0)
    }

    private fun ActivityScenario<Editor>.armDrawing() {
        clickMapControl("Нарисовать маршрут")
        onView(withText("Рисовать")).inRoot(isDialog()).perform(click())
    }

    private fun Editor.editorMap() = window.decorView.allViews.filterIsInstance<MapView>().single()

    private fun MapView.touch(down: Long, action: Int, x: Float, y: Float, pointers: Int = 1) {
        val properties = Array(pointers) {
            MotionEvent.PointerProperties().apply {
                id = it
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coordinates = Array(pointers) {
            MotionEvent.PointerCoords().apply {
                this.x = x + it * 20
                this.y = y
                pressure = 1f
                size = 1f
            }
        }
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, pointers, properties,
            coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun withTwoWaypoints(rememberWaypoints: Boolean = false, test: (ActivityScenario<Editor>) -> Unit): Draft {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = DraftStore(context)
        val prefs = store.editor
        val points = "[[55.75,37.62],[55.76,37.63]]"
        prefs.edit().clear().putString("points", points).apply {
            if (rememberWaypoints) putString("original_waypoints", points)
        }.commit()
        try {
            ActivityScenario.launch(Editor::class.java).use(test)
            return store.read()
        } finally {
            prefs.edit().clear().commit()
        }
    }
}

internal fun ActivityScenario<Editor>.clickMapControl(label: String) {
    onActivity { activity ->
        val control = activity.window.decorView.allViews.first { it.contentDescription == label }
        val visible = Rect()
        assertTrue("$label is clipped", control.getGlobalVisibleRect(visible) &&
            visible.width() == control.width && visible.height() == control.height)
        assertTrue(control.performClick())
    }
}
