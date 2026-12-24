package dev.miniapp.harness

/**
 * What a sentence asks for, so that the model gets only the tools for that. With all of them a small model adds what it
 * should change, and has to read every form three times. A sentence can ask for several things. One without any such word,
 * such as "the tent is with Priya", tells something new or something that changed. English so far, like the numbers.
 */
internal enum class Wanted(vararg val verbs: String) {
    FIND("find"), ADD("add", "change"), CHANGE("change"), DELETE("delete");

    companion object {
        private val asking = Regex("""\?|^\W*(what|which|who|whose|when (is|are|was|were|do|does|did|will)|where|why|how|is|are|was|were|do|does|did|has|have|show|tell|find|search|look|count|list)\b|[:,] *(what|which|who|whose|when|where|how|show|tell me|list)\b""", RegexOption.IGNORE_CASE)
        private val polite = Regex("""\b(can|could|will|would) you\b(?! (tell|show|find|look|list|say|see|count))""", RegexOption.IGNORE_CASE)
        private val changing = Regex("""\b(change|set|mark|update|correct|fix|rename|switch|move|tick|cross|make|turn|raise|lower|increase|decrease|replace|edit|adjust|clear|empty)\b""", RegexOption.IGNORE_CASE)

        /**
         * @param apps the names of the apps, whose words ask for nothing.
         * @param before what the person said just before. "And the milk too" wants the same again.
         */
        fun of(said: String, apps: Collection<String>, before: String? = null): Set<Wanted> {
            val plain = apps.filter { it.isNotBlank() }.sortedByDescending { it.length }.fold(said) { text, name -> text.replace(name, " ", ignoreCase = true) }
            val wanted = buildSet {
                if (asking.containsMatchIn(plain) && !polite.containsMatchIn(plain)) add(FIND)
                if (Evidence.asksToDelete(plain)) add(DELETE)
                if (Evidence.adding.containsMatchIn(plain)) add(ADD)
                if (changing.containsMatchIn(plain)) add(CHANGE)
            }
            return wanted.ifEmpty { setOf(ADD) + before?.let { of(it, apps) }.orEmpty() }
        }
    }
}
