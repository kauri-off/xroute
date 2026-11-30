package io.github.kauri_off.xroute

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale
import kotlinx.coroutines.delay

internal val profileNames = listOf("Равномерно", "Разгон и торможение", "Волнами")

internal enum class EditorDialog { SETTINGS, POINTS, DELETE, CLEAR, TARGET, PROFILE, SAVE, OVERWRITE, LIBRARY, DELETE_SAVE }

@Composable
internal fun EditorScreen(model: EditorModel, map: EditorMap, expanded: Boolean) {
    val palette = lightColorScheme(primary = Color(0xff006c62), secondary = Color(0xff41665c),
        surface = Color(0xfff8faf8), background = Color(0xfff8faf8), onSurface = Color(0xff172b25))
    var dialog by rememberSaveable { mutableStateOf<EditorDialog?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    val settingsScroll = rememberScrollState()
    val state = model.state ?: return
    SyncMap(model, map, state)
    MaterialTheme(colorScheme = palette) {
        Surface(modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 10.dp)) {
                if (maxWidth >= 300.dp && maxWidth > maxHeight && maxHeight < 360.dp) {
                    Row(Modifier.fillMaxSize().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AndroidView(factory = { map.view }, modifier = Modifier.weight(3f).fillMaxHeight())
                        Column(Modifier.weight(2f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                            PlaybackControls(model, state, Modifier)
                            EditorShortcuts(model.draft.selected, expanded, Modifier) { dialog = it }
                        }
                    }
                } else {
                    val controlsHeight = (maxHeight - 64.dp).coerceAtLeast(0.dp)
                    val shortcutsHeight = minOf(maxHeight * .32f, controlsHeight * .42f)
                    val playbackHeight = minOf(maxHeight * .45f, controlsHeight - shortcutsHeight)
                    Column(Modifier.fillMaxSize().padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        EditorShortcuts(model.draft.selected, expanded,
                            Modifier.heightIn(max = shortcutsHeight).verticalScroll(rememberScrollState())) { dialog = it }
                        AndroidView(factory = { map.view }, modifier = Modifier.fillMaxWidth().weight(1f))
                        PlaybackControls(model, state,
                            Modifier.heightIn(max = playbackHeight).verticalScroll(rememberScrollState()))
                    }
                }
            }
        }
        dialog?.let { type ->
            if (type == EditorDialog.SETTINGS) {
                RouteSettings(model, state, settingsScroll, close = { dialog = null }, show = { dialog = it })
            } else {
                EditorDialogs(type, model, map, state, name, { name = it }, { dialog = it })
            }
        }
    }
}

@Composable
private fun EditorShortcuts(selected: Int, expanded: Boolean, modifier: Modifier, show: (EditorDialog) -> Unit) {
    FlowRow(modifier.fillMaxWidth()) {
        if (!expanded) {
            TextButton(onClick = { show(EditorDialog.SETTINGS) }) { Text("Настройки") }
            TextButton(onClick = { show(EditorDialog.LIBRARY) }) { Text("Сохранения") }
        }
        TextButton(onClick = { show(EditorDialog.POINTS) }) {
            Text(if (selected < 0) "Точки" else "Точка ${selected + 1} ▾")
        }
        TextButton(enabled = selected >= 0, onClick = { show(EditorDialog.DELETE) }) { Text("Удалить ▾") }
    }
}

