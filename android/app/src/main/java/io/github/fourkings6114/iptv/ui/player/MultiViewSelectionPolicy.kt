package io.github.fourkings6114.iptv.ui.player

/** Only Android instance state may restore slots. Preferences must never seed a new visit. */
internal object MultiViewSelectionPolicy {
    fun initialKeys(instanceKeys: List<String>?, explicitSeed: String?): List<String> =
        instanceKeys?.take(4) ?: listOfNotNull(explicitSeed?.takeIf { it.isNotBlank() })
}
