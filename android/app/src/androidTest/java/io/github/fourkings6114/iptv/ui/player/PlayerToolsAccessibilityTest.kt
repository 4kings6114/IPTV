package io.github.fourkings6114.iptv.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Run connectedStandardDebugAndroidTest on a device/emulator; compilation alone is not execution. */
@RunWith(AndroidJUnit4::class)
class PlayerToolsAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bottomToolRemainsReachableInShortWindowAtLargeFont() {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.52f)) {
                MaterialTheme {
                    Box(Modifier.fillMaxWidth().height(180.dp)) {
                        PlayerToolsContainer {
                            repeat(16) { index ->
                                Text("ابزار پخش $index", Modifier.testTag("tool-$index"))
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("tool-15").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("tool-0").performScrollTo().assertIsDisplayed()
    }
}