@Composable
private fun RouteSettings(
    model: EditorModel, state: PlaybackState, scroll: ScrollState, close: () -> Unit, show: (EditorDialog) -> Unit,
) {
    val draft = model.draft
    Dialog(onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp),
            contentAlignment = Alignment.Center) {
            Surface(modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                Column(Modifier.verticalScroll(scroll).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Настройки", style = MaterialTheme.typography.headlineSmall)
                    Text(state.sessionText(), style = MaterialTheme.typography.bodySmall)
                    Text("Целевое приложение", style = MaterialTheme.typography.titleMedium)
                    if (state.targets.size > 1) OutlinedButton(onClick = { show(EditorDialog.TARGET) }) {
                        Text(state.target.ifEmpty { "Выбрать приложение…" })
                    } else if (state.target in state.targets) Text(state.target)
                    if (state.scopeText().isNotEmpty()) Text(state.scopeText())
                    OutlinedTextField(draft.speed, { model.edit(draft.copy(speed = it)) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Скорость, км/ч") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedButton(onClick = { show(EditorDialog.PROFILE) }) {
                        Text(profileNames[draft.profile.ordinal])
                    }
                    val kmh = draft.speed.trim().replace(',', '.').toDoubleOrNull()
                    if (kmh == null || !(kmh > 0 && kmh <= 360)) Text("Введите скорость выше нуля, до 360 км/ч", color = MaterialTheme.colorScheme.error)
                    RouteOption("Скруглять повороты", draft.round) { model.edit(draft.copy(round = it)) }
                    RouteOption("Повторять круг до дистанции", draft.repeat) { model.edit(draft.copy(repeat = it)) }
                    if (draft.repeat) {
                        RouteNumber("Дистанция, м", draft.repeatDistance, 1..100_000) {
                            model.edit(draft.copy(repeatDistance = it))
                        }
                        RouteNumber("Колебания темпа, %", draft.paceSwing, 0..80) {
                            model.edit(draft.copy(paceSwing = it))
                        }
                        RouteNumber("Разброс GPS, м", draft.gpsSpread, 0..50) {
                            model.edit(draft.copy(gpsSpread = it))
                        }
                    } else {
                        RouteOption("Замкнуть маршрут", draft.closed) { model.edit(draft.copy(closed = it)) }
                        RouteOption("Вариация траектории", draft.varyPath) { model.edit(draft.copy(varyPath = it)) }
                        RouteOption("Вариация темпа", draft.varyPace) { model.edit(draft.copy(varyPace = it)) }
                    }
                    if (draft.repeat || draft.varyPath || draft.varyPace) TextButton(onClick = {
                        model.edit(draft.copy(seed = kotlin.random.Random.nextLong()))
                    }) { Text("Обновить вариации") }
                    Column {
                        OutlinedButton(onClick = model::buildWalkingRoute, enabled = !model.routing && !model.dragging &&
                            draft.points.size in 2..WalkingDirections.MAX_WAYPOINTS) { Text(if (model.routing) "Строим…" else "По дорожкам") }
                        Text("Координаты передаются в Valhalla (FOSSGIS)", style = MaterialTheme.typography.bodySmall)
                    }
                    if (draft.waypoints.isNotEmpty()) TextButton(onClick = model::restoreWaypoints) { Text("Вернуть исходные точки") }
                    if (model.message.isNotEmpty()) Text(model.message)
                    if (draft.points.size > WalkingDirections.MAX_WAYPOINTS) Text("Для построения по дорожкам доступно до ${WalkingDirections.MAX_WAYPOINTS} точек.")
                    TextButton(onClick = close, modifier = Modifier.align(Alignment.End)) { Text("Закрыть") }
                }
            }
        }
    }
}

