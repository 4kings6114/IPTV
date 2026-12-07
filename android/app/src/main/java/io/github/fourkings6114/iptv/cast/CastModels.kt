package io.github.fourkings6114.iptv.cast

enum class CastProtocol { CHROMECAST, DLNA }

data class CastDeviceItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val protocol: CastProtocol,
)

data class CastUiState(
    val scanning: Boolean = false,
    val googleCastAvailable: Boolean = false,
    val devices: List<CastDeviceItem> = emptyList(),
    val connectedDevice: CastDeviceItem? = null,
    val activeTitle: String? = null,
    val isPlaying: Boolean = false,
    val statusFa: String? = null,
    val statusEn: String? = null,
)
