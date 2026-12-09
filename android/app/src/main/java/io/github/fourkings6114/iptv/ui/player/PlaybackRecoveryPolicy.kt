package io.github.fourkings6114.iptv.ui.player

/** Conservative Media3 error-code policy, independent of Activity and Android services. */
object PlaybackRecoveryPolicy {
    fun shouldReconnect(errorCode: Int, httpStatus: Int?, geoBlocked: Boolean): Boolean {
        if (geoBlocked) return false
        if (httpStatus != null && httpStatus > 0) {
            return (errorCode in setOf(2000, 2001, 2002, 2004)) &&
                (httpStatus == 408 || httpStatus == 429 || httpStatus in 500..599)
        }
        // ERROR_CODE_IO_NETWORK_CONNECTION_FAILED / IO_NETWORK_CONNECTION_TIMEOUT.
        // Parser, decoder, DRM, TLS, permissions and unsupported formats fail visibly.
        return errorCode == 2001 || errorCode == 2002
    }
}