@Composable
private fun RouteNumber(label: String, value: String, range: IntRange, edit: (String) -> Unit) {
    val invalid = value.decimal() !in range.first.toDouble()..range.last.toDouble()
    OutlinedTextField(value, edit, modifier = Modifier.fillMaxWidth(), label = { Text(label) },
        isError = invalid, singleLine = true,
        supportingText = if (invalid) {{ Text("Допустимо от ${range.first} до ${range.last}") }} else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

@Composable
private fun RouteOption(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun PlaybackControls(model: EditorModel, state: PlaybackState, modifier: Modifier) {
    val ready = model.route != null && !model.dragging
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Button(modifier = Modifier.testTag("playback-start"), enabled = ready && state.canStart(),
                onClick = { model.route?.let(model.controller::start) }) { Text(if (state.restart()) "Заново" else "Старт") }
            TextButton(modifier = Modifier.testTag("playback-stop"), enabled = state.canStop(),
                onClick = model.controller::stop) { Text("Стоп") }
            if (state.canApply()) {
                OutlinedButton(
                    onClick = { model.route?.let(model.controller::apply) },
                    enabled = ready,
                    modifier = Modifier.testTag("playback-apply"),
                ) { Text("Применить правки") }
            }
            TextButton(enabled = ready, onClick = {
                model.previewProgress = 0f
                model.preview = !model.preview
                if (model.preview) model.fitRequest++
            }) { Text(if (model.preview) "Скрыть просмотр" else "Предпросмотр") }
        }
        val session = state.session
        if (session != null) {
            val length = session.route.durationSeconds()
            val elapsed = session.elapsedAt(state.nowMs)
            val progress = (elapsed / length).toFloat()
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().testTag("playback-progress"))
        }
        Text(state.sessionText(), style = MaterialTheme.typography.bodySmall)
        if (model.preview) LinearProgressIndicator(progress = { model.previewProgress },
            modifier = Modifier.fillMaxWidth().testTag("preview-progress"), color = Color(0xff926000))
        if (model.message.isNotEmpty()) Text(model.message, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SyncMap(model: EditorModel, map: EditorMap, state: PlaybackState) {
    val draft = model.draft
    val route = model.route
    LaunchedEffect(map, draft.points, draft.selected) {
        map.renderPoints(draft.points.map(Route.Point::geoPoint), draft.selected)
    }
    LaunchedEffect(map, draft.points, route) {
        map.renderLine((route?.displayGeometry() ?: draft.points).map(Route.Point::geoPoint), route != null)
        val count = draft.points.size
        val word = when {
            count % 100 in 11..14 -> "точек"
            count % 10 == 1 -> "точка"
            count % 10 in 2..4 -> "точки"
            else -> "точек"
        }
        val summary = route?.let {
            val meters = it.distanceMeters()
            val distance = if (meters < 1000) "%.0f м".format(meters) else "%.2f км".format(meters / 1000)
            val laps = if (draft.repeat) " · %.1f кр.".format(meters / it.lapMeters()) else ""
            " · $distance$laps · ${duration(it.durationSeconds())}"
        }.orEmpty()
        map.caption("$count $word$summary")
    }
    LaunchedEffect(map, model.fitRequest) { if (model.fitRequest > 0) map.view.post { map.fit() } }
    LaunchedEffect(map, state.receipt, state.session) {
        map.showDelivery(state.receipt?.fix(state.session))
    }
    LaunchedEffect(map, model.preview, route, draft.points) {
        if (model.preview && route != null) {
            val length = route.durationSeconds()
            val scale = maxOf(1.0, length / 24)
            val start = android.os.SystemClock.elapsedRealtime()
            while (true) {
                val elapsed = minOf(length, (android.os.SystemClock.elapsedRealtime() - start) * scale / 1000)
                model.previewProgress = (elapsed / length).toFloat().coerceIn(0f, 1f)
                val fix = route.sample(elapsed)
                map.showPreview(fix)
                map.hint(if (elapsed >= length) "Финиш предпросмотра · ${duration(length)}" else
                    "${duration(elapsed)} / ${duration(length)} · %.1f км/ч · ×%.1f".format(Locale.getDefault(), fix.speedMps() * 3.6, scale))
                if (elapsed >= length) break
                delay(33)
            }
        } else {
            map.showPreview(null)
            map.hint(when {
                draft.points.size < 2 -> "Коснитесь карты, чтобы добавить точку"
                route == null -> runCatching { draft.buildRoute() }.exceptionOrNull()?.message.orEmpty()
                draft.points.size <= 5 -> "Удерживайте точку, чтобы перетащить"
                else -> ""
            })
        }
    }
}
