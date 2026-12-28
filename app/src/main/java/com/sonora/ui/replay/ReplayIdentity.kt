package com.sonora.ui.replay

import android.content.Context
import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.drawable.toBitmap
import com.sonora.ui.ArtworkLoader
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.sonora.ui.profile.resolveActiveProfileDisplayName
import com.sonora.ui.profile.publicProfileHandle
import java.io.File
import java.net.URI

internal data class ReplayIdentity(val name: String, val handle: String?, val avatar: String?) {
    val initial: String get() {
        val label = name.trim().removePrefix("@").trimStart().ifEmpty { "?" }
        return label.take(Character.charCount(label.codePointAt(0))).uppercase()
    }
}

private val anonymousNames = setOf("personal", "channel", "null", "local listener", "local-audiophile")
private val spaces = Regex("""\s+""")

private fun String?.nameOrNull() = this?.trim()?.replace(spaces, " ")?.takeUnless {
    val name = it.removePrefix("@").trim()
    name.isEmpty() || name.lowercase() in anonymousNames || '@' in name || name.any(Char::isISOControl)
}

private fun String?.avatarUri(local: Boolean): String? {
    val value = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (local && value.startsWith('/') && value.length > 1 && !value.startsWith("//")) return value
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (uri.rawUserInfo != null) return null
    return when {
        !local && uri.scheme == "https" && !uri.host.isNullOrBlank() -> value
        local && uri.scheme == "content" && !uri.rawAuthority.isNullOrBlank() -> value
        local && uri.scheme == "file" && uri.rawAuthority == null &&
            uri.path?.let { it.startsWith('/') && it.length > 1 } == true -> value
        else -> null
    }
}

// Only pass metadata from the signed-in active channel. Never turn an account email into a handle.
internal fun replayIdentity(local: String?, localAvatar: String?, profile: String? = null, account: String? = null,
                           handle: String? = null, avatar: String? = null): ReplayIdentity? {
    val resolved = resolveActiveProfileDisplayName(local, profile, account)
    // A local alias stays private even if the next account happens to have the same name.
    if (resolved.customName != null) {
        val alias = resolved.customName.nameOrNull() ?: return null
        return ReplayIdentity(alias, null, localAvatar.avatarUri(local = true))
    }
    val name = resolved.ytmName.nameOrNull() ?: return null
    val tag = handle.publicProfileHandle().nameOrNull()?.takeUnless {
        it.removePrefix("@").equals(name.removePrefix("@"), true)
    }
    return ReplayIdentity(name, tag, avatar.avatarUri(local = false))
}

internal data class ReplayFooter(val signature: String, val identity: ReplayIdentity?)
internal fun replayFooter(signature: String, identity: ReplayIdentity?, show: Boolean) = ReplayFooter(signature, identity.takeIf { show })
internal fun ReplayIdentity.fallbackInitial(photoAvailable: Boolean) = if (photoAvailable) null else initial

internal suspend fun ReplayIdentity.loadAvatar(context: Context): Bitmap? {
    val uri = avatar ?: return null
    return try {
        withTimeoutOrNull(3500) {
            withContext(Dispatchers.IO) {
                // Reuse the account menu photo, including when the device is now offline.
                val cached = ArtworkLoader.cached("avatar:$uri", 256)?.takeUnless { it.isRecycled }
                val photo = cached ?: run {
                    val request = ImageRequest.Builder(context).data(if (uri.startsWith('/')) File(uri) else uri)
                        .size(160).allowHardware(false).build()
                    (context.imageLoader.execute(request) as? SuccessResult)?.drawable?.toBitmap()
                }
                if (photo?.config == Bitmap.Config.HARDWARE) photo.copy(Bitmap.Config.ARGB_8888, false) else photo
            }
        }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }
    catch (_: OutOfMemoryError) { null }
}

// Both canvases use a 1080px-wide grid. Reserve the measured wordmark before allocating the trailing slot.
internal class ReplayFooterLayout(brandWidth: Float) {
    val brandEnd = 144f + minOf(brandWidth, 520f)
    val right = 1012f
    val radius = 39f
    val labelWidth = right - brandEnd - 28f - 2 * radius - 16f
    fun avatarCenter(textWidth: Float) = right - textWidth.coerceIn(0f, labelWidth) - 16f - radius
}

internal fun Canvas.drawReplayFooter(footer: ReplayFooter, logo: Bitmap?, avatar: Bitmap?, y: Float,
                                     foreground: Int = Color.WHITE, accent: Int = 0xFFE3C57E.toInt()) {
    val pen = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        color = foreground
        typeface = Typeface.DEFAULT_BOLD
        textSize = 40f
    }
    logo?.let { drawBitmap(it, null, RectF(68f,y-28,124f,y+28),pen) }
    val brandWidth = pen.measureText(footer.signature)
    if (brandWidth > 520f) pen.textSize *= 520f / brandWidth
    drawText(footer.signature,144f,y+16,pen)
    val user = footer.identity ?: return
    val layout = ReplayFooterLayout(pen.measureText(footer.signature))
    pen.textAlign = Paint.Align.RIGHT
    fun label(text: String, size: Float, baseline: Float, muted: Boolean = false): Float {
        pen.typeface = if (muted) Typeface.DEFAULT else Typeface.DEFAULT_BOLD
        pen.textSize = size
        pen.alpha = if (muted) 174 else 255
        val shown = TextUtils.ellipsize(text,pen,layout.labelWidth,TextUtils.TruncateAt.END).toString()
        drawText(shown,layout.right,baseline,pen)
        return pen.measureText(shown)
    }
    val nameWidth = label(user.name,35f,if (user.handle == null) y+12 else y-3)
    val handleWidth = user.handle?.let { label(it,28f,y+32,true) } ?: 0f
    val x = layout.avatarCenter(maxOf(nameWidth,handleWidth))
    pen.color = INK
    drawCircle(x,y,layout.radius,pen)
    val photo = avatar?.takeUnless { it.isRecycled || it.config == Bitmap.Config.HARDWARE }
    val initial = user.fallbackInitial(photo != null)
    if (initial != null) {
        pen.color = accent
        pen.typeface = Typeface.DEFAULT_BOLD
        pen.textAlign = Paint.Align.CENTER
        pen.textSize = 36f
        drawText(initial,x,y-(pen.ascent()+pen.descent())/2,pen)
    } else if (photo != null) {
        val scale = 2 * layout.radius / minOf(photo.width, photo.height)
        pen.shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate(x - photo.width * scale / 2, y - photo.height * scale / 2)
            })
        }
        drawCircle(x,y,layout.radius,pen)
        pen.shader = null
    }
    pen.color = 0x24FFFFFF
    pen.style = Paint.Style.STROKE
    pen.strokeWidth = 2f
    drawCircle(x,y,layout.radius,pen)
}
