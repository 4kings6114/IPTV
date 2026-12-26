package io.github.fourkings6114.iptv.ui.components

import io.github.fourkings6114.iptv.ui.i18n.groupTitle
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import io.github.fourkings6114.iptv.data.Channel
import io.github.fourkings6114.iptv.data.ChannelHealthRecord
import io.github.fourkings6114.iptv.data.LogoUrlHelper
import io.github.fourkings6114.iptv.data.NowNext
import io.github.fourkings6114.iptv.data.ProbeStatus
import io.github.fourkings6114.iptv.ui.i18n.Formatters
import io.github.fourkings6114.iptv.ui.i18n.tr
import io.github.fourkings6114.iptv.ui.theme.LocalLeanbackDevice
import io.github.fourkings6114.iptv.ui.theme.LocalLightweightUi
import io.github.fourkings6114.iptv.ui.theme.LocalOledPalette
import io.github.fourkings6114.iptv.ui.theme.LocalReducedMotion
import kotlin.math.abs

private val monogramGradients = listOf(
    Color(0xFF0EA5E9) to Color(0xFF3730A3),
    Color(0xFF10B981) to Color(0xFF0F766E),
    Color(0xFFF59E0B) to Color(0xFFB45309),
    Color(0xFFEC4899) to Color(0xFF7E22CE),
    Color(0xFF6366F1) to Color(0xFF1D4ED8),
    Color(0xFFEF4444) to Color(0xFF9F1239),
    Color(0xFF06B6D4) to Color(0xFF1E40AF),
)

private val WHITESPACE_RE = Regex("\\s+")
private val LOGO_LOADED_BG = Brush.linearGradient(
    listOf(Color(0xFF283246), Color(0xFF1B2334))
)

@Composable
fun ChannelLogo(
    name: String,
    logoUrl: String,
    size: Dp = 48.dp,
    cornerRadius: Dp = 12.dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOledPalette.current
    val context = LocalContext.current
    val lightweightUi = LocalLightweightUi.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val logoOversample = if (lightweightUi) 1.15f else 1.5f
    val logoMinPx = if (lightweightUi) 64 else 96
    val logoMaxPx = if (lightweightUi) 192 else 256
    val targetPx = with(LocalDensity.current) {
        (size.toPx() * logoOversample).toInt().coerceIn(logoMinPx, logoMaxPx)
    }
    val grad = remember(name) {
        monogramGradients[abs(name.hashCode()) % monogramGradients.size]
    }
    val initials = remember(name) {
        val parts = name.trim().split(WHITESPACE_RE).filter { it.isNotEmpty() }
        when {
            parts.isEmpty() -> "TV"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
        }
    }

    val cacheEpoch = LogoUrlHelper.cacheEpoch()
    val primaryUrl = remember(logoUrl, targetPx, cacheEpoch) {
        LogoUrlHelper.resolvePreferredLogoUrl(logoUrl, preferredWidthPx = targetPx)
    }
    val secondaryUrl = remember(primaryUrl, logoUrl) {
        if (primaryUrl.isEmpty()) null else LogoUrlHelper.fallbackUrl(primaryUrl, logoUrl)
    }

    // 0 = primary, 1 = secondary fallback, 2 = failed (monogram only)
    var attempt by remember(primaryUrl, cacheEpoch) {
        mutableStateOf(
            when {
                primaryUrl.isEmpty() -> 2
                LogoUrlHelper.isInFailureCooldown(primaryUrl) -> {
                    if (secondaryUrl != null && !LogoUrlHelper.isInFailureCooldown(secondaryUrl)) 1 else 2
                }
                else -> 0
            }
        )
    }
    var loaded by remember(primaryUrl, cacheEpoch) { mutableStateOf(false) }

    val activeUrl = when (attempt) {
        0 -> primaryUrl
        1 -> secondaryUrl.orEmpty()
        else -> ""
    }

    val request = remember(activeUrl, targetPx, cacheEpoch, lightweightUi, context) {
        if (activeUrl.isEmpty()) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(activeUrl)
                .size(targetPx)
                .precision(Precision.INEXACT)
                .crossfade(if (lightweightUi) 0 else 160)
                .build()
        }
    }

    val monogramBrush = remember(grad) {
        Brush.linearGradient(listOf(grad.first.copy(alpha = 0.85f), grad.second.copy(alpha = 0.92f)))
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(if (loaded) LOGO_LOADED_BG else monogramBrush)
            .border(0.75.dp, palette.stroke, shape),
        contentAlignment = Alignment.Center,
    ) {
        // Show crisp monogram immediately while network/disk load is in flight (never a blank square).
        if (!loaded) {
            Text(
                text = initials,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.30f).coerceIn(10f, 18f).sp,
                maxLines = 1,
            )
        }
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = name,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                onError = {
                    loaded = false
                    LogoUrlHelper.markFailed(activeUrl)
                    attempt = if (attempt == 0 && secondaryUrl != null &&
                        !LogoUrlHelper.isInFailureCooldown(secondaryUrl)
                    ) {
                        1
                    } else {
                        2
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding((size.value * 0.11f).dp),
            )
        }
    }
}

