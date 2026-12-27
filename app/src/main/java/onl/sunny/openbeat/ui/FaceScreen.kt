package onl.sunny.openbeat.ui

import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import onl.sunny.openbeat.ble.FaceTransfer
import onl.sunny.openbeat.ble.Link
import onl.sunny.openbeat.ble.WatchState
import java.time.LocalDateTime
import kotlin.math.roundToInt

private val BACKGROUNDS = listOf(
    "Black" to 0xFF000000, "Navy" to 0xFF0B1F3F, "Green" to 0xFF0E3B2E, "Plum" to 0xFF3A1240,
    "Maroon" to 0xFF4A1018, "Blue" to 0xFF1E63D0, "Orange" to 0xFFE8622A, "White" to 0xFFFFFFFF,
)

// No pure black: the watch treats that as see-through.
private val INKS = listOf(
    "White" to 0xFFFFFFFF, "Red" to 0xFFFF2D2D, "Lime" to 0xFFD8FF00, "Sky" to 0xFF6CCBFF, "Rose" to 0xFFFF7A96,
    "Amber" to 0xFFFFC04D, "Orange" to 0xFFFF6A3D, "Violet" to 0xFFB3A6FF, "Dark" to 0xFF1C1B1F,
)

@Composable
fun FaceScreen(
    state: WatchState, id: String, store: FaceStore, onSend: (ByteArray) -> Unit, onSeen: () -> Unit, onOpen: (String) -> Unit, onBack: () -> Unit,
) {
    val screen = state.paired?.screen
    val face = store.open.collectAsState().value?.takeIf { it.id == id }
    LaunchedEffect(id) { store.open(id) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenTitle(face?.name ?: "Watch face", onBack) }
        if (screen == null) {
            item { Panel { Text("Connect your watch once, so OpenBeat can ask it which faces it accepts.", color = Palette.muted) } }
        } else if (face != null) {
            item(face.id) {
                val renderer = FaceRenderer(screen)
                if (face.design.custom != null) CustomFacePage(state, renderer, face.design, face.design.custom, onSend, onSeen)
                else Editor(state, renderer, face.design, store::save, onSend, onSeen, screen.maxFaceBytes)
            }
            item { FileActions(face, store, onOpen, onBack) }
        }
    }
}

/** For a face from the web editor: it can be sent, but its pictures are finished. */
@Composable
private fun CustomFacePage(
    state: WatchState, renderer: FaceRenderer, design: FaceDesign, custom: CustomFace, onSend: (ByteArray) -> Unit, onSeen: () -> Unit,
) {
    val screen = state.paired?.screen ?: return
    val scope = rememberCoroutineScope()
    val now = remember { LocalDateTime.now() }
    var tooBig by remember { mutableStateOf(false) }
    val background = remember(screen, design.photo) { renderer.background(design.photo, design.crop, design.backgroundColor) }
    val fits = renderer.fits(custom)
    val picture = remember(background, custom) { renderer.picture(background, if (fits) custom.parts else emptyList(), now).asImageBitmap() }
    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val shape = if (screen.round) CircleShape else RoundedCornerShape(36.dp)
            Image(
                picture, "Preview of the watch face with example readings",
                Modifier.border(6.dp, Palette.raised, shape).padding(6.dp)
                    .width(210.dp).aspectRatio(screen.width / screen.height.toFloat()).clip(shape),
            )
        }
        if (fits) {
            SendPanel(state, onSeen) {
                scope.launch {
                    val file = withContext(Dispatchers.Default) { renderer.file(background, custom.parts, now) }
                    tooBig = file.size > screen.maxFaceBytes
                    if (!tooBig) onSend(file)
                }
            }
        } else {
            Text(
                "This face is for a screen of ${custom.width} × ${custom.height}. Your watch has ${screen.width} × ${screen.height}.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (tooBig) Text("This face is too big for the watch. Make its digits smaller or its background simpler.", color = MaterialTheme.colorScheme.error)
        Panel { Text("Made in the web editor. To change it, export it and open the file there.", color = Palette.muted) }
    }
}

