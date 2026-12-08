package io.github.fourkings6114.iptv.ui.player

/** Pure lifecycle decisions shared by the Activity and regression tests. */
object PlaybackLifecyclePolicy {
    data class StopDecision(val pause: Boolean, val clearSession: Boolean, val resumeOnStart: Boolean)

    fun onStop(
        finishing: Boolean,
        changingConfiguration: Boolean,
        floatingHandoff: Boolean,
        backgroundAudio: Boolean,
        wantedPlayback: Boolean,
    ): StopDecision {
        val pause = !changingConfiguration && (finishing || !backgroundAudio)
        return StopDecision(
            pause = pause,
            clearSession = finishing && !changingConfiguration && !floatingHandoff,
            resumeOnStart = pause && wantedPlayback && !finishing && !floatingHandoff,
        )
    }

    fun canRecover(started: Boolean, backgroundAudio: Boolean, finishing: Boolean, destroyed: Boolean, floatingHandoff: Boolean): Boolean =
        (started || backgroundAudio) && !finishing && !destroyed && !floatingHandoff
}
