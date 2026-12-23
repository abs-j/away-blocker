package app.away

/**
 * The Focus switch and the two things it does. The choices are remembered separately from the switch, so
 * turning Focus on again brings back exactly what you picked. Focus is never on while doing nothing.
 */
data class FocusState(val on: Boolean, val hide: Boolean, val hold: Boolean) {
    companion object {
        fun of(enabled: Boolean, blocks: Boolean, holds: Boolean) = FocusState(enabled && (blocks || holds), blocks, holds)
    }

    /** With neither choice picked, turning Focus on picks both. */
    fun withMaster(v: Boolean) = if (v && !hide && !hold) FocusState(true, true, true) else copy(on = v)
    fun withHide(v: Boolean) = copy(hide = v).settled()
    fun withHold(v: Boolean) = copy(hold = v).settled()
    private fun settled() = copy(on = on && (hide || hold))
}
