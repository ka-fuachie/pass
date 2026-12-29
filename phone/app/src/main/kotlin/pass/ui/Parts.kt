package pass.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pass.Entry
import pass.Where
import pass.link.Source
import pass.size

@Composable fun Label(text: String) = Text(text, Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp), Colors.accent, style = MaterialTheme.typography.titleSmall)

@Composable fun Button(icon: ImageVector, what: String, modifier: Modifier = Modifier, ink: Color = Colors.ink, size: Dp = 22.dp, onClick: () -> Unit) =
    IconButton(onClick, modifier) { Icon(icon, what, Modifier.size(size), ink) }

private class Look(val back: Long, val ink: Long, val icon: ImageVector)

private fun look(kind: String, name: String, light: Boolean): Look {
    val end = name.substringAfterLast('.', "").lowercase()
    return when {
        // The only one that is nearly white, so it turns around when what is behind it is white too.
        kind == "text" -> if (light) Look(0xFF3A3A3A, 0xFFF4F1E8, Icons.Text) else Look(0xFFF4F1E8, 0xFF3A3A3A, Icons.Text)
        kind == "link" -> Look(0xFF2F7BD9, 0xFFFFFFFF, Icons.Globe)
        kind == "folder" -> Look(0xFF3E7CB8, 0xFFFFFFFF, Icons.Folder)
        kind == "image" || end in pictures -> Look(0xFF8E5560, 0xFFFFFFFF, Icons.Image)
        end in setOf("mov", "mp4", "mkv", "webm", "avi", "m4v", "3gp") -> Look(0xFF4A4F63, 0xFFFFFFFF, Icons.Film)
        end in setOf("zip", "gz", "tar", "rar", "7z", "apk", "dmg") -> Look(0xFF7A6A4F, 0xFFFFFFFF, Icons.Archive)
        end == "pdf" -> Look(0xFFD9483B, 0xFFFFFFFF, Icons.Document)
        else -> Look(0xFF5A6072, 0xFFFFFFFF, Icons.Document)
    }
}

private val pictures = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp")

/** The coloured square before a name, or the picture itself. [way] is a small arrow on its corner. */
@Composable fun Tile(kind: String, name: String, size: Dp, file: String? = null, source: Source? = null, way: ImageVector? = null) {
    val context = LocalContext.current
    val picture by produceState<Bitmap?>(null, file, source) {
        if (kind != "image" && name.substringAfterLast('.', "").lowercase() !in pictures) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                val from = when {
                    file != null -> if (Where.isPath(file)) ImageDecoder.createSource(File(file)) else ImageDecoder.createSource(context.contentResolver, Uri.parse(file))
                    source is pass.UriSource -> ImageDecoder.createSource(context.contentResolver, source.uri)
                    else -> return@withContext null
                }
                ImageDecoder.decodeBitmap(from) { decoder, info, _ ->
                    decoder.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 160))
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (e: Exception) { null }
        }
    }
    val look = look(kind, name, Colors.light)
    Box {
        Box(Modifier.size(size).clip(RoundedCornerShape(size * .24f)).background(Color(look.back)), Alignment.Center) {
            val shown = picture
            if (shown != null) Image(shown.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            else Icon(look.icon, null, Modifier.size(size * .48f), Color(look.ink))
        }
        if (way != null) Box(Modifier.align(Alignment.BottomEnd).offset(7.dp, 6.dp).size(23.dp).clip(CircleShape).background(Colors.card).padding(2.dp).clip(CircleShape).background(Colors.accent), Alignment.Center) {
            Icon(way, null, Modifier.size(12.dp), Colors.onAccent)
        }
    }
}

/** "3.2 MB, 17:12" */
fun about(entry: Entry, now: Long): String {
    val what = when (entry.kind) {
        "text" -> "Text"
        "link" -> "Link"
        "folder" -> (if (entry.count == 1) "1 file" else "${entry.count} files") + ", " + size(entry.size)
        else -> size(entry.size)
    }
    return "$what, ${moment(entry.time, now)}"
}

private fun moment(time: Long, now: Long): String {
    if (now - time < 60_000) return "just now"
    val then = Calendar.getInstance().apply { timeInMillis = time }
    val day = Calendar.getInstance().apply { timeInMillis = now }
    fun same() = then[Calendar.YEAR] == day[Calendar.YEAR] && then[Calendar.DAY_OF_YEAR] == day[Calendar.DAY_OF_YEAR]
    if (same()) return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(time))
    day.add(Calendar.DAY_OF_YEAR, -1)
    return if (same()) "yesterday" else SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(time))
}
