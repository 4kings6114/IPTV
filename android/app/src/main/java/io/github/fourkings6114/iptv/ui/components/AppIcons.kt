package io.github.fourkings6114.iptv.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Lightweight, bespoke vector icon set avoiding the multi-MB material-icons-extended dependency.
 */
object AppIcons {
    private fun filled(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.White), pathBuilder = block)
        }.build()

    private fun stroked(
        name: String,
        strokeWidth: Float = 2f,
        block: PathBuilder.() -> Unit,
    ): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = strokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    val Crown: ImageVector by lazy {
        filled("Crown") {
            moveTo(3f, 18f)
            lineTo(5f, 8f)
            lineTo(9.5f, 12.5f)
            lineTo(12f, 6f)
            lineTo(14.5f, 12.5f)
            lineTo(19f, 8f)
            lineTo(21f, 18f)
            close()
            moveTo(4f, 20f)
            horizontalLineTo(20f)
            verticalLineTo(21.5f)
            horizontalLineTo(4f)
            close()
        }
    }

    val Tv: ImageVector by lazy {
        stroked("Tv") {
            moveTo(4f, 6f); horizontalLineTo(20f); verticalLineTo(17f); horizontalLineTo(4f); close()
            moveTo(8f, 21f); horizontalLineTo(16f)
            moveTo(12f, 17f); verticalLineTo(21f)
        }
    }

    val Guide: ImageVector by lazy {
        stroked("Guide") {
            moveTo(3f, 5f); horizontalLineTo(21f); verticalLineTo(19f); horizontalLineTo(3f); close()
            moveTo(9f, 5f); verticalLineTo(19f)
            moveTo(3f, 10f); horizontalLineTo(21f)
            moveTo(3f, 14.5f); horizontalLineTo(21f)
            moveTo(14.5f, 10f); verticalLineTo(14.5f)
        }
    }

    val Pause: ImageVector by lazy {
        filled("Pause") {
            moveTo(6f, 5f); horizontalLineTo(10f); verticalLineTo(19f); horizontalLineTo(6f); close()
            moveTo(14f, 5f); horizontalLineTo(18f); verticalLineTo(19f); horizontalLineTo(14f); close()
        }
    }

    val SkipNext: ImageVector by lazy {
        filled("SkipNext") {
            moveTo(5f, 6f); lineTo(15f, 12f); lineTo(5f, 18f); close()
            moveTo(16.5f, 6f); horizontalLineTo(19f); verticalLineTo(18f); horizontalLineTo(16.5f); close()
        }
    }

    val SkipPrev: ImageVector by lazy {
        filled("SkipPrev") {
            moveTo(19f, 6f); lineTo(9f, 12f); lineTo(19f, 18f); close()
            moveTo(5f, 6f); horizontalLineTo(7.5f); verticalLineTo(18f); horizontalLineTo(5f); close()
        }
    }

    val Filter: ImageVector by lazy {
        stroked("Filter") {
            moveTo(4f, 6f); horizontalLineTo(20f)
            moveTo(7f, 12f); horizontalLineTo(17f)
            moveTo(10f, 18f); horizontalLineTo(14f)
        }
    }

    val Grid: ImageVector by lazy {
        stroked("Grid") {
            moveTo(4f, 4f); horizontalLineTo(10f); verticalLineTo(10f); horizontalLineTo(4f); close()
            moveTo(14f, 4f); horizontalLineTo(20f); verticalLineTo(10f); horizontalLineTo(14f); close()
            moveTo(4f, 14f); horizontalLineTo(10f); verticalLineTo(20f); horizontalLineTo(4f); close()
            moveTo(14f, 14f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(14f); close()
        }
    }

    val ViewList: ImageVector by lazy {
        stroked("ViewList") {
            moveTo(4f, 6f); horizontalLineTo(20f)
            moveTo(4f, 12f); horizontalLineTo(20f)
            moveTo(4f, 18f); horizontalLineTo(20f)
        }
    }

    val Compact: ImageVector by lazy {
        stroked("Compact") {
            moveTo(4f, 5f); horizontalLineTo(20f)
            moveTo(4f, 9.5f); horizontalLineTo(20f)
            moveTo(4f, 14.5f); horizontalLineTo(20f)
            moveTo(4f, 19f); horizontalLineTo(20f)
        }
    }

    val Mirror: ImageVector by lazy {
        stroked("Mirror") {
            moveTo(12f, 3f); lineTo(20f, 6.5f); verticalLineTo(12f)
            curveTo(20f, 16.8f, 16.4f, 20f, 12f, 21f)
            curveTo(7.6f, 20f, 4f, 16.8f, 4f, 12f)
            verticalLineTo(6.5f); close()
            moveTo(9f, 12f); lineTo(11.2f, 14.2f); lineTo(15.5f, 9.8f)
        }
    }

    val PiP: ImageVector by lazy {
        stroked("PiP") {
            moveTo(3f, 5f); horizontalLineTo(21f); verticalLineTo(19f); horizontalLineTo(3f); close()
            moveTo(12f, 11.5f); horizontalLineTo(18.5f); verticalLineTo(16.5f); horizontalLineTo(12f); close()
        }
    }

    val External: ImageVector by lazy {
        stroked("External") {
            moveTo(14f, 4f); horizontalLineTo(20f); verticalLineTo(10f)
            moveTo(10f, 14f); lineTo(20f, 4f)
            moveTo(19f, 14f); verticalLineTo(20f); horizontalLineTo(4f); verticalLineTo(5f); horizontalLineTo(10f)
        }
    }

    val Lock: ImageVector by lazy {
        stroked("Lock") {
            moveTo(6f, 11f); horizontalLineTo(18f); verticalLineTo(20f); horizontalLineTo(6f); close()
            moveTo(8.5f, 11f); verticalLineTo(7.5f)
            curveTo(8.5f, 5.2f, 10f, 4f, 12f, 4f)
            curveTo(14f, 4f, 15.5f, 5.2f, 15.5f, 7.5f)
            verticalLineTo(11f)
        }
    }

    val Unlock: ImageVector by lazy {
        stroked("Unlock") {
            moveTo(6f, 11f); horizontalLineTo(18f); verticalLineTo(20f); horizontalLineTo(6f); close()
            moveTo(8.5f, 11f); verticalLineTo(7.5f)
            curveTo(8.5f, 5.2f, 10f, 4f, 12f, 4f)
            curveTo(13.8f, 4f, 15.2f, 5f, 15.5f, 6.8f)
        }
    }

    val Aspect: ImageVector by lazy {
        stroked("Aspect") {
            moveTo(3f, 6f); horizontalLineTo(21f); verticalLineTo(18f); horizontalLineTo(3f); close()
            moveTo(7f, 12f); verticalLineTo(9f); horizontalLineTo(10f)
            moveTo(17f, 12f); verticalLineTo(15f); horizontalLineTo(14f)
        }
    }

    val Tracks: ImageVector by lazy {
        stroked("Tracks") {
            moveTo(4f, 7f); horizontalLineTo(13f)
            moveTo(17f, 7f); horizontalLineTo(20f)
            moveTo(15f, 5f); verticalLineTo(9f)
            moveTo(4f, 12f); horizontalLineTo(8f)
            moveTo(12f, 12f); horizontalLineTo(20f)
            moveTo(10f, 10f); verticalLineTo(14f)
            moveTo(4f, 17f); horizontalLineTo(15f)
            moveTo(19f, 17f); horizontalLineTo(20f)
            moveTo(17f, 15f); verticalLineTo(19f)
        }
    }

    val Timer: ImageVector by lazy {
        stroked("Timer") {
            moveTo(12f, 6f)
            curveTo(7.8f, 6f, 4.5f, 9.3f, 4.5f, 13.5f)
            curveTo(4.5f, 17.7f, 7.8f, 21f, 12f, 21f)
            curveTo(16.2f, 21f, 19.5f, 17.7f, 19.5f, 13.5f)
            curveTo(19.5f, 9.3f, 16.2f, 6f, 12f, 6f)
            moveTo(9.5f, 3f); horizontalLineTo(14.5f)
            moveTo(12f, 13.5f); lineTo(15.5f, 10.5f)
        }
    }

    val Brightness: ImageVector by lazy {
        stroked("Brightness") {
            moveTo(12f, 8f)
            curveTo(9.8f, 8f, 8f, 9.8f, 8f, 12f)
            curveTo(8f, 14.2f, 9.8f, 16f, 12f, 16f)
            curveTo(14.2f, 16f, 16f, 14.2f, 16f, 12f)
            curveTo(16f, 9.8f, 14.2f, 8f, 12f, 8f)
            moveTo(12f, 3f); verticalLineTo(5f)
            moveTo(12f, 19f); verticalLineTo(21f)
            moveTo(3f, 12f); horizontalLineTo(5f)
            moveTo(19f, 12f); horizontalLineTo(21f)
            moveTo(5.6f, 5.6f); lineTo(7.1f, 7.1f)
            moveTo(16.9f, 16.9f); lineTo(18.4f, 18.4f)
            moveTo(18.4f, 5.6f); lineTo(16.9f, 7.1f)
            moveTo(7.1f, 16.9f); lineTo(5.6f, 18.4f)
        }
    }

    val Volume: ImageVector by lazy {
        stroked("Volume") {
            moveTo(4f, 9.5f); horizontalLineTo(8f); lineTo(13f, 5.5f); verticalLineTo(18.5f); lineTo(8f, 14.5f); horizontalLineTo(4f); close()
            moveTo(16.5f, 9f); curveTo(18f, 10.5f, 18f, 13.5f, 16.5f, 15f)
            moveTo(19.2f, 6.5f); curveTo(21.8f, 9.5f, 21.8f, 14.5f, 19.2f, 17.5f)
        }
    }

    val VolumeOff: ImageVector by lazy {
        stroked("VolumeOff") {
            moveTo(4f, 9.5f); horizontalLineTo(8f); lineTo(13f, 5.5f); verticalLineTo(18.5f); lineTo(8f, 14.5f); horizontalLineTo(4f); close()
            moveTo(16.5f, 9.5f); lineTo(21f, 14.5f)
            moveTo(21f, 9.5f); lineTo(16.5f, 14.5f)
        }
    }

    val Rotate: ImageVector by lazy {
        stroked("Rotate") {
            moveTo(4f, 10f); horizontalLineTo(14f); verticalLineTo(20f); horizontalLineTo(4f); close()
            moveTo(15f, 4f); curveTo(18.5f, 4.5f, 20.5f, 7.2f, 20.5f, 10.5f)
            moveTo(18f, 9f); lineTo(20.5f, 11f); lineTo(22f, 8.2f)
        }
    }

    val History: ImageVector by lazy {
        stroked("History") {
            moveTo(4f, 12f)
            curveTo(4f, 16.4f, 7.6f, 20f, 12f, 20f)
            curveTo(16.4f, 20f, 20f, 16.4f, 20f, 12f)
            curveTo(20f, 7.6f, 16.4f, 4f, 12f, 4f)
            curveTo(9f, 4f, 6.4f, 5.6f, 5.1f, 8f)
            moveTo(4f, 4.5f); verticalLineTo(8.5f); horizontalLineTo(8f)
            moveTo(12f, 8f); verticalLineTo(12.5f); lineTo(15f, 14.2f)
        }
    }

    val Bell: ImageVector by lazy {
        stroked("Bell") {
            moveTo(18f, 16f); horizontalLineTo(6f)
            lineTo(7.5f, 13.5f); verticalLineTo(10f)
            curveTo(7.5f, 7.2f, 9.4f, 5f, 12f, 5f)
            curveTo(14.6f, 5f, 16.5f, 7.2f, 16.5f, 10f)
            verticalLineTo(13.5f); close()
            moveTo(10f, 19f); curveTo(10.6f, 20.2f, 13.4f, 20.2f, 14f, 19f)
        }
    }

    val Download: ImageVector by lazy {
        stroked("Download") {
            moveTo(12f, 4f); verticalLineTo(15f)
            moveTo(7.5f, 10.5f); lineTo(12f, 15.2f); lineTo(16.5f, 10.5f)
            moveTo(4f, 19f); horizontalLineTo(20f)
        }
    }

    val Upload: ImageVector by lazy {
        stroked("Upload") {
            moveTo(12f, 15f); verticalLineTo(4f)
            moveTo(7.5f, 8.5f); lineTo(12f, 3.8f); lineTo(16.5f, 8.5f)
            moveTo(4f, 19f); horizontalLineTo(20f)
        }
    }

    val Sparkles: ImageVector by lazy {
        filled("Sparkles") {
            moveTo(12f, 2f); lineTo(14.2f, 8.8f); lineTo(21f, 11f); lineTo(14.2f, 13.2f)
            lineTo(12f, 20f); lineTo(9.8f, 13.2f); lineTo(3f, 11f); lineTo(9.8f, 8.8f); close()
        }
    }

    val ChannelsDrawer: ImageVector by lazy {
        stroked("ChannelsDrawer") {
            moveTo(3f, 5f); horizontalLineTo(21f); verticalLineTo(19f); horizontalLineTo(3f); close()
            moveTo(14f, 5f); verticalLineTo(19f)
            moveTo(16.5f, 9f); horizontalLineTo(19f)
            moveTo(16.5f, 12f); horizontalLineTo(19f)
            moveTo(16.5f, 15f); horizontalLineTo(19f)
        }
    }

    val Speed: ImageVector by lazy {
        stroked("Speed") {
            moveTo(4f, 16f)
            curveTo(4f, 10.8f, 7.6f, 6.5f, 12f, 6.5f)
            curveTo(16.4f, 6.5f, 20f, 10.8f, 20f, 16f)
            moveTo(12f, 15.5f); lineTo(16.5f, 10.5f)
        }
    }

    val Trash: ImageVector by lazy {
        stroked("Trash") {
            moveTo(4f, 7f); horizontalLineTo(20f)
            moveTo(9f, 4f); horizontalLineTo(15f)
            moveTo(6.5f, 7f); lineTo(7.5f, 20f); horizontalLineTo(16.5f); lineTo(17.5f, 7f)
            moveTo(10f, 11f); verticalLineTo(16.5f)
            moveTo(14f, 11f); verticalLineTo(16.5f)
        }
    }

    val MultiView: ImageVector by lazy {
        stroked("MultiView") {
            moveTo(3f, 4f); horizontalLineTo(10.5f); verticalLineTo(10.5f); horizontalLineTo(3f); close()
            moveTo(13.5f, 4f); horizontalLineTo(21f); verticalLineTo(10.5f); horizontalLineTo(13.5f); close()
            moveTo(3f, 13.5f); horizontalLineTo(10.5f); verticalLineTo(20f); horizontalLineTo(3f); close()
            moveTo(13.5f, 13.5f); horizontalLineTo(21f); verticalLineTo(20f); horizontalLineTo(13.5f); close()
        }
    }

    val SplitView: ImageVector by lazy {
        stroked("SplitView") {
            moveTo(3f, 5f); horizontalLineTo(10.5f); verticalLineTo(19f); horizontalLineTo(3f); close()
            moveTo(13.5f, 5f); horizontalLineTo(21f); verticalLineTo(19f); horizontalLineTo(13.5f); close()
        }
    }

    val Cast: ImageVector by lazy {
        stroked("Cast") {
            moveTo(3f, 8f); verticalLineTo(5f); horizontalLineTo(21f); verticalLineTo(19f); horizontalLineTo(14f)
            moveTo(3f, 18.5f); horizontalLineTo(3.2f)
            moveTo(3f, 15f); curveTo(5.8f, 15f, 8f, 17.2f, 8f, 20f)
            moveTo(3f, 11.5f); curveTo(7.7f, 11.5f, 11.5f, 15.3f, 11.5f, 20f)
        }
    }

    val FloatingWindow: ImageVector by lazy {
        stroked("FloatingWindow") {
            moveTo(3f, 5f); horizontalLineTo(21f); verticalLineTo(19f); horizontalLineTo(3f); close()
            moveTo(11f, 11f); horizontalLineTo(18.5f); verticalLineTo(16.5f); horizontalLineTo(11f); close()
            moveTo(6.5f, 8.5f); lineTo(9.5f, 11.5f)
        }
    }

    val Folder: ImageVector by lazy {
        stroked("Folder") {
            moveTo(3f, 6.5f); horizontalLineTo(9.5f); lineTo(11.5f, 8.5f)
            horizontalLineTo(21f); verticalLineTo(18.5f); horizontalLineTo(3f); close()
        }
    }

    val FolderPlus: ImageVector by lazy {
        stroked("FolderPlus") {
            moveTo(3f, 6.5f); horizontalLineTo(9.5f); lineTo(11.5f, 8.5f)
            horizontalLineTo(21f); verticalLineTo(18.5f); horizontalLineTo(3f); close()
            moveTo(12f, 11.5f); verticalLineTo(16f)
            moveTo(9.8f, 13.75f); horizontalLineTo(14.2f)
        }
    }

    val Pin: ImageVector by lazy {
        stroked("Pin") {
            moveTo(8f, 4f); horizontalLineTo(16f); lineTo(14.5f, 10f)
            lineTo(17.5f, 13f); verticalLineTo(14.5f); horizontalLineTo(6.5f)
            verticalLineTo(13f); lineTo(9.5f, 10f); close()
            moveTo(12f, 14.5f); verticalLineTo(20.5f)
        }
    }

    val Radar: ImageVector by lazy {
        stroked("Radar") {
            moveTo(12f, 3.5f)
            curveTo(16.7f, 3.5f, 20.5f, 7.3f, 20.5f, 12f)
            curveTo(20.5f, 16.7f, 16.7f, 20.5f, 12f, 20.5f)
            curveTo(7.3f, 20.5f, 3.5f, 16.7f, 3.5f, 12f)
            curveTo(3.5f, 7.3f, 7.3f, 3.5f, 12f, 3.5f)
            moveTo(12f, 7.5f)
            curveTo(14.5f, 7.5f, 16.5f, 9.5f, 16.5f, 12f)
            moveTo(12f, 12f); lineTo(17.5f, 6.5f)
        }
    }

    val Expand: ImageVector by lazy {
        stroked("Expand") {
            moveTo(4f, 9f); verticalLineTo(4f); horizontalLineTo(9f)
            moveTo(15f, 4f); horizontalLineTo(20f); verticalLineTo(9f)
            moveTo(20f, 15f); verticalLineTo(20f); horizontalLineTo(15f)
            moveTo(9f, 20f); horizontalLineTo(4f); verticalLineTo(15f)
        }
    }

    val Swap: ImageVector by lazy {
        stroked("Swap") {
            moveTo(4f, 8.5f); horizontalLineTo(19f)
            moveTo(15.5f, 5f); lineTo(19.2f, 8.5f); lineTo(15.5f, 12f)
            moveTo(20f, 15.5f); horizontalLineTo(5f)
            moveTo(8.5f, 12f); lineTo(4.8f, 15.5f); lineTo(8.5f, 19f)
        }
    }

    val ShieldCheck: ImageVector by lazy {
        stroked("ShieldCheck") {
            moveTo(12f, 3f); lineTo(19f, 6f); verticalLineTo(11.5f)
            curveTo(19f, 16f, 15.8f, 19.2f, 12f, 21f)
            curveTo(8.2f, 19.2f, 5f, 16f, 5f, 11.5f)
            verticalLineTo(6f); close()
            moveTo(9f, 12.2f); lineTo(11.2f, 14.4f); lineTo(15.4f, 9.8f)
        }
    }

    val Record: ImageVector by lazy {
        stroked("Record") {
            moveTo(12f, 4f)
            curveTo(16.4f, 4f, 20f, 7.6f, 20f, 12f)
            curveTo(20f, 16.4f, 16.4f, 20f, 12f, 20f)
            curveTo(7.6f, 20f, 4f, 16.4f, 4f, 12f)
            curveTo(4f, 7.6f, 7.6f, 4f, 12f, 4f)
            moveTo(12f, 9f)
            curveTo(13.7f, 9f, 15f, 10.3f, 15f, 12f)
            curveTo(15f, 13.7f, 13.7f, 15f, 12f, 15f)
            curveTo(10.3f, 15f, 9f, 13.7f, 9f, 12f)
            curveTo(9f, 10.3f, 10.3f, 9f, 12f, 9f)
        }
    }

    val Radio: ImageVector by lazy {
        stroked("Radio") {
            moveTo(12f, 12f); horizontalLineTo(12.2f)
            moveTo(8.5f, 8.5f); curveTo(6.6f, 10.4f, 6.6f, 13.6f, 8.5f, 15.5f)
            moveTo(15.5f, 8.5f); curveTo(17.4f, 10.4f, 17.4f, 13.6f, 15.5f, 15.5f)
            moveTo(5.5f, 5.5f); curveTo(2f, 9f, 2f, 15f, 5.5f, 18.5f)
            moveTo(18.5f, 5.5f); curveTo(22f, 9f, 22f, 15f, 18.5f, 18.5f)
        }
    }

    val Equalizer: ImageVector by lazy {
        stroked("Equalizer") {
            moveTo(5f, 19f); verticalLineTo(11f)
            moveTo(9.5f, 19f); verticalLineTo(5f)
            moveTo(14.5f, 19f); verticalLineTo(8f)
            moveTo(19f, 19f); verticalLineTo(13f)
        }
    }

    val EyeOff: ImageVector by lazy {
        stroked("EyeOff") {
            moveTo(3f, 3f); lineTo(21f, 21f)
            moveTo(9.9f, 4.4f); curveTo(10.6f, 4.1f, 11.3f, 4f, 12f, 4f)
            curveTo(17f, 4f, 20.5f, 8.2f, 21.5f, 12f)
            curveTo(21f, 13.6f, 20f, 15.2f, 18.6f, 16.5f)
            moveTo(6.2f, 6.6f); curveTo(4.3f, 8.1f, 3f, 10f, 2.5f, 12f)
            curveTo(3.5f, 15.8f, 7f, 20f, 12f, 20f)
            curveTo(13.7f, 20f, 15.3f, 19.5f, 16.6f, 18.6f)
        }
    }

    val ShieldLock: ImageVector by lazy {
        stroked("ShieldLock") {
            moveTo(12f, 3f); lineTo(19f, 6f); verticalLineTo(11.5f)
            curveTo(19f, 16f, 15.8f, 19.2f, 12f, 21f)
            curveTo(8.2f, 19.2f, 5f, 16f, 5f, 11.5f)
            verticalLineTo(6f); close()
            moveTo(9.5f, 11.5f); horizontalLineTo(14.5f); verticalLineTo(15f); horizontalLineTo(9.5f); close()
            moveTo(10.5f, 11.5f); verticalLineTo(10f); curveTo(10.5f, 9f, 13.5f, 9f, 13.5f, 10f); verticalLineTo(11.5f)
        }
    }

    val ChevronUp: ImageVector by lazy {
        stroked("ChevronUp") {
            moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f)
        }
    }

    val ChevronDown: ImageVector by lazy {
        stroked("ChevronDown") {
            moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f)
        }
    }

    val Rewind: ImageVector by lazy {
        stroked("Rewind") {
            moveTo(11f, 7f); lineTo(4f, 12f); lineTo(11f, 17f); close()
            moveTo(20f, 7f); lineTo(13f, 12f); lineTo(20f, 17f); close()
        }
    }

    val Forward: ImageVector by lazy {
        stroked("Forward") {
            moveTo(4f, 7f); lineTo(11f, 12f); lineTo(4f, 17f); close()
            moveTo(13f, 7f); lineTo(20f, 12f); lineTo(13f, 17f); close()
        }
    }

    val Mic: ImageVector by lazy {
        stroked("Mic") {
            moveTo(9f, 6f); curveTo(9f, 4.3f, 10.3f, 3f, 12f, 3f)
            curveTo(13.7f, 3f, 15f, 4.3f, 15f, 6f); verticalLineTo(12f)
            curveTo(15f, 13.7f, 13.7f, 15f, 12f, 15f)
            curveTo(10.3f, 15f, 9f, 13.7f, 9f, 12f); close()
            moveTo(5.5f, 11.5f); curveTo(5.5f, 15.1f, 8.4f, 18f, 12f, 18f)
            curveTo(15.6f, 18f, 18.5f, 15.1f, 18.5f, 11.5f)
            moveTo(12f, 18f); verticalLineTo(21f)
            moveTo(9f, 21f); horizontalLineTo(15f)
        }
    }

    val User: ImageVector by lazy {
        stroked("User") {
            moveTo(12f, 4f); curveTo(14.2f, 4f, 16f, 5.8f, 16f, 8f)
            curveTo(16f, 10.2f, 14.2f, 12f, 12f, 12f)
            curveTo(9.8f, 12f, 8f, 10.2f, 8f, 8f)
            curveTo(8f, 5.8f, 9.8f, 4f, 12f, 4f)
            moveTo(5f, 20f); curveTo(5f, 16.5f, 8.1f, 14.5f, 12f, 14.5f)
            curveTo(15.9f, 14.5f, 19f, 16.5f, 19f, 20f)
        }
    }

    val CloudSync: ImageVector by lazy {
        stroked("CloudSync") {
            moveTo(7f, 17.5f); horizontalLineTo(17.5f)
            curveTo(19.7f, 17.5f, 21.5f, 15.8f, 21.5f, 13.7f)
            curveTo(21.5f, 11.7f, 20f, 10.1f, 18f, 9.9f)
            curveTo(17.4f, 6.8f, 14.7f, 4.5f, 11.5f, 4.5f)
            curveTo(8.1f, 4.5f, 5.3f, 7.1f, 5f, 10.5f)
            curveTo(3.3f, 11f, 2.5f, 12.5f, 2.5f, 14.1f)
            curveTo(2.5f, 16f, 4.5f, 17.5f, 7f, 17.5f)
            moveTo(12f, 9.5f); verticalLineTo(14.5f)
            moveTo(9.8f, 12.2f); lineTo(12f, 14.6f); lineTo(14.2f, 12.2f)
        }
    }

    val Activity: ImageVector by lazy {
        stroked("Activity") {
            moveTo(3f, 12f); horizontalLineTo(7f); lineTo(9.8f, 5.5f)
            lineTo(14.2f, 18.5f); lineTo(17f, 12f); horizontalLineTo(21f)
        }
    }

    val Replay: ImageVector by lazy {
        stroked("Replay") {
            moveTo(4.5f, 12f); curveTo(4.5f, 16.1f, 7.9f, 19.5f, 12f, 19.5f)
            curveTo(16.1f, 19.5f, 19.5f, 16.1f, 19.5f, 12f)
            curveTo(19.5f, 7.9f, 16.1f, 4.5f, 12f, 4.5f)
            curveTo(9.4f, 4.5f, 7.1f, 5.9f, 5.8f, 8f)
            moveTo(5.5f, 4.5f); verticalLineTo(8.5f); horizontalLineTo(9.5f)
        }
    }
}
