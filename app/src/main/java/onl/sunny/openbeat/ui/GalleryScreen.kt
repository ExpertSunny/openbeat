package onl.sunny.openbeat.ui

import android.graphics.Bitmap
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import onl.sunny.openbeat.protocol.WatchScreen
import java.time.LocalDateTime

@Composable
fun GalleryScreen(screen: WatchScreen?, store: FaceStore, onOpen: (String) -> Unit) {
    val faces by store.faces.collectAsState()
    // Any type, because phones do not know this kind of file. What is in it is checked instead.
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(store::import) }

    LazyVerticalGrid(
        GridCells.Fixed(2), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        fun wide(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }
        wide { ScreenTitle("Watch faces", null) }
        if (screen == null) {
            wide { Panel { Text("Connect your watch once, so OpenBeat can ask it which faces it accepts.", color = Palette.muted) } }
            return@LazyVerticalGrid
        }
        wide {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { onOpen(store.create()) }, Modifier.weight(1f), enabled = faces != null) { Text("New face") }
                OutlinedButton(onClick = { pickFile.launch(arrayOf("*/*")) }, Modifier.weight(1f), enabled = faces != null) { Text("Import") }
            }
        }
        if (faces?.isEmpty() == true) {
            wide { Panel { Text("No faces yet. Make one, or import one from a file.", color = Palette.muted) } }
        }
        items(faces.orEmpty(), key = { it.id }) { face -> FaceCard(face, screen, store) { onOpen(face.id) } }
    }
}

@Composable
private fun FaceCard(face: FaceEntry, screen: WatchScreen, store: FaceStore, onOpen: () -> Unit) {
    val context = LocalContext.current
    val dayFirst = remember { dayFirst(DateFormat.getDateFormatOrder(context)) }
    val picture by produceState<Bitmap?>(null, face.id, face.version, screen) {
        value = store.picture(face.id) { FaceRenderer(screen).preview(it, dayFirst, LocalDateTime.now()) }
    }
    Column(
        Modifier.clip(MaterialTheme.shapes.large).background(Palette.card).clickable(onClickLabel = "Edit", onClick = onOpen).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val shape = if (screen.round) CircleShape else RoundedCornerShape(26.dp)
        Box(
            Modifier.fillMaxWidth().aspectRatio(screen.width / screen.height.toFloat())
                .border(4.dp, Palette.raised, shape).padding(4.dp).clip(shape).background(Palette.background),
        ) {
            picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
        }
        Text(face.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
