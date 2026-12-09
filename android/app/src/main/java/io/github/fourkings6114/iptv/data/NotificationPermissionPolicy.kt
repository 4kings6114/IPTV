package io.github.fourkings6114.iptv.data

/** Runtime notification access is requested only when the user opts into update alerts. */
internal object NotificationPermissionPolicy {
    const val ANDROID_13_API = 33

    fun shouldRequestUpdateNotificationPermission(
        enableRequested: Boolean,
        sdkInt: Int,
        permissionGranted: Boolean,
    ): Boolean = enableRequested && sdkInt >= ANDROID_13_API && !permissionGranted
}