@Composable
private fun Editor(
    state: WatchState, renderer: FaceRenderer, design: FaceDesign, onDesign: (FaceDesign) -> Unit,
    onSend: (ByteArray) -> Unit, onSeen: () -> Unit, maxBytes: Int,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val screen = state.paired?.screen ?: return
    val latest by rememberUpdatedState(design)
    var photoError by remember { mutableStateOf(false) }
    var tooBig by remember(design) { mutableStateOf(false) }
    val now = remember { LocalDateTime.now() }
    val dayFirst = remember { dayFirst(DateFormat.getDateFormatOrder(context)) }
    val background = remember(screen, design.photo, design.crop, design.backgroundColor) {
        renderer.background(design.photo, design.crop, design.backgroundColor)
    }
    val items = remember(screen, design.theme, design.style, design.color, design.extras, design.prompt, design.promptColor) { renderer.items(design, dayFirst) }
    val layout = remember(screen, design.theme) { renderer.layout(design.theme) }
    val blocks = remember(items) { items.mapValues { it.value.block } }
    val spots = remember(layout, blocks, design.position, design.placed) { layout.arrange(blocks, design.position, design.placed) }
    val overlay = remember(items, spots) { items.flatMap { (item, picture) -> picture.at(spots.getValue(item)) } }
    val latestBlocks by rememberUpdatedState(blocks)
    val latestSpots by rememberUpdatedState(spots)
    var dragged by remember { mutableStateOf<FaceItem?>(null) }
    val base = remember(background, items, spots) { renderer.withFixedText(background, items, spots) }
    val picture = remember(base, overlay) { renderer.picture(base, overlay, now).asImageBitmap() }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val photo = withContext(Dispatchers.IO) { loadPhoto(context, uri) }
            photoError = photo == null
            if (photo != null) onDesign(latest.copy(photo = photo, crop = PhotoCrop()))
        }
    }

    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val shape = if (screen.round) CircleShape else RoundedCornerShape(36.dp)
            Image(
                picture, "Preview of the watch face with example readings",
                Modifier
                    .border(6.dp, Palette.raised, shape).padding(6.dp)
                    .width(210.dp).aspectRatio(screen.width / screen.height.toFloat()).clip(shape)
                    .then(
                        if (design.photo == null) Modifier else Modifier.pointerInput(design.photo, screen) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val scale = screen.width / size.width.toFloat()
                                val photo = latest.photo ?: return@detectTransformGestures
                                onDesign(latest.copy(crop = renderer.move(photo, latest.crop, pan.x * scale, pan.y * scale, zoom)))
                            }
                        },
                    )
                    // Comes after the photo, so that it sees touches first.
                    .pointerInput(layout) {
                        val scale = screen.width / size.width.toFloat()
                        var start = Spot(0, 0)
                        dragItems(
                            find = { layout.itemAt(it.x * scale, it.y * scale, latestBlocks, latestSpots) },
                            onStart = { start = latestSpots.getValue(it); dragged = it },
                            onDrag = { item, by ->
                                val to = Spot(start.x + (by.x * scale).roundToInt(), start.y + (by.y * scale).roundToInt())
                                layout.drag(item, to, latestBlocks, latestSpots)?.let { spot ->
                                    onDesign(latest.copy(placed = latest.placed + latestSpots + (item to spot)))
                                }
                            },
                            onEnd = { dragged = null },
                        )
                    }
                    .drawWithContent {
                        drawContent()
                        val item = dragged ?: return@drawWithContent
                        val scale = size.width / screen.width
                        spots.forEach { (other, spot) ->
                            val block = blocks.getValue(other)
                            drawRect(
                                if (other == item) Palette.lime else Color.Gray, Offset(spot.x * scale, spot.y * scale),
                                Size(block.width * scale, block.height * scale), style = Stroke(1.dp.toPx()),
                            )
                        }
                        if (spots[item]?.x == (screen.width - blocks.getValue(item).width) / 2) {
                            drawLine(Palette.lime, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.dp.toPx())
                        }
                    },
            )
        }
        Text(
            if (design.photo == null) "Drag anything on the face to move it."
            else "Drag anything on the face to move it. Drag the photo beside it to move the photo, pinch to zoom.",
            Modifier.fillMaxWidth(), color = Palette.muted,
            style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )

        SendPanel(state, onSeen) {
            scope.launch {
                val file = withContext(Dispatchers.Default) { renderer.file(base, overlay, now) }
                tooBig = file.size > maxBytes
                if (!tooBig) onSend(file)
            }
        }

        if (tooBig) Text("This face is too big for the watch. Try fewer extras or a plain background.", color = MaterialTheme.colorScheme.error)

        Panel {
            Label("Style")
            // What was dragged into place in one style makes no sense in the other.
            Chips(FaceTheme.entries - FaceTheme.CUSTOM, { it.label }, { it == design.theme }) {
                if (it != design.theme) onDesign(design.copy(theme = it, placed = emptyMap()))
            }
        }
        Panel {
            Label("Background")
            Swatches(BACKGROUNDS, design.backgroundColor.takeIf { design.photo == null }) { onDesign(design.copy(photo = null, backgroundColor = it)) }
            OutlinedButton(
                onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (design.photo == null) "Use a photo" else "Change photo") }
            if (photoError) Text("That photo could not be opened.", color = MaterialTheme.colorScheme.error)
        }
        Panel {
            if (design.theme == FaceTheme.STANDARD) {
                Label("Digits")
                Chips(DigitStyle.entries, { it.label }, { it == design.style }) { onDesign(design.copy(style = it)) }
            }
            if (design.theme == FaceTheme.TERMINAL) {
                Label("Prompt")
                var prompt by remember { mutableStateOf(design.prompt) }
                OutlinedTextField(
                    prompt, { prompt = FaceDesign.cleanPrompt(it); onDesign(design.copy(prompt = prompt)) }, Modifier.fillMaxWidth(),
                    label = { Text("Name") }, placeholder = { Text(FaceDesign.DEFAULT_PROMPT) }, singleLine = true,
                    supportingText = { Text("Up to 12 characters. Names starting with root@ get # instead of $.") },
                )
                Label("Prompt colour")
                Swatches(INKS, design.promptColor ?: design.color) { onDesign(design.copy(promptColor = it)) }
            }
            Label(if (design.theme == FaceTheme.STANDARD) "Colour" else "Text colour")
            Swatches(INKS, design.color) { onDesign(design.copy(color = it)) }
            Label("Position")
            Chips(ClockPosition.entries, { it.label }, { it == design.position && design.placed.isEmpty() }) {
                onDesign(design.copy(position = it, placed = emptyMap()))
            }
        }
        Panel {
            Label("Also show")
            Chips(FaceDesign.EXTRAS.toList(), { it.label }, { it in design.extras }) {
                onDesign(design.copy(extras = if (it in design.extras) design.extras - it else design.extras + it))
            }
        }
    }
}

