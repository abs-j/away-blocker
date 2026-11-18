package app.away

/**
 * What the Focus switch and its two options show. The switch drives the options: turning Focus on
 * turns both on, off turns both off. Each option can then be changed alone, and Focus follows: it is
 * on while at least one option is, so it can never sit on doing nothing.
 */
data class FocusState(val on: Boolean, val hide: Boolean, val hold: Boolean) {
    companion object {
        /** What the user sees for the stored values. Options only count while Focus is on. */
        fun of(enabled: Boolean, blocks: Boolean, holds: Boolean) =
            FocusState(enabled && (blocks || holds), enabled && blocks, enabled && holds)
    }

    fun withMaster(v: Boolean) = FocusState(v, v, v)
    fun withHide(v: Boolean) = copy(hide = v).settled()
    fun withHold(v: Boolean) = copy(hold = v).settled()
    private fun settled() = copy(on = hide || hold)
}
