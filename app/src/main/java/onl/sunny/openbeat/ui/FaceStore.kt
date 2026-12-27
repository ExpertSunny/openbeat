package onl.sunny.openbeat.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.DateFormat
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import onl.sunny.openbeat.protocol.Pixels
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/** A face in the gallery. [version] changes whenever its file does. */
data class FaceEntry(val id: String, val name: String, val version: Long)

/** The face being edited. */
data class OpenFace(val id: String, val name: String, val design: FaceDesign)

/**
 * The gallery. Every face is one file in the app's private storage, with its own copy of the photo,
 * in the same format as an exported one. Call from the main thread; the work happens in the background,
 * one thing at a time and in order.
 */
class FaceStore(private val context: Context) {
    private val folder = File(context.filesDir, "faces")
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + worker)

    private val _faces = MutableStateFlow<List<FaceEntry>?>(null)
    private val _open = MutableStateFlow<OpenFace?>(null)
    private val _notice = MutableStateFlow<String?>(null)

    /** Newest first. Null until the gallery has been read. */
    val faces = _faces.asStateFlow()
    val open = _open.asStateFlow()

    /** The outcome of the last import, export or save that the user should know about. */
    val notice = _notice.asStateFlow()

    private var unsaved: OpenFace? = null
    private var saving: Job? = null

    /** The last photo as it is in its file, so that moving a digit does not compress the photo again. */
    private var lastPhoto: Pair<Bitmap, ByteArray>? = null

    init {
        scope.launch {
            attempt("Your last design could not be moved to the gallery") { adoptSingleDesign() }
            val files = folder.listFiles { file -> file.extension == EXTENSION }.orEmpty()
            _faces.value = files.mapNotNull { file ->
                runCatching { file.inputStream().use { FaceFile.read(it, withPhoto = false) } }.getOrNull()
                    ?.let { FaceEntry(file.nameWithoutExtension, faceName(it.values), file.lastModified()) }
            }.sortedByDescending { it.id }
        }
    }

    fun open(id: String) {
        if (_open.value?.id == id) return
        close()
        scope.launch {
            attempt("This face could not be opened") {
                val file = file(id).inputStream().use { FaceFile.read(it) }
                val photo = file.photo?.let(::decode)
                if (photo != null) lastPhoto = photo to file.photo
                _open.value = OpenFace(id, faceName(file.values), faceDesign(file.values, photo, custom(file)))
            }
        }
    }

    fun close() {
        flush()
        _open.value = null
    }

    fun save(design: FaceDesign) = change { it.copy(design = design) }

    fun rename(name: String) = change { it.copy(name = cleanName(name).ifEmpty { it.name }) }

    /** Returns the id of the new face, which can be opened right away. */
    fun create(): String {
        val names = _faces.value.orEmpty().map { it.name }
        val name = generateSequence(1) { it + 1 }.map { "Face $it" }.first { it !in names }
        return add(name, FaceDesign.initial(DateFormat.is24HourFormat(context)))
    }

    fun duplicate(): String? = _open.value?.let { add(cleanName("Copy of ${it.name}"), it.design) }

    fun delete(id: String) {
        if (_open.value?.id == id) {
            saving?.cancel()
            unsaved = null
            _open.value = null
        }
        scope.launch {
            file(id).delete()
            _faces.update { all -> all?.filter { it.id != id } }
        }
    }

    fun export(to: Uri) {
        val face = _open.value ?: return
        scope.launch {
            attempt("Not exported") {
                val bytes = bytes(face)
                val out = context.contentResolver.openOutputStream(to, "wt") ?: throw IOException("The file could not be created")
                out.use { it.write(bytes) }
                _notice.value = "Exported \"${face.name}\"."
            }
        }
    }

    fun import(from: Uri) {
        scope.launch {
            attempt("Not imported") {
                val input = context.contentResolver.openInputStream(from) ?: throw IOException("The file could not be opened")
                val file = input.use { FaceFile.read(it) }
                val photo = file.photo?.let { decode(it) ?: throw IOException("Its photo is damaged") }
                val face = OpenFace(newId(), faceName(file.values), faceDesign(file.values, photo, custom(file)))
                // Written anew, so only what OpenBeat understood is kept.
                write(face)
                _notice.value = "Imported \"${face.name}\"."
            }
        }
    }

    fun noticeSeen() {
        _notice.value = null
    }

    /** A small picture for the gallery, or null if the face cannot be read. */
    suspend fun picture(id: String, draw: (FaceDesign) -> Bitmap): Bitmap? {
        val design = withContext(worker) {
            runCatching {
                val file = file(id).inputStream().use { FaceFile.read(it) }
                faceDesign(file.values, file.photo?.let(::decode), custom(file))
            }.getOrNull()
        } ?: return null
        return withContext(Dispatchers.Default) { draw(design) }
    }

    private fun change(edit: (OpenFace) -> OpenFace) {
        val face = edit(_open.value ?: return)
        _open.value = face
        unsaved = face
        saving?.cancel()
        saving = scope.launch {
            // A drag changes the design many times a second; only where it stops matters.
            delay(SETTLE_MS)
            attempt("Not saved") { write(face) }
        }
    }

    private fun flush() {
        val face = unsaved ?: return
        unsaved = null
        saving?.cancel()
        scope.launch { attempt("Not saved") { write(face) } }
    }

    private fun add(name: String, design: FaceDesign): String {
        val face = OpenFace(newId(), name, design)
        scope.launch { attempt("Not saved") { write(face) } }
        return face.id
    }

    private fun newId(): String {
        val taken = _faces.value.orEmpty().mapNotNull { it.id.toLongOrNull() }.maxOrNull() ?: 0
        return max(System.currentTimeMillis(), taken + 1).toString()
    }

    private fun file(id: String) = File(folder, "$id.$EXTENSION")

    private fun bytes(face: OpenFace) = face.design.run {
        FaceFile(faceValues(face.name, this), photo?.let(::encode), custom?.sheet, custom?.design).write()
    }

    /** What the web editor made, or null for a face made in the app. */
    private fun custom(file: FaceFile): CustomFace? {
        if (!isCustom(file.values)) return null
        val sheet = file.parts ?: throw IOException("Its pictures are missing")
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(sheet, 0, sheet.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) throw IOException("Its pictures are damaged")
        if (options.outWidth.toLong() * options.outHeight > MAX_PIXELS) throw IOException("Its pictures are too large")
        val bitmap = BitmapFactory.decodeByteArray(sheet, 0, sheet.size) ?: throw IOException("Its pictures are damaged")
        val argb = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return customFace(file.values, Pixels(bitmap.width, bitmap.height, argb), sheet, file.design)
    }

    private fun write(face: OpenFace) {
        folder.mkdirs()
        // Written next to the old file and then swapped, so being stopped halfway loses nothing.
        val draft = File(folder, "${face.id}.tmp")
        draft.writeBytes(bytes(face))
        if (!draft.renameTo(file(face.id))) throw IOException("The file could not be replaced")
        val entry = FaceEntry(face.id, face.name, System.nanoTime())
        _faces.update { all -> (all.orEmpty().filter { it.id != face.id } + entry).sortedByDescending { it.id } }
    }

    private fun encode(photo: Bitmap): ByteArray {
        lastPhoto?.let { (bitmap, bytes) -> if (bitmap === photo) return bytes }
        val out = ByteArrayOutputStream()
        if (!photo.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("The photo could not be saved")
        return out.toByteArray().also { lastPhoto = photo to it }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = max(1, min(options.outWidth, options.outHeight) / PHOTO_SIZE)
        // A very long and thin picture would still be huge.
        while (options.outWidth.toLong() * options.outHeight / options.inSampleSize / options.inSampleSize > MAX_PIXELS) options.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private inline fun attempt(problem: String, action: () -> Unit) {
        try {
            action()
        } catch (e: IOException) {
            _notice.value = "$problem. ${e.message.orEmpty()}".trim()
        } catch (e: SecurityException) {
            _notice.value = "$problem. No access to that file."
        }
    }

    /** Before there was a gallery, one design was kept in preferences. */
    private fun adoptSingleDesign() {
        val prefs = context.getSharedPreferences("face", Context.MODE_PRIVATE)
        val oldFolder = File(context.filesDir, "face")
        if (prefs.contains("style")) {
            fun text(key: String) = prefs.getString(key, null)
            val values = buildMap {
                for (key in listOf("theme", "style", "position", "placed")) text(key)?.let { put(key, it) }
                for (key in listOf("color", "background")) put(key, "%08X".format(prefs.getInt(key, -1)))
                for (key in listOf("zoom", "cropX", "cropY")) put(key, prefs.getFloat(key, if (key == "zoom") 1f else 0.5f).toString())
                prefs.getStringSet("extras", null)?.let { put("extras", it.joinToString(",")) }
            }
            val photo = text("photo")?.let { BitmapFactory.decodeFile(File(oldFolder, it).path) }
            write(OpenFace(newId(), "My face", faceDesign(values, photo)))
            prefs.edit(commit = true) { clear() }
        }
        oldFolder.deleteRecursively()
    }

    private companion object {
        const val EXTENSION = "face"
        const val SETTLE_MS = 300L
        const val MAX_PIXELS = 8_000_000L
    }
}
