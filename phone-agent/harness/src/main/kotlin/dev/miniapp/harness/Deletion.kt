package dev.miniapp.harness

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a sentence says about deleting. Code deletes in one step only after a plain order. Anything less gets a question,
 * because "I didn't mean to delete it" and "should I delete it?" have the same words. English so far, like the numbers.
 */
internal object Deletion {
    /** Words for taking something out of an app. What happened to the thing itself, such as "it is gone", isn't one. */
    private val removing = Regex(
        """\b(delet(e|ed|ing)|remov(e|ed|ing)|eras(e|ed|ing)|scrap|discard|cancel|wipe|drop .{1,60}\bfrom|get rid of|(throw|toss) .{0,60}\b(out|away)|""" +
            """(take|taken|cross|strike) .{0,60}\b(off|out))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val keeping = Regex("""\b(don't|do not|never|not) (\w+ )?(delete|remove|erase|scrap|discard|cancel|wipe|clear|drop|get|throw|toss|take|cross|strike)\b""", RegexOption.IGNORE_CASE)

    /** The sentence is about a deletion and doesn't order one. */
    private val talking = Regex(
        """\b(didn['’]?t|did not|shouldn['’]?t|should not|wasn['’]?t|was not|if|whether|why|how (do|can|to|would)|what happens|should (I|we)|did (I|we|you)|have (I|we|you)|remind me)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val polite = Regex("""\b(can|could|will|would) you\b""", RegexOption.IGNORE_CASE)

    private const val START = """(?:^|[.,;:!?]\s*|\b(?:and|so|then|but)\s+)\W*(?:(?:please|ok|okay|hey|now|then|also|just|in|from|for|you can|(?:can|could|will|would) you|I(?:['’]d| would) like (?:you )?to|I want (?:you )?to|let['’]?s|go ahead and)\W+)*"""
    /** These say it alone. "Cancel Netflix" and "take the day off" can be something to note down. */
    private val plainly = Regex(START + """(?:delete|remove|erase|get rid of)\b""", RegexOption.IGNORE_CASE)
    private val ordered = Regex(START + """(?:delete|remove|erase|get rid of|scrap|discard|cancel|wipe|throw|toss|take|cross|strike|drop|trash|bin|forget)\b""", RegexOption.IGNORE_CASE)
    /** "Drop the price to 5" is a change. */
    private val dropping = Regex(START + """(?:drop|trash|bin|forget)(?: about)? (?:the|my|our|it|that|this)\b(?!.*\b(?:to|by|off|at|in|on)\b)""", RegexOption.IGNORE_CASE)

    fun isAsked(said: String) = (removing.containsMatchIn(said) || dropping.containsMatchIn(said)) && !keeping.containsMatchIn(said) &&
        !talking.containsMatchIn(said) && ('?' !in said || polite.containsMatchIn(said))

    /** An order, and not only a word for deleting somewhere in the sentence. */
    fun isOrdered(said: String) = isAsked(said) && ordered.containsMatchIn(said)

    /** Nothing but a deletion can be meant, so no other tool is needed. */
    fun isAll(said: String) = isAsked(said) && plainly.containsMatchIn(said) && part.find(said)?.let { it.groupValues[2].words() - lists }.isNullOrEmpty()

    fun isPlain(said: String) = plainly.containsMatchIn(said)

    private val part = Regex("""\b(?:delete|remove|erase|take|cross|strike|drop|scrap|get rid of)\b(.{1,80}?)\b(?:from|off|out of)\b([^.!?;]*)""", RegexOption.IGNORE_CASE)
    private val lists = setOf("list", "lists", "app", "please")

    /**
     * "Remove Tom from the trail shoe" takes something out of the shoe. "Remove the trail shoe from my things" is about
     * the shoe itself: then its title stands before the "from".
     */
    fun isOfPart(said: String, title: String): Boolean {
        val (what, whole) = part.find(said)?.destructured ?: return false
        val named = title.words()
        fun String.names() = words().any { word -> named.any { it.isSame(word) } }
        return !what.names() && whole.names()
    }

    /** The title holds a word that is only like one that was said: Maria and Mario. */
    fun isOnlyLike(said: String, title: String): Boolean {
        val spoken = said.words()
        return title.words().any { part -> spoken.none { it.isSame(part) } && spoken.any { it.isLike(part) } }
    }

    private fun String.isSame(other: String) = removeSuffix("s") == other.removeSuffix("s")

    private val except = Regex("""\b(?:except(?: for)?|apart from|other than|all but|everything but|but not)\b\s+([^.,;!?]*)""", RegexOption.IGNORE_CASE)
    private val keep = Regex("""\b(?:keep|leave)\b\s+(.*?)(?=\band\b|\bbut\b|[.,;!?]|$)""", RegexOption.IGNORE_CASE)

    /** What the person wants to stay as it is, in "all walks except the lake one", and the sentence without it. */
    fun spared(said: String): Pair<Set<String>, String>? {
        val match = except.find(said) ?: keep.find(said)?.takeIf { isAsked(said) } ?: return null
        val words = match.groupValues[1].words() - MeantItem.commands
        return if (words.isEmpty()) null else words to said.replaceRange(match.range, " ")
    }

    fun JsonObject.isSpared(title: String?, words: Set<String>) =
        (this[title] as? JsonPrimitive)?.content?.words().orEmpty().any { part -> words.any { it.isLike(part) } }
}