@Composable
fun QualityBadge(quality: String, modifier: Modifier = Modifier) {
    if (quality.isBlank()) return
    val (bg, fg) = when (quality.uppercase()) {
        "4K", "UHD" -> Color(0x33FBBF24) to Color(0xFFFDE68A)
        "FHD" -> Color(0x2E38BDF8) to Color(0xFF7DD3FC)
        "HD" -> Color(0x2E10B981) to Color(0xFF6EE7B7)
        else -> Color(0x2494A3B8) to Color(0xFFCBD5E1)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(0.6.dp, fg.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.5.dp, vertical = 1.5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = quality.uppercase(),
            maxLines = 1,
            softWrap = false,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun MirrorBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 1) return
    val palette = LocalOledPalette.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(palette.accentSecondary.copy(alpha = 0.16f))
            .border(0.6.dp, palette.accentSecondary.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 1.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            imageVector = AppIcons.Mirror,
            contentDescription = null,
            tint = palette.accentSecondary,
            modifier = Modifier.size(10.dp),
        )
        Text(
            text = "${count}×",
            style = MaterialTheme.typography.labelSmall,
            color = palette.accentSecondary,
        )
    }
}

private val geoNameFlag = Regex("\\[\\s*geo[- ]?blocked\\s*\\]", RegexOption.IGNORE_CASE)
private val not24x7NameFlag = Regex("\\[\\s*not\\s*24\\s*/?\\s*7\\s*\\]", RegexOption.IGNORE_CASE)

@Composable
fun HonestFlagBadge(label: String) {
    val palette = LocalOledPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(palette.gold.copy(alpha = 0.14f))
            .border(0.6.dp, palette.gold.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.gold,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun CatchupBadge() {
    val palette = LocalOledPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(palette.accentSecondary.copy(alpha = 0.14f))
            .border(0.6.dp, palette.accentSecondary.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text(
            text = tr("بازپخش", "Replay"),
            style = MaterialTheme.typography.labelSmall,
            color = palette.accentSecondary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
fun LivePulseDot(
    color: Color = Color(0xFFEF4444),
    size: Dp = 7.dp,
    animated: Boolean = true,
) {
    val reducedMotion = LocalReducedMotion.current
    if (animated && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "livePulse")
        val anim by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(tween(1_800), RepeatMode.Reverse),
            label = "pulseAlpha",
        )
        // graphicsLayer updates only the render node without invalidating composition/layout.
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer { alpha = anim }
                .clip(CircleShape)
                .background(color)
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(color)
        )
    }
}

@Composable
fun EpgProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 3.dp,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(height)
    Box(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.10f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                .clip(shape)
                .background(Brush.horizontalGradient(listOf(palette.accent, palette.accentSecondary)))
        )
    }
}

/**
 * Adds a high-contrast luminous ring + subtle lift when focused via Android TV / Google TV D-Pad remote.
 * Place before `.clickable` / `.combinedClickable`.
 */
fun Modifier.tvFocusRing(
    shape: Shape = RoundedCornerShape(16.dp),
    scaleOnFocus: Float = 1.02f,
): Modifier = composed {
    val palette = LocalOledPalette.current
    var focused by remember { mutableStateOf(false) }
    this
        .graphicsLayer {
            val s = if (focused) scaleOnFocus else 1f
            scaleX = s
            scaleY = s
        }
        .onFocusChanged { focused = it.isFocused }
        .then(
            if (focused) {
                Modifier.border(2.2.dp, palette.accent, shape)
            } else {
                Modifier
            }
        )
}

/** Avoid per-row focus layers on touch devices while retaining D-pad feedback on Android TV. */
@Composable
fun Modifier.tvFocusRingOnLeanback(
    shape: Shape = RoundedCornerShape(16.dp),
    scaleOnFocus: Float = 1.02f,
): Modifier = if (LocalLeanbackDevice.current) {
    tvFocusRing(shape, scaleOnFocus)
} else {
    this
}

