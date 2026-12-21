package com.wds.storage.ui.chat

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.util.Base64
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.chat.ChatExtras
import com.wds.storage.ui.common.GlassAlertDialog
import com.wds.storage.ui.common.GlassTextButton
import java.io.File

private val avatarColors = listOf(0xFF8E8E93, 0xFF0088FF, 0xFF34C759, 0xFFFF8D28, 0xFFFF2D55, 0xFFCB30E0, 0xFF6155F5, 0xFF00C3D0).map { Color(it) }
private val faces = listOf("", "😀", "😎", "🥰", "🤓", "😺", "🐶", "🦊", "🐼", "🐯", "🦄", "👩", "👨", "👻", "🚀", "⭐")

/** [code] = "emoji|chỉ số màu"; emoji rỗng thì hiện chữ cái đầu. */
@Composable
fun Avatar(code: String, name: String, size: Int, modifier: Modifier = Modifier) {
    val face = code.substringBefore('|')
    val color = avatarColors.getOrElse(code.substringAfter('|', "0").toIntOrNull() ?: 0) { avatarColors[0] }
    Box(
        modifier.size(size.dp).clip(CircleShape).background(Brush.verticalGradient(listOf(lerp(color, Color.White, 0.35f), color))),
        contentAlignment = Alignment.Center,
    ) {
        Text(face.ifEmpty { name.take(1).uppercase() }, color = Color.White, fontSize = (size * 0.5f).sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AvatarEditor(initial: String, onDone: (String?) -> Unit) {
    var face by remember { mutableStateOf(initial.substringBefore('|')) }
    var color by remember { mutableStateOf(initial.substringAfter('|', "0").toIntOrNull() ?: 0) }
    GlassAlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(Loc.t(R.string.my_avatar)) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar("$face|$color", "A", 88)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    faces.forEach { f ->
                        Box(
                            Modifier.size(40.dp).clip(CircleShape)
                                .background(if (f == face) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { face = f },
                            contentAlignment = Alignment.Center,
                        ) { Text(f.ifEmpty { "A" }, fontSize = 22.sp) }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    avatarColors.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(30.dp).border(2.dp, if (i == color) c else Color.Transparent, CircleShape)
                                .padding(4.dp).clip(CircleShape).background(c).clickable { color = i },
                        )
                    }
                }
            }
        },
        confirmButton = { GlassTextButton(onClick = { onDone("$face|$color") }) { Text(Loc.t(R.string.done_avatar)) } },
        dismissButton = { GlassTextButton(onClick = { onDone(null) }) { Text(Loc.t(R.string.cancel)) } },
    )
}

/** Ghi AMR-WB (~1,6 KB/giây) để 25 giây vẫn lọt một gói tin 64 KB. */
class VoiceRecorder(private val ctx: Context) {
    private var rec: MediaRecorder? = null
    private val file = File(ctx.cacheDir, "voice_rec.3gp")

    @Suppress("DEPRECATION")
    fun start(): Boolean {
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
        return runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.THREE_GPP)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_WB)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(12_650)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            rec = r
        }.onFailure { r.release() }.isSuccess
    }

    /** Trả về nội dung tin thoại, hoặc null nếu huỷ / ghi quá ngắn. */
    fun stop(seconds: Int, keep: Boolean): String? {
        val r = rec ?: return null
        rec = null
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        val body = if (ok && keep) ChatExtras.VOICE + seconds.coerceAtLeast(1) + ":" + Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) else null
        file.delete()
        return body
    }
}

@Composable
fun VoiceContent(id: String, body: String, fg: Color) {
    val ctx = LocalContext.current
    val secs = body.removePrefix(ChatExtras.VOICE).substringBefore(':').toIntOrNull() ?: 0
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    fun stop() { player?.release(); player = null }
    DisposableEffect(id) { onDispose { stop() } }
    Row(
        Modifier.clickable {
            if (player != null) stop() else runCatching {
                val f = File(ctx.cacheDir, "voice_$id.3gp")
                f.writeBytes(Base64.decode(body.substringAfterLast(':'), Base64.NO_WRAP))
                player = MediaPlayer().apply {
                    setDataSource(f.absolutePath)
                    setOnCompletionListener { stop() }
                    prepare()
                    start()
                }
            }
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (player == null) Icons.Filled.PlayArrow else Icons.Filled.Stop, contentDescription = null, tint = fg)
        Canvas(Modifier.width(120.dp).height(24.dp)) {
            val step = size.width / 30
            for (i in 0 until 30) {
                val h = size.height * (0.25f + 0.75f * ((body[body.length - 1 - (i * 37) % (body.length / 2)].code * 7) % 17) / 16f)
                drawLine(fg, androidx.compose.ui.geometry.Offset(i * step, (size.height - h) / 2), androidx.compose.ui.geometry.Offset(i * step, (size.height + h) / 2), step * 0.45f, StrokeCap.Round)
            }
        }
        Text("0:%02d".format(secs), color = fg, style = MaterialTheme.typography.labelMedium)
    }
}
