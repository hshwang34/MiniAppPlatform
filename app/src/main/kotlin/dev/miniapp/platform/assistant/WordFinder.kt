package dev.miniapp.platform.assistant

import dev.miniapp.harness.AgentTool
import dev.miniapp.harness.GatewayTools
import dev.miniapp.harness.ToolFinder
import dev.miniapp.harness.Turn

/**
 * Stands in until the search by meaning runs on the phone. First come the tools that share the most words with what
 * was said, and the app's name counts most. It doesn't know that "jog" is about a run.
 */
class WordFinder(private val tools: GatewayTools) : ToolFinder {
    override suspend fun find(said: String, before: List<Turn>): List<AgentTool> {
        val now = said.words()
        // "Make that three" says nothing about the app, so the sentence before counts a little.
        val earlier = (before.lastOrNull { it is Turn.Person } as? Turn.Person)?.said.orEmpty().words()
        fun score(tool: AgentTool): Int {
            val name = tool.appName.words()
            val about = (tool.name.substringAfter('/') + " " + tool.description + " " + tool.inputs["properties"]).words()
            return 10 * now.count { it in name } + 2 * now.count { it in about } + earlier.count { it in name || it in about }
        }
        return tools.listed(tools.all().sortedByDescending(::score).map { it.name })
    }

    /** Without the "s" of a plural. Short words are in every description. */
    private fun String.words() = WORD.findAll(lowercase()).map { it.value.removeSuffix("s") }.filter { it.length > 2 }.toSet()

    private companion object {
        val WORD = Regex("""[\p{L}\p{N}]+""")
    }
}
