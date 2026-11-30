package io.github.kauri_off.xroute

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LoopEditorTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun publishesAndRestoresTheConfiguredLoop() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val framework = TestFramework()
        framework.bind(context)
        val store = DraftStore(context)
        store.editor.edit().clear().putString("points", "[[0,0],[0,0.001],[0.001,0.001],[0.001,0]]").commit()
        try {
            ActivityScenario.launch(Editor::class.java).use {
                compose.onNodeWithText("Настройки").performScrollTo().performClick()
                compose.onNodeWithText("Повторять круг до дистанции").performScrollTo().performClick()
                compose.onNodeWithText("Дистанция, м").performScrollTo().performTextReplacement("950")
                compose.onNodeWithText("Колебания темпа, %").performScrollTo().performTextReplacement("32")
                compose.onNodeWithText("Разброс GPS, м").performScrollTo().performTextReplacement("6,5")
                compose.onNodeWithText("Закрыть").performScrollTo().performClick()
                compose.onNodeWithTag("playback-start").performScrollTo().performClick()
                compose.waitUntil(5000) { framework.published() != null }
                val route = Session.decode(checkNotNull(framework.published())).route
                assertEquals(LapSimulation.Settings(950.0, 32.0, 6.5), route.laps)
                assertTrue(route.distanceMeters() > route.lapMeters() * 2)
                assertEquals(0.0, route.sample(route.durationSeconds()).speedMps(), 0.0)
            }
            assertEquals(LapSimulation.Settings(950.0, 32.0, 6.5), store.read().buildRoute().laps)
        } finally {
            store.editor.edit().clear().commit()
        }
    }
}
