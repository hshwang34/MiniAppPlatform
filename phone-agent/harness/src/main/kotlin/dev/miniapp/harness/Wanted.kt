package dev.miniapp.harness

/**
 * What a sentence asks for, so that the model gets only the tools for that. With all of them a small model adds what it
 * should change, and has to read every form three times. A sentence can ask for several things. One without any such word,
 * such as "the tent is with Priya", tells something new or something that changed. English so far, like the numbers.
 */
internal enum class Wanted(vararg val verbs: String) {
    FIND("find"),
    ADD("add", "change"),
    CHANGE("change"),
    DELETE("delete"),
    ;

    companion object {
        private val asking =
            Regex(
                """\?|^\W*(what|which|who|whose|when (is|are|was|were|do|does|did|will)|where|why|how|""" +
                    """is|are|was|were|do|does|did|has|have|show|""" +
                    """tell|find|search|look|count|list|pull up|read me|give me|get (me )?my)\b|""" +
                    """[:,] *(what|which|who|whose|when|where|how|show|tell me|list)\b|""" +
                    """\b(want|like) to (see|know|hear)\b|\blet me (see|know)\b|""" +
                    """\bremind me (what|which|who|when|where|how)\b|\bcheck (if|whether|what|which|who|when|how)\b""",
                RegexOption.IGNORE_CASE,
            )
        private val polite =
            Regex(
                """\b(can|could|will|would) you\b(?! (please )?(tell|show|find|look|list|say|see|count|check|search|pull|read|give|remind|let))""",
                RegexOption.IGNORE_CASE,
            )
        private val changing =
            Regex(
                """\b(change|set|mark|update|correct|fix|rename|switch|move|tick|cross|make|turn|raise|lower|increase|decrease|replace|edit|adjust|clear|empty)\b""",
                RegexOption.IGNORE_CASE,
            )

        /** Here "list" is no request to list something. */
        private val fromList =
            Regex("""\b(from|off|out of) (my|the|our|this|that) (\p{L}+ )?lists?\b""", RegexOption.IGNORE_CASE)

        /**
         * @param apps the names of the apps, whose words ask for nothing.
         * @param before what the person said just before. "And the milk too" wants the same again.
         */
        fun of(said: String, apps: Collection<String>, before: String? = null): Set<Wanted> {
            val plain =
                apps.filter {
                    it.isNotBlank()
                }.sortedByDescending { it.length }.fold(said) { text, name ->
                    text.replace(name, " ", ignoreCase = true)
                }
            val wanted = buildSet {
                if (asking.containsMatchIn(plain) && !polite.containsMatchIn(plain)) add(FIND)
                if (Deletion.isAsked(plain)) {
                    add(DELETE)
                    // "Remove Tom from the party" is a change, and "cancel Netflix" can be something to note down.
                    if (!Deletion.isAll(plain)) add(if (Deletion.isPlain(plain)) CHANGE else ADD)
                }
                if (Evidence.adding.containsMatchIn(plain.replace(fromList, " "))) add(ADD)
                if (changing.containsMatchIn(plain)) add(CHANGE)
            }
            return wanted.ifEmpty { setOf(ADD) + before?.let { of(it, apps) }.orEmpty() }
        }
    }
}
