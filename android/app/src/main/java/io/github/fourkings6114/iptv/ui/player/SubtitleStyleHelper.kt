package io.github.fourkings6114.iptv.ui.player

import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import androidx.annotation.OptIn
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
