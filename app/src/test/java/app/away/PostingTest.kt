package app.away

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostingTest {
    private val tried = mutableListOf<String>()
    private fun ok(name: String): () -> Unit = { tried += name }
    private fun refused(name: String): () -> Unit = { tried += name; throw SecurityException("no permission") }

    @Test fun `stops at the first form that is accepted`() {
        assertTrue(Posting.firstThatWorks(ok("original"), ok("copy")))
        assertEquals(listOf("original"), tried)
    }

    @Test fun `a refused notification falls back to the next form`() {
        assertTrue(Posting.firstThatWorks(refused("original"), refused("copy"), ok("plain")))
        assertEquals(listOf("original", "copy", "plain"), tried)
    }

    @Test fun `reports failure when every form is refused so it stays held`() {
        assertFalse(Posting.firstThatWorks(refused("original"), refused("plain")))
    }
}
