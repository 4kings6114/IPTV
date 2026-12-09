package io.github.fourkings6114.iptv.ui.player

import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import io.github.fourkings6114.iptv.data.SubtitleSizePreset
import io.github.fourkings6114.iptv.data.SubtitleStylePreset

/**
 * Applies user-selected subtitle scale and [CaptionStyleCompat] preset cleanly to a Media3
 * [PlayerView]'s embedded [SubtitleView]. Keeps styling configuration out of [PlayerActivity].
 */
@OptIn(UnstableApi::class)
internal fun applySubtitleAppearance(
    playerView: PlayerView,
    sizePreset: SubtitleSizePreset,
    stylePreset: SubtitleStylePreset,
) {
    val subView: SubtitleView = playerView.subtitleView ?: return
    val edgeType = when (stylePreset) {
        SubtitleStylePreset.SHADOW -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
        else -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
    }
    val style = CaptionStyleCompat(
        stylePreset.fgArgb,
        stylePreset.bgArgb,
        AndroidColor.TRANSPARENT,
        edgeType,
        stylePreset.edgeArgb,
        Typeface.SANS_SERIF,
    )
    subView.setStyle(style)
    subView.setApplyEmbeddedStyles(false)
    subView.setApplyEmbeddedFontSizes(false)
    subView.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * sizePreset.scale)
    subView.setBottomPaddingFraction(0.06f)
}

/**
 * Lightweight main-thread cue delay buffer enabling positive subtitle sync offsets (`0..+5000 ms`)
 * on live HLS/DASH/TS broadcasts without relying on experimental renderer internals.
 */
@OptIn(UnstableApi::class)
internal class SubtitleDelayListener(
    private val subtitleViewProvider: () -> SubtitleView?,
    delayMs: Int,
) : Player.Listener {
    private val clampedDelayMs = delayMs.coerceIn(0, 5_000).toLong()
    private val handler = Handler(Looper.getMainLooper())

    override fun onCues(cueGroup: CueGroup) {
        if (clampedDelayMs <= 0L) return
        val cues = cueGroup.cues
        // Suppress immediate cue rendering installed by PlayerView, then re-apply after delay.
        subtitleViewProvider()?.setCues(emptyList())
        handler.postDelayed(
            { subtitleViewProvider()?.setCues(cues) },
            clampedDelayMs,
        )
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
    }
}

internal val AUDIO_LANGUAGE_PRESETS: List<Triple<String, String, String>> = listOf(
    Triple("", "خودکار", "Auto"),
    Triple("fa", "فارسی", "Persian"),
    Triple("en", "انگلیسی", "English"),
    Triple("ar", "عربی", "Arabic"),
    Triple("tr", "ترکی", "Turkish"),
    Triple("de", "آلمانی", "German"),
    Triple("fr", "فرانسوی", "French"),
    Triple("hi", "هندی", "Hindi"),
    Triple("ru", "روسی", "Russian"),
)

internal val SUBTITLE_LANGUAGE_PRESETS: List<Triple<String, String, String>> = listOf(
    Triple("off", "خاموش", "Off"),
    Triple("", "خودکار", "Auto"),
    Triple("fa", "فارسی", "Persian"),
    Triple("en", "انگلیسی", "English"),
    Triple("ar", "عربی", "Arabic"),
    Triple("tr", "ترکی", "Turkish"),
    Triple("de", "آلمانی", "German"),
    Triple("fr", "فرانسوی", "French"),
)
