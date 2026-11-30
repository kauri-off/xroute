package io.github.kauri_off.xroute

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditorPlaybackTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun publishesEditedDraftThenStopsInFullscreenThroughServiceBinder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val framework = TestFramework()
        framework.bind(context)
        val draft = context.getSharedPreferences("editor", Context.MODE_PRIVATE)
        assertTrue(draft.edit().clear().putString("points", "[[55.75,37.62],[55.751,37.621]]")
            .putString("target", "org.example.old").putString("speed", "5").commit())
        try {
            ActivityScenario.launch(Editor::class.java).use { screen ->
                clickWhenEnabled("playback-start")
                compose.waitUntil(5000) { framework.published() != null }
                val session = Session.decode(checkNotNull(framework.published()))
                assertEquals(TestFramework.TRACKER, session.target)
                assertEquals(2, session.route.points.size)
                assertEquals(5 / 3.6, session.route.meanMps, 0.000001)
                val source = SessionPlayback(TestFramework.TRACKER, framework.targetPreferences) { throw AssertionError(it) }
                val other = SessionPlayback("org.example.other", framework.targetPreferences) { throw AssertionError(it) }
                val fix = checkNotNull(source.sample("gps", session.startMs + 1000, 1000000000L))
                assertTrue(fix.latitude > session.route.points.first().lat())
                assertNull(other.sample("gps"))
                compose.onNodeWithText("Настройки").performClick()
                compose.onNodeWithText("Скорость, км/ч").performTextReplacement("10")
                compose.onNodeWithText("Закрыть").performScrollTo().performClick()
                screen.clickMapControl("На весь экран")
                clickWhenEnabled("playback-apply")
                compose.waitUntil(5000) { framework.published()?.let { Session.decode(it).startMs > session.startMs } == true }
                val updated = Session.decode(checkNotNull(framework.published()))
                assertEquals(10 / 3.6, updated.route.meanMps, 0.000001)
                assertTrue(updated.offsetSeconds > 0)
                val oldPosition = session.route.sample(session.elapsedAt(updated.startMs)).point()
                val newPosition = updated.route.sample(updated.offsetSeconds).point()
                assertEquals(oldPosition.lat(), newPosition.lat(), 0.00000001)
                assertEquals(oldPosition.lon(), newPosition.lon(), 0.00000001)
                compose.onNodeWithTag("playback-progress").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Доставка точек трекеру не подтверждена", substring = true)
                    .performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("playback-stop").performScrollTo().assertIsDisplayed()
                screen.recreate()
                compose.waitUntil(5000) {
                    runCatching {
                        val info = compose.onNodeWithTag("playback-progress").fetchSemanticsNode()
                            .config[SemanticsProperties.ProgressBarRangeInfo]
                        info.current in 0f..1f
                    }.getOrDefault(false)
                }
                clickWhenEnabled("playback-start")
                compose.waitUntil(5000) { framework.published()?.let { Session.decode(it).startMs > updated.startMs } == true }
                val restarted = Session.decode(checkNotNull(framework.published()))
                assertEquals(0.0, restarted.offsetSeconds, 0.0)
                assertEquals(10 / 3.6, restarted.route.meanMps, 0.000001)
                clickWhenEnabled("playback-stop")
                compose.waitUntil(5000) { framework.published() == null }
                assertNull(source.sample("gps"))
                compose.waitUntil(5000) {
                    runCatching { compose.onNodeWithText("Старт").assertIsEnabled() }.isSuccess
                }
                compose.onNodeWithTag("playback-progress").assertDoesNotExist()
                compose.onNodeWithTag("playback-apply").assertDoesNotExist()
            }
            assertEquals("10", draft.getString("speed", null))
        } finally {
            draft.edit().clear().commit()
        }
    }

    private fun clickWhenEnabled(tag: String) {
        val button = compose.onNodeWithTag(tag)
        compose.waitUntil(10000) {
            runCatching { !button.fetchSemanticsNode().config.contains(SemanticsProperties.Disabled) }.getOrDefault(false)
        }
        button.performScrollTo().performClick()
    }
}
