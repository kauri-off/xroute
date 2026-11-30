package io.github.kauri_off.xroute

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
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
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.junit.Assert.assertEquals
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

    private fun withTwoWaypoints(test: (ActivityScenario<Editor>) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = DraftStore(context).editor
        prefs.edit().clear().putString("points", "[[55.75,37.62],[55.76,37.63]]").commit()
        try {
            ActivityScenario.launch(Editor::class.java).use(test)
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
