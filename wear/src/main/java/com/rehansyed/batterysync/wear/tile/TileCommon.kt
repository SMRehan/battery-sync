package com.rehansyed.batterysync.wear.tile

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.core.content.res.ResourcesCompat
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.types.LayoutColor
import com.google.common.util.concurrent.ListenableFuture
import com.rehansyed.batterysync.wear.MainActivity
import com.rehansyed.batterysync.wear.WearLevels
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Wear tokens (design/tokens/tokens.json, color.schemes.brand.wear). Wear is dark only. */
internal object TileColors {
    private fun c(argb: Long) = LayoutColor(argb.toInt())

    val scheme = ColorScheme(
        primary = c(WearLevels.self.primary), primaryDim = c(WearLevels.self.primaryDim), primaryContainer = c(WearLevels.self.container),
        onPrimary = c(WearLevels.self.onPrimary), onPrimaryContainer = c(WearLevels.self.onContainer),
        tertiary = c(WearLevels.direct.primary), tertiaryContainer = c(WearLevels.direct.container),
        onTertiary = c(WearLevels.direct.onPrimary), onTertiaryContainer = c(WearLevels.direct.onContainer),
        surfaceContainerLow = c(0xFF1B1C18), surfaceContainer = c(0xFF262622), surfaceContainerHigh = c(0xFF30312D),
        onSurface = c(0xFFF3F1EA), onSurfaceVariant = c(0xFFC6C7BA),
        outline = c(0xFF909286), outlineVariant = c(0xFF46483E),
        background = c(0xFF000000), onBackground = c(0xFFFFFFFF),
        error = c(0xFFFFB4AB), errorContainer = c(0xFF93000A), onError = c(0xFF690005), onErrorContainer = c(0xFFFFDAD6),
    )

    val track = c(0xFF3B3C38)
    val staleTrack = c(0xFF3A3C33)
    fun of(argb: Int) = LayoutColor(argb)
}

/** Runs [block] on a background thread and hands its result to a tile callback as a future. */
internal fun <T> futureOf(tag: String, block: suspend () -> T): ListenableFuture<T> =
    CallbackToFutureAdapter.getFuture { completer ->
        CoroutineScope(Dispatchers.Default).launch {
            runCatching { block() }.onSuccess { completer.set(it) }.onFailure { completer.setException(it) }
        }
        tag
    }

/** Tapping the edge button opens the watch app. */
internal fun openAppClickable(c: Context): ModifiersBuilders.Clickable =
    ModifiersBuilders.Clickable.Builder()
        .setId("open")
        .setOnClick(
            ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(
                    ActionBuilders.AndroidActivity.Builder()
                        .setPackageName(c.packageName)
                        .setClassName(ComponentName(c, MainActivity::class.java).className)
                        .build(),
                ).build(),
        ).build()

/** Icons are pre-tinted bitmaps registered as inline image resources, ids built from the drawable and colour. */
internal object TileIcons {
    private const val PX = 48

    fun id(res: Int, color: Int) = "i${res}_${Integer.toHexString(color)}"

    /** "res:color,res:color": the tile's resources version, which also tells the resources request what to build. */
    fun version(pairs: Collection<Pair<Int, Int>>): String =
        "v1;" + pairs.distinct().joinToString(",") { "${it.first}:${it.second}" }

    fun parse(version: String): List<Pair<Int, Int>> =
        version.substringAfter(';', "").split(',').filter { it.contains(':') }
            .map { it.substringBefore(':').toInt() to it.substringAfter(':').toInt() }

    fun resources(c: Context, version: String): ResourceBuilders.Resources {
        val b = ResourceBuilders.Resources.Builder().setVersion(version)
        parse(version).forEach { (res, color) ->
            render(c, res, color)?.let { b.addIdToImageMapping(id(res, color), it) }
        }
        return b.build()
    }

    private fun render(c: Context, res: Int, color: Int): ResourceBuilders.ImageResource? {
        val d = ResourcesCompat.getDrawable(c.resources, res, null)?.mutate() ?: return null
        d.setTint(color)
        d.setBounds(0, 0, PX, PX)
        val bmp = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888)
        d.draw(Canvas(bmp))
        val buf = ByteBuffer.allocate(bmp.byteCount)
        bmp.copyPixelsToBuffer(buf)
        return ResourceBuilders.ImageResource.Builder()
            .setInlineResource(
                ResourceBuilders.InlineImageResource.Builder()
                    .setData(buf.array())
                    .setWidthPx(PX).setHeightPx(PX)
                    .setFormat(ResourceBuilders.IMAGE_FORMAT_ARGB_8888)
                    .build(),
            ).build()
    }

    fun image(res: Int, color: Int, sizeDp: Float): LayoutElementBuilders.Image =
        LayoutElementBuilders.Image.Builder()
            .setResourceId(id(res, color))
            .setWidth(DimensionBuilders.dp(sizeDp))
            .setHeight(DimensionBuilders.dp(sizeDp))
            .setContentScaleMode(LayoutElementBuilders.CONTENT_SCALE_MODE_FIT)
            .build()
}