@Composable
fun ChannelHealthBadge(record: ChannelHealthRecord?) {
    if (record == null) return
    val palette = LocalOledPalette.current
    when (record.status) {
        ProbeStatus.GEO_BLOCKED -> {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(palette.gold.copy(alpha = 0.22f))
                    .border(0.6.dp, palette.gold.copy(alpha = 0.7f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "VPN",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.gold,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        ProbeStatus.OFFLINE -> {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(palette.liveRed.copy(alpha = 0.20f))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "OFF",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.rose,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        ProbeStatus.OK -> {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(palette.emerald)
            )
        }
        else -> Unit
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChannelListRow(
    channel: Channel,
    nowNext: NowNext?,
    nowMs: Long,
    isFavorite: Boolean,
    showNumber: Boolean,
    isActive: Boolean = false,
    isPinned: Boolean = false,
    isLocked: Boolean = false,
    displayName: String? = null,
    health: ChannelHealthRecord? = null,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(16.dp)
    val liveProg = nowNext?.now
    val shownName = displayName?.takeIf { it.isNotBlank() } ?: channel.cleanName

    Row(
        modifier = modifier
            .fillMaxWidth()
            .tvFocusRing(shape)
            .clip(shape)
            .background(if (isActive) palette.accent.copy(alpha = 0.14f) else palette.card)
            .border(
                width = if (isActive) 1.1.dp else 0.75.dp,
                color = if (isActive) palette.accent.copy(alpha = 0.55f) else palette.stroke,
                shape = shape,
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showNumber && channel.number != null) {
            Text(
                text = channel.number.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (isActive) palette.accent else palette.textMuted,
                modifier = Modifier.width(36.dp),
                maxLines = 1,
            )
        }
        ChannelLogo(name = shownName, logoUrl = channel.logoUrl, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = shownName,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isLocked) {
                    Icon(AppIcons.ShieldLock, null, tint = palette.gold, modifier = Modifier.size(13.dp))
                }
                ChannelHealthBadge(health)
                QualityBadge(channel.quality)
                MirrorBadge(channel.mirrorCount)
                if (channel.hasCatchup) CatchupBadge()
                if (geoNameFlag.containsMatchIn(channel.name)) {
                    HonestFlagBadge(tr("جغرافیایی", "Geo"))
                }
                if (not24x7NameFlag.containsMatchIn(channel.name)) {
                    HonestFlagBadge(tr("۲۴/۷ نیست", "Not 24/7"))
                }
            }
            Spacer(Modifier.height(3.dp))
            if (liveProg != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LivePulseDot(color = palette.accent, size = 6.dp, animated = false)
                    Text(
                        text = liveProg.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = Formatters.formatClock(liveProg.stopMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                    )
                }
                Spacer(Modifier.height(5.dp))
                EpgProgressBar(progress = liveProg.progress(nowMs), modifier = Modifier.fillMaxWidth())
            } else {
                Text(
                    text = buildString {
                        append(groupTitle(channel.group))
                        if (channel.country.isNotBlank()) {
                            append(" · ")
                            append(channel.country.uppercase())
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        if (isPinned) {
            Icon(AppIcons.Pin, null, tint = palette.gold, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(2.dp))
        }
        IconButton(onClick = onToggleFavorite, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = null,
                tint = if (isFavorite) palette.rose else palette.textMuted,
                modifier = Modifier.size(19.dp),
            )
        }
        if (onLongClick != null) {
            IconButton(onClick = onLongClick, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.MoreVert, null, tint = palette.textMuted, modifier = Modifier.size(17.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChannelCompactRow(
    channel: Channel,
    nowNext: NowNext?,
    isFavorite: Boolean,
    showNumber: Boolean,
    isPinned: Boolean = false,
    isLocked: Boolean = false,
    displayName: String? = null,
    health: ChannelHealthRecord? = null,
    isActive: Boolean = false,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(12.dp)
    val shownName = displayName?.takeIf { it.isNotBlank() } ?: channel.cleanName
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRingOnLeanback(shape, scaleOnFocus = 1.015f)
            .clip(shape)
            .background(if (isActive) palette.accent.copy(alpha = 0.13f) else palette.card)
            .border(
                if (isActive) 1.1.dp else 0.6.dp,
                if (isActive) palette.accent.copy(alpha = 0.55f) else palette.stroke,
                shape,
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showNumber && channel.number != null) {
            Text(
                text = channel.number.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted,
                modifier = Modifier.width(34.dp),
            )
        }
        ChannelLogo(name = shownName, logoUrl = channel.logoUrl, size = 32.dp, cornerRadius = 8.dp)
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = shownName,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (channel.hasCatchup) CatchupBadge()
            }
            nowNext?.now?.let { p ->
                Text(
                    text = p.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isLocked) {
            Icon(AppIcons.ShieldLock, null, tint = palette.gold, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(3.dp))
        }
        ChannelHealthBadge(health)
        Spacer(Modifier.width(3.dp))
        QualityBadge(channel.quality)
        Spacer(Modifier.width(4.dp))
        MirrorBadge(channel.mirrorCount)
        IconButton(onClick = onToggleFavorite, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = null,
                tint = if (isFavorite) palette.rose else palette.textMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChannelGridCard(
    channel: Channel,
    nowNext: NowNext?,
    nowMs: Long,
    isFavorite: Boolean,
    showNumber: Boolean,
    isPinned: Boolean = false,
    isLocked: Boolean = false,
    displayName: String? = null,
    health: ChannelHealthRecord? = null,
    isActive: Boolean = false,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalOledPalette.current
    val shape = RoundedCornerShape(18.dp)
    val live = nowNext?.now
    val shownName = displayName?.takeIf { it.isNotBlank() } ?: channel.cleanName

    Column(
        modifier = modifier
            .fillMaxWidth()
            .tvFocusRingOnLeanback(shape, scaleOnFocus = 1.03f)
            .clip(shape)
            .background(if (isActive) palette.accent.copy(alpha = 0.13f) else palette.card)
            .border(
                if (isActive) 1.1.dp else 0.75.dp,
                when {
                    isActive -> palette.accent.copy(alpha = 0.55f)
                    isPinned -> palette.gold.copy(alpha = 0.45f)
                    else -> palette.stroke
                },
                shape,
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(11.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.45f)
                .clip(RoundedCornerShape(13.dp))
                .background(
                    Brush.verticalGradient(listOf(Color(0xFF172034), Color(0xFF0C101B)))
                ),
            contentAlignment = Alignment.Center,
        ) {
            ChannelLogo(name = shownName, logoUrl = channel.logoUrl, size = 56.dp, cornerRadius = 14.dp)
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                QualityBadge(channel.quality)
                MirrorBadge(channel.mirrorCount)
                if (channel.hasCatchup) CatchupBadge()
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(onClick = onToggleFavorite),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = null,
                    tint = if (isFavorite) palette.rose else Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.size(15.dp),
                )
            }
            if (showNumber && channel.number != null) {
                Text(
                    text = "#${channel.number}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.75f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color.Black.copy(alpha = 0.52f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Spacer(Modifier.height(9.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = shownName,
                style = MaterialTheme.typography.titleSmall,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (isLocked) Icon(AppIcons.ShieldLock, null, tint = palette.gold, modifier = Modifier.size(12.dp))
            ChannelHealthBadge(health)
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = live?.title ?: groupTitle(channel.group),
            style = MaterialTheme.typography.bodySmall,
            color = if (live != null) palette.textSecondary else palette.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        if (live != null) {
            EpgProgressBar(progress = live.progress(nowMs), modifier = Modifier.fillMaxWidth())
        } else {
            Spacer(Modifier.height(3.dp))
        }
    }
}

@Composable
fun MiniPlayerBar(
    channel: Channel,
    nowNext: NowNext?,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
) {
    val palette = LocalOledPalette.current
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    listOf(Color(0xF2090D16), Color(0xF20F1624))
                )
            )
            .border(0.9.dp, palette.accent.copy(alpha = 0.45f), shape)
            .clickable(onClick = onResume)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogo(name = channel.cleanName, logoUrl = channel.logoUrl, size = 38.dp, cornerRadius = 10.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LivePulseDot()
                Text(
                    text = channel.cleanName,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = nowNext?.now?.title ?: tr("در حال پخش · برای بازگشت لمس کنید", "Playing · Tap to return"),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(palette.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = tr("ادامه پخش", "Resume"),
                tint = onAccent,
                modifier = Modifier.size(20.dp),
            )
        }
        if (onDismiss != null) {
            Spacer(Modifier.width(4.dp))
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = tr("بستن نوار پخش", "Dismiss mini player"),
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
