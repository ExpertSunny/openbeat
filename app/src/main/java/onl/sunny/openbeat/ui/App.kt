package onl.sunny.openbeat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import onl.sunny.openbeat.ble.WatchState
import onl.sunny.openbeat.stats.Profile
import onl.sunny.openbeat.stats.ProfileStore
import onl.sunny.openbeat.stats.Sex
import onl.sunny.openbeat.stats.StatsStore
import java.time.LocalDate

private const val HOME = "home"
private const val WATCH = "watch"
private const val FACES = "faces"
private const val FACE = "face"

private enum class Tab(val label: String, val icon: ImageVector, val screen: String) {
    HOME_TAB("Home", Icons.Home, HOME), FACES_TAB("Faces", Icons.Faces, FACES), WATCH_TAB("Watch", Icons.Watch, WATCH),
}

/** The dashboard is home once a watch is paired; until then there is only the pairing page. */
@Composable
fun App(
    state: WatchState,
    store: StatsStore,
    profiles: ProfileStore,
    faces: FaceStore,
    onSync: () -> Unit,
    onSendFace: (ByteArray) -> Unit,
    onFaceResultSeen: () -> Unit,
    pairing: @Composable (header: @Composable () -> Unit, footer: @Composable () -> Unit) -> Unit,
) {
    var screen by rememberSaveable { mutableStateOf(HOME) }
    // Null follows the calendar, so the app does not stay on yesterday when left open overnight.
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    val date = picked?.let(LocalDate::ofEpochDay) ?: LocalDate.now()
    val pick = { day: LocalDate -> picked = day.toEpochDay().takeIf { day != LocalDate.now() } }
    val profile by profiles.profile.collectAsState()
    val paired = state.paired != null
    val home = { screen = HOME }
    // Both kept here, so coming back from a stat does not jump to the top.
    val scroll = rememberLazyListState()
    val week = rememberWeek(store, date)
    var face by rememberSaveable { mutableStateOf("") }
    val go = { to: String ->
        if (screen == FACE) faces.close()
        screen = to
    }

    BackHandler(enabled = paired && screen != HOME) { go(if (screen == FACE) FACES else HOME) }
    val messages = remember { SnackbarHostState() }
    val notice by faces.notice.collectAsState()
    LaunchedEffect(notice) {
        messages.showSnackbar(notice ?: return@LaunchedEffect)
        faces.noticeSeen()
    }
    Scaffold(bottomBar = { if (paired) TabBar(screen, go) }, snackbarHost = { SnackbarHost(messages) }) { insets ->
        Box(Modifier.padding(insets)) {
            val metric = Metric.entries.find { it.name == screen }
            when {
                !paired -> pairing({ ScreenTitle("OpenBeat", null) }, {})
                screen == WATCH -> pairing({ ScreenTitle("Watch & profile", null) }, { ProfilePanel(profile, profiles::save) })
                screen == FACES -> GalleryScreen(state.paired?.screen, faces) { face = it; screen = FACE }
                screen == FACE -> FaceScreen(state, face, faces, onSendFace, onFaceResultSeen, onOpen = { face = it }) { go(FACES) }
                metric != null -> DetailScreen(metric, store, profile, date, pick, home)
                else -> Dashboard(
                    state, scroll, week, profile, date, pick,
                    onOpen = { screen = it.name }, onWatch = { screen = WATCH }, onSync = onSync,
                )
            }
        }
    }
}

@Composable
private fun TabBar(screen: String, onGo: (String) -> Unit) = NavigationBar(containerColor = Palette.card) {
    // Pages without a tab of their own belong to the one they were opened from.
    val current = when (screen) {
        WATCH -> Tab.WATCH_TAB
        FACES, FACE -> Tab.FACES_TAB
        else -> Tab.HOME_TAB
    }
    Tab.entries.forEach { tab ->
        NavigationBarItem(tab == current, onClick = { onGo(tab.screen) }, icon = { Icon(tab.icon, null) }, label = { Text(tab.label) })
    }
}

@Composable
private fun ProfilePanel(profile: Profile, onSave: (Profile) -> Unit) = Panel {
    var height by rememberSaveable { mutableStateOf(profile.heightCm?.toString().orEmpty()) }
    var weight by rememberSaveable { mutableStateOf(profile.weightKg?.toString().orEmpty()) }
    var goal by rememberSaveable { mutableStateOf(profile.stepGoal.toString()) }
    var sex by rememberSaveable { mutableStateOf(profile.sex) }

    Text("About you", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(
        "Used to work out distance and calories. Kept on this phone and not sent to the watch.",
        color = Palette.muted, style = MaterialTheme.typography.bodySmall,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        NumberField("Height (cm)", height, 100..250, Modifier.weight(1f)) { height = it }
        NumberField("Weight (kg)", weight, 25..250, Modifier.weight(1f)) { weight = it }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Sex.entries.forEach { FilterChip(sex == it, onClick = { sex = it }, label = { Text(it.label) }) }
    }
    NumberField("Daily step goal", goal, 500..100_000, Modifier.fillMaxWidth()) { goal = it }

    val edited = Profile(height.toIntOrNull(), weight.toIntOrNull(), sex, goal.toIntOrNull() ?: 0)
    val valid = (edited.heightCm ?: 170) in 100..250 && (edited.weightKg ?: 70) in 25..250 && edited.stepGoal in 500..100_000
    Button(onClick = { onSave(edited) }, enabled = valid && edited != profile, modifier = Modifier.fillMaxWidth()) {
        Text(if (edited == profile) "Saved" else "Save")
    }
}

@Composable
private fun NumberField(label: String, value: String, allowed: IntRange, modifier: Modifier, onChange: (String) -> Unit) {
    val wrong = value.isNotEmpty() && value.toIntOrNull()?.let { it in allowed } != true
    OutlinedTextField(
        value, onValueChange = { text -> onChange(text.filter(Char::isDigit).take(6)) }, modifier,
        label = { Text(label) }, singleLine = true, isError = wrong,
        supportingText = if (wrong) ({ Text("%,d to %,d".format(allowed.first, allowed.last)) }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}