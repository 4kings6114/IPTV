package io.github.fourkings6114.iptv.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Confirms the pinned LibVLC 3 API is packaged in CI debug APKs; native ABI files are checked separately. */
@RunWith(AndroidJUnit4::class)
class LibVlcArtifactSmokeTest {
    @Test
    fun requiredLibVlcApiClassesArePackaged() {
        val appClassLoader = InstrumentationRegistry.getInstrumentation().targetContext.classLoader
        val requiredClasses = listOf(
            "org.videolan.libvlc.LibVLC",
            "org.videolan.libvlc.MediaPlayer",
            "org.videolan.libvlc.Media",
            "org.videolan.libvlc.util.VLCVideoLayout",
        )

        for (className in requiredClasses) {
            assertNotNull("Missing LibVLC 3 API class: $className", Class.forName(className, false, appClassLoader))
        }
    }
}
