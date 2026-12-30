package dev.miniapp.demo

import dev.miniapp.screens.ChatLine
import dev.miniapp.screens.Design
import dev.miniapp.screens.Form
import dev.miniapp.screens.NIGHT
import dev.miniapp.screens.Stand

// What the stand-in for the AI understands and answers. The same words always give the same answer.

internal fun Project.theirs(text: String, does: String? = null) =
    copy(lines = lines + ChatLine(text, false, does = does))

internal fun Project.next(design: Design) =
    if (design == this.design) this else copy(versions = versions + design, at = versions.size)

/** Up to three things to try next. They depend on what is there now. */
internal fun Project.ready(): Project {
    val now = design
    val ideas = listOfNotNull(
        "Put it back".takeIf { step == 2 && at > 0 && lines.size > 2 },
        "Remind me in the evening".takeIf { now.does.isEmpty() },
        "Make them bigger".takeIf { now.scale < 1.1f && Part.THINGS !in kept },
        "Make it calmer".takeIf { now.paint != 4 || now.ownPaint != null },
        "Surprise me",
    )
    return copy(step = 2, answers = emptyList(), ideas = ideas.take(3))
}

internal fun Project.askForm(question: String): Project {
    val own = design.glyph.form
    val forms = listOf(own) + listOf(Form.SHELF, Form.WHEEL, Form.GRID, Form.WAVE, Form.ONE).filter { it != own }.take(
        2,
    )
    return theirs(question).copy(step = 0, answers = forms.map { LOOKS.getValue(it) to design.copy(form = it) })
}

internal fun standAnswers(design: Design) = Stand.entries.map { it.title to design.copy(stand = it, inked = true) }

/** "The second one", or the name under a picture. */
internal fun named(project: Project, text: String): Design? {
    val said = text.lowercase()
    val place = listOf("first one", "second", "third").indexOfFirst { it in said }.takeIf { it >= 0 }
    return (
        project.answers.getOrNull(place ?: -1) ?: project.answers.firstOrNull {
            it.first.lowercase().removePrefix("a ").removePrefix("on a ") in said
        }
        )?.second
}

/** Three different directions, each a real change to what is there. */
internal fun guesses(project: Project): List<Pair<String, Design>> {
    val now = project.design
    val form = listOf(Form.ONE, Form.WHEEL, Form.SHELF).first { it != now.form }
    val things =
        listOf(
            LOOKS.getValue(form) to now.copy(form = form),
            if (now.stand == Stand.FIRST) "By color" to now.copy(stand = Stand.COLOR) else "They come first" to now.copy(
                stand = Stand.FIRST,
            ),
        )
    val ground = "Another background" to now.grounded((now.ground + 1) % 5)
    return (if (Part.THINGS in project.kept) emptyList() else things) + (
        if (Part.GROUND in project.kept) emptyList() else listOf(
            ground,
        )
        )
}

/** Understands a handful of wishes. Parts that should stay as they are never change. */
internal fun wish(project: Project, text: String): Pair<String, Design>? {
    val said = text.lowercase()
    val words = said.split(Regex("[^a-z]+"))
    val now = project.design
    val things = Part.THINGS !in project.kept
    val ground = Part.GROUND !in project.kept
    val behind = project.part?.first == Part.GROUND || "background" in said
    val many = now.glyph.many
    fun has(vararg starts: String) =
        starts.any { start -> if (' ' in start) start in said else words.any { it.startsWith(start) } }
    fun does(fact: String, reply: String) =
        if (fact in now.does) "It already does that." to now else reply to now.copy(does = now.does + fact)
    val form = when {
        has("wheel", "spin") -> Form.WHEEL;
        has("year", "calendar", "grid") -> Form.GRID;
        has("shelf", "shelves") -> Form.SHELF;
        has("wave") -> Form.WAVE;
        has("clock", "circle") -> Form.RING;
        has("one at a time") -> Form.ONE;
        else -> null
    }
    val paint = when {
        has("green") -> 0;
        has("blue", "teal") -> 1;
        has("pink", "purple", "red", "berry") -> 2;
        has("orange", "yellow", "gold") -> 3;
        has("black", "gray", "grey") -> 4;
        else -> null
    }
    return when {
        has("remind", "notif", "alarm") -> if (has("morning")) does(
            "Reminds you at 8:00",
            "I'll remind you every morning, but only if something needs you.",
        ) else does("Reminds you at 19:00", "I'll remind you every evening, but only if something needs you.")
        has("weather", "rain") -> does("Checks the weather first", "It looks at the weather before it tells you.")
        has("streak", "count", "how many") -> does(
            "Counts the days in a row",
            "It counts how many days in a row you kept up.",
        )
        has("surprise") -> "How about this? If you liked it better before, slide back." to now.let {
            if (things) it.copy(form = Form.entries[(it.form.ordinal + 2) % Form.entries.size]).painted(it.paint + 1) else it
        }
            .let { if (ground) it.grounded((it.ground + 2) % 5) else it }
        has("calm", "quiet") -> "Calmer now, with fewer colors." to now.let {
            if (things) it.painted(4) else it
        }.let { if (ground) it.grounded(4) else it }
        behind && !ground || !behind && !things && (
            form != null || paint != null || has(
                "big",
                "small",
                "color",
                "first",
                "top",
            )
            ) -> "You asked me to keep that as it is, so I left it alone." to now
        has("dark", "night") -> if (ground) "It's night in there now." to now.grounded(NIGHT) else "You asked me to keep the background as it is, so I left it alone." to now
        behind && paint != null -> "The background is different now." to now.grounded(paint)
        behind && has("color", "change", "other") -> "The background is different now." to now.grounded(
            (now.ground + 1) % 5,
        )
        paint != null -> "The $many have that color now." to now.painted(paint)
        has("first", "top") -> "The ones that need you come first now." to now.copy(stand = Stand.FIRST)
        has("big", "larger") -> if (now.scale >= 1.4f) "The $many can't get bigger without touching each other." to now else "The $many are bigger now." to now.copy(
            scale = (now.scale + 0.2f).coerceAtMost(1.4f),
        )
        has("small") -> if (now.scale <= 0.6f) "The $many would be hard to tap if they were any smaller." to now else "The $many are smaller now." to now.copy(
            scale = (now.scale - 0.2f).coerceAtLeast(0.6f),
        )
        has("color") -> "Here's another color." to now.painted(now.paint + 1)
        form != null -> "Here they are, ${form.how}." to now.copy(form = form)
        else -> null
    }
}

/** What each layout is called when the person picks one. */
internal val LOOKS = mapOf(
    Form.SHELF to "On a shelf",
    Form.GRID to "A whole year",
    Form.WHEEL to "A wheel",
    Form.RING to "Around a clock",
    Form.WAVE to "In a wave",
    Form.ARC to "Across the sky",
    Form.ONE to "One at a time",
)
fun lookOf(form: Form) = LOOKS.getValue(form)