/** Drags one item with one finger. A second finger before that leaves the gesture to the photo. */
private suspend fun PointerInputScope.dragItems(
    find: (Offset) -> FaceItem?, onStart: (FaceItem) -> Unit, onDrag: (FaceItem, Offset) -> Unit, onEnd: () -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val item = find(down.position) ?: return@awaitEachGesture
    var moving = false
    try {
        while (true) {
            val event = awaitPointerEvent()
            val finger = event.changes.find { it.id == down.id }
            if (finger == null) break
            val by = finger.position - down.position
            if (!finger.pressed) {
                // On a busy phone the finger may have moved on since the last event.
                if (moving) onDrag(item, by)
                break
            }
            if (!moving) {
                if (event.changes.count { it.pressed } > 1) break
                // Half the usual distance, to be ahead of the page scrolling.
                if (by.getDistance() < viewConfiguration.touchSlop / 2) continue
                moving = true
                onStart(item)
            }
            event.changes.forEach { it.consume() }
            onDrag(item, by)
        }
    } finally {
        if (moving) onEnd()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileActions(face: OpenFace, store: FaceStore, onOpen: (String) -> Unit, onGone: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val pickPlace = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> uri?.let(store::export) }
    Panel {
        Label("This face")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { renaming = true }) { Text("Rename") }
            OutlinedButton(onClick = { store.duplicate()?.let(onOpen) }) { Text("Duplicate") }
            OutlinedButton(onClick = { pickPlace.launch(face.name.replace(Regex("""[\\/:*?"<>|]"""), "_") + ".openbeat") }) { Text("Export") }
            OutlinedButton(onClick = { deleting = true }) { Text("Delete") }
        }
        Text(
            "Changes are saved by themselves." + if (face.design.photo != null) " An exported file includes the photo." else "",
            color = Palette.muted, style = MaterialTheme.typography.bodySmall,
        )
    }
    if (renaming) {
        var name by remember { mutableStateOf(face.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename") },
            text = { OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { renaming = false; store.rename(name) }, enabled = name.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete \"${face.name}\"?") },
            text = { Text("It is removed from this phone for good. A copy on the watch stays there.") },
            confirmButton = { TextButton(onClick = { deleting = false; store.delete(face.id); onGone() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SendPanel(state: WatchState, onSeen: () -> Unit, onSend: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    val transfer = state.face
    if (transfer is FaceTransfer.Sending) {
        KeepScreenOn()
        Panel {
            Text("Sending to the watch… ${transfer.percent}%", fontWeight = FontWeight.Medium)
            LinearProgressIndicator(progress = { transfer.percent / 100f }, Modifier.fillMaxWidth())
            Text("Keep the watch close and this page open.", color = Palette.muted, style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    when (transfer) {
        FaceTransfer.Done -> Result("The face is on your watch.", Palette.lime, onSeen)
        is FaceTransfer.Failed -> Result("Not sent. ${transfer.reason}.", MaterialTheme.colorScheme.error, onSeen)
        else -> Unit
    }
    val connected = state.link is Link.Connected
    Button(onClick = { confirm = true }, enabled = connected && !state.syncing, modifier = Modifier.fillMaxWidth()) {
        Text(if (!connected) "Watch not connected" else if (state.syncing) "Syncing…" else "Send to watch")
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Send this face?") },
            text = { Text("It replaces the custom or downloaded face on the watch. The built-in faces stay. OpenBeat cannot bring the old one back.") },
            confirmButton = { TextButton(onClick = { confirm = false; onSend() }) { Text("Send") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Result(text: String, color: Color, onSeen: () -> Unit) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), color = color)
        TextButton(onClick = onSeen) { Text("OK") }
    }
}

/** A phone that goes to sleep may cut the transfer short. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Chips(options: List<T>, label: (T) -> String, chosen: (T) -> Boolean, onPick: (T) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { FilterChip(chosen(it), onClick = { onPick(it) }, label = { Text(label(it)) }) }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(colors: List<Pair<String, Long>>, chosen: Int?, onPick: (Int) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        colors.forEach { (name, value) ->
            val selected = value.toInt() == chosen
            Box(
                Modifier
                    .size(48.dp).clip(CircleShape)
                    .selectable(selected, role = Role.RadioButton) { onPick(value.toInt()) }
                    .semantics { contentDescription = name }
                    .then(if (selected) Modifier.border(2.dp, Palette.lime, CircleShape) else Modifier)
                    .padding(7.dp).background(Color(value), CircleShape).border(1.dp, Palette.baseline, CircleShape),
            )
        }
    }
