package app.away

/** Showing a notification in the best form Android accepts. */
object Posting {
    /** Runs [attempts] in order until one does not throw. False if every one failed. */
    fun firstThatWorks(vararg attempts: () -> Unit): Boolean =
        attempts.any { attempt ->
            try {
                attempt()
                true
            } catch (_: Exception) {
                false
            }
        }
}
