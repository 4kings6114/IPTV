package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.NotificationPermissionPolicy
import org.junit.Assert.*
import org.junit.Test

class NotificationPermissionPolicyTest {
    @Test fun asksOnlyAfterExplicitOptInOnAndroid13WhenNotGranted() {
        assertFalse(NotificationPermissionPolicy.shouldRequestUpdateNotificationPermission(false, 35, false))
        assertFalse(NotificationPermissionPolicy.shouldRequestUpdateNotificationPermission(true, 32, false))
        assertFalse(NotificationPermissionPolicy.shouldRequestUpdateNotificationPermission(true, 33, true))
        assertTrue(NotificationPermissionPolicy.shouldRequestUpdateNotificationPermission(true, 33, false))
    }
}
