package app.away

import kotlin.random.Random

/** One challenge: tap the tiles whose labels match [answer], in order. Pure, so it can be unit tested. */
class Puzzle private constructor(
    val kind: Kind,
    val title: String,
    val prompt: String,
    val columns: Int,
    val tiles: List<String>,
    val answer: List<String>,
) {
    enum class Kind { MATH, MEMORY, ORDER, SERIES, WORD }

    var at = 0
        private set
    val solved get() = at == answer.size

    /** False means a wrong tap, which should be answered with a new puzzle. */
    fun tap(label: String): Boolean {
        if (solved || answer[at] != label) return false
        at++
        return true
    }

    /** What has been entered so far. Only shows the answer where that gives nothing away. */
    fun progress(): String = answer.indices.joinToString(" ") {
        when {
            it >= at -> "○"
            kind == Kind.MEMORY || kind == Kind.ORDER -> "●"
            else -> answer[it]
        }
    }

    companion object {
        private val WORDS = listOf("PRESENT", "FOCUS", "BREATHE", "OUTSIDE", "PATIENT", "CHOICE", "MOMENT", "LISTEN", "STRETCH", "AWAKE")
        private val DIGITS = "1234567890".map { it.toString() }

        /** A puzzle of a different kind from the [previous] one. */
        fun next(r: Random, previous: Kind?): Puzzle = make(r, (Kind.entries - listOfNotNull(previous).toSet()).random(r))

        fun make(r: Random, kind: Kind): Puzzle = when (kind) {
            Kind.MATH -> {
                val a = r.nextInt(12, 30); val b = r.nextInt(3, 10); val c = r.nextInt(11, 50)
                Puzzle(kind, "Do the math", "$a × $b + $c", 5, DIGITS, digits(a * b + c))
            }
            Kind.SERIES -> {
                val step = r.nextInt(2, 8); val grow = r.nextInt(1, 5)
                var v = r.nextInt(2, 10)
                val shown = (0 until 4).map { i -> v.also { v += step + grow * i } }
                Puzzle(kind, "What comes next?", shown.joinToString(", ") + ", ?", 5, DIGITS, digits(v))
            }
            Kind.ORDER -> {
                val sorted = (10..99).shuffled(r).take(9).sorted()
                val down = r.nextBoolean()
                Puzzle(
                    kind, "Put them in order", if (down) "Tap highest to lowest" else "Tap lowest to highest", 3,
                    sorted.shuffled(r).map { "$it" }, (if (down) sorted.reversed() else sorted).map { "$it" },
                )
            }
            Kind.WORD -> {
                val word = WORDS.random(r)
                val letters = word.toSet()
                val extra = (('A'..'Z') - letters).shuffled(r).take(10 - letters.size)
                Puzzle(kind, "Spell it backwards", word, 5, (letters + extra).shuffled(r).map { "$it" }, word.reversed().map { "$it" })
            }
            Kind.MEMORY -> {
                val answer = ArrayList<Int>()
                while (answer.size < 5) (1..9).random(r).let { if (it != answer.lastOrNull()) answer += it }
                Puzzle(kind, "Remember the pattern", "Watch, then repeat", 3, (1..9).map { "$it" }, answer.map { "$it" })
            }
        }

        private fun digits(n: Int) = n.toString().map { it.toString() }
    }
}
