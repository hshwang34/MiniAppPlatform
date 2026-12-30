package dev.miniapp.platform.ui.you

import dev.miniapp.screens.Day
import dev.miniapp.screens.MadeHere
import dev.miniapp.screens.Measure
import dev.miniapp.screens.News
import dev.miniapp.screens.NewsKind
import dev.miniapp.screens.Person
import dev.miniapp.screens.ProfileState
import dev.miniapp.screens.Review
import dev.miniapp.screens.Social
import dev.miniapp.screens.Work
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/*
 * Made-up people and numbers, to see You as it will be once apps can be shared. Only a test build shows them.
 * They go when the real ones come.
 */

/** Who You belongs to until the person types a name. */
internal const val EXAMPLE_NAME = "Sam Sample"

private val MIA = Person("Mia", 7)
private val LEO = Person("Leo", 14)
private val ANA = Person("Ana", 27)
private val KAI = Person("Kai", 52)

/** The same app always has the same numbers. The three at the top are the sums of what stands below the apps. */
internal fun ProfileState.withExamples(today: LocalDate = LocalDate.now()): ProfileState {
    // Someone without an app has nothing that others could star.
    if (apps.isEmpty()) return this
    val shown = apps.map { app ->
        val seed = app.name.fold(17) { sum, letter -> (sum * 31 + letter.code) and 0xFFFF }
        val downloads = 40 + seed % 460
        val stars = downloads * (15 + seed % 20) / 100
        app.copy(
            stars = stars,
            downloads = downloads,
            measures = listOf(lately("downloads", downloads, seed), lately("stars", stars, seed + 5)),
        )
    }
    fun app(at: Int): MadeHere = shown[at % shown.size]
    return copy(
        apps = shown,
        social = Social(
            downloads = shown.sumOf { it.downloads!! },
            stars = shown.sumOf { it.stars!! },
            followers = 214,
            known = listOf(MIA, LEO, KAI),
            news = listOf(
                News(MIA, NewsKind.STAR, app(0).id, "starred ${app(0).name}", "2 min"),
                News(ANA, NewsKind.FOLLOW, null, "follows you", "1 h"),
                News(LEO, NewsKind.REMIX, app(1).id, "remixed ${app(1).name}", "3 h"),
            ),
            measures = listOf(together(shown, 0), together(shown, 1), lately("followers", 214, 3)),
            days = days(shown, today),
            reviews = listOf(
                review(KAI, app(2), 5, "Part of my morning now.", "5 h"),
                review(MIA, app(0), 5, "So simple. I sent it to my sister.", "1 day"),
                review(LEO, app(1), 4, "Love it. A bigger button would be nice.", "3 days"),
            ),
        ),
    )
}

private fun review(by: Person, app: MadeHere, stars: Int, words: String, ago: String) =
    Review(by, app.id, app.name, stars, words, ago)

/** The same each time, and fuller towards today, as for someone who has just found out that they can. */
private fun days(apps: List<MadeHere>, today: LocalDate): List<Day> {
    val random = Random(7)
    val said = DateTimeFormatter.ofPattern("EEE d MMM")
    // Each app is made on one day, and changed on others after it.
    val made = mutableListOf<MadeHere>()
    return List(DAYS) { day ->
        val much = if (day == DAYS - 1 || random.nextInt(100) < 20 + day * 45 / DAYS) 1 + random.nextInt(3) else 0
        val work = mutableListOf<Work>()
        if (much > 0) {
            val new = apps.getOrNull(made.size).takeIf { made.isEmpty() || day >= made.size * (DAYS - 10) / apps.size }
            for (app in made.shuffled(random).take(if (new == null) much else much - 1)) work += Work(
                app.id,
                "Changed ${app.name}",
            )
            if (new != null) {
                made += new
                work.add(0, Work(new.id, "Made ${new.name}"))
            }
        }
        Day(today.minusDays(DAYS - 1L - day).format(said), work)
    }
}

/** Eighteen weeks. */
private const val DAYS = 126
private const val LATELY = 14

/** About half of all came in the last two weeks, more towards today. */
private fun lately(what: String, all: Int, seed: Int): Measure {
    val parts = List(LATELY) { 4 + it + (seed * (it + 3)) % 11 }
    return Measure(what, all, parts.map { all * it / (parts.sum() * 2) }, "Two weeks")
}

private fun together(apps: List<MadeHere>, at: Int): Measure {
    val all = apps.map { it.measures[at] }
    return Measure(
        all.first().title,
        all.sumOf { it.total },
        List(LATELY) { day -> all.sumOf { it.week[day] } },
        "Two weeks",
    )
}
