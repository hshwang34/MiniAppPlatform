package dev.miniapp.demo

import dev.miniapp.screens.Design
import dev.miniapp.screens.Form
import dev.miniapp.screens.Glyph
import dev.miniapp.screens.NIGHT

/** An app that someone shared. All of these people and numbers are made up. */
class Shared(
    val id: String,
    val name: String,
    val tagline: String,
    val maker: String,
    val about: String,
    val asks: List<String>,
    val keeps: String,
    val downloads: Int,
    val remixes: Int,
    val tags: String,
    val design: Design,
    val from: String? = null,
    /** True if the app draws its own picture and [design] is only what a remix starts from. */
    val ownPicture: Boolean = false,
    /** The sentence it was made from. */
    val words: String = "",
)

const val LIFE = "life"
const val ME = "Mina"
const val HERO = "turn"
const val THEME = "a rainy day"
val THEMED = listOf("sound", "tea", "yearsounds", "closet")
/** Starting points that show how different apps can be. */
val STARTERS = listOf(HERO, "plants", "tea", "sound")
val COMBINABLE = listOf(LIFE, "sound", "plants", HERO, "tea", "pets", "closet")
val FILTERS = listOf("All", "Every day", "With friends", "Quiet")

val SHARED = listOf(
    Shared(
        HERO, "Whose Turn", "Fair chores", "Sam", "Spin it to see who does the dishes. It remembers, so it stays fair.",
        listOf(
            "Whose turn is it?",
            "Skip Ben this week",
        ),
        "Names, and whose turn it was.", 8210, 164, "friends", Design(Glyph.PERSON),
        words = "Pick who does the dishes tonight.",
    ),
    Shared(
        "plants", "Thirsty Plants", "Plant care", "Jun", "Shows which plants need water today.",
        listOf(
            "Which plants need water?",
            "I watered the basil",
        ),
        "Your plants, and when you watered them.", 5320, 97, "daily", Design(Glyph.PLANT),
        words = "Tell me which plants need water.",
    ),
    Shared(
        "tea", "Tea Timer", "Perfect brewing", "Priya", "Picks the right time for the tea you made.",
        listOf(
            "Three minutes for green tea",
            "How long for oolong?",
        ),
        "Your teas, and how long each one takes.", 3105, 41, "quiet daily", Design(Glyph.CUP),
        words = "How long does this tea take?",
    ),
    Shared(
        LIFE, "Life in Pixels", "Life tracking", "Ola", "Your year as one picture. A color for every day.",
        listOf(
            "How was my week?",
            "Today was good",
        ),
        "One mood and one short note for each day.", 12480, 210, "daily quiet", Design(Glyph.DAY), ownPicture = true,
    ),
    Shared(
        "pets", "Hungry Pets", "Pet care", ME, "Everyone at home sees who has been fed.",
        listOf(
            "Did Miso eat?",
            "I fed Pepper",
        ),
        "Your pets, and when they ate.", 1204, 38, "daily friends", Design(Glyph.PET), "plants",
    ),
    Shared(
        "yearsounds", "A Sound a Day", "A year in sounds", "Tomas", "One sound for every day of the year.",
        listOf(
            "Play last Tuesday",
            "Save this sound",
        ),
        "One recording for each day.", 2270, 52, "quiet", Design(Glyph.BAR, Form.GRID, paint = 2), "sound",
        words = "Keep one sound from every day.",
    ),
    Shared(
        "sound", "Sound Diary", "Sounds of your days", "Ola", "Short sounds from your days, kept in order.",
        listOf(
            "Play the rain from Tuesday",
            "How many sounds this month?",
        ),
        "Your recordings, with a name and a date.", 6940, 88, "quiet daily", Design(Glyph.BAR), ownPicture = true,
    ),
    Shared(
        "teashelf", "Tea Shelf", "Pantry tracking", "Jun", "See what's left in the cupboard.",
        listOf(
            "Am I out of mint?",
            "I finished the oolong",
        ),
        "Your teas, and what's left of them.", 890, 6, "quiet", Design(Glyph.CUP, Form.SHELF, paint = 3, ground = 3),
        "tea", words = "Which teas are running low?",
    ),
    Shared(
        "closet", "Closet", "What to wear", "Lena", "Knows your clothes and the weather, and suggests what to wear.",
        listOf(
            "What should I wear today?",
            "When did I last wear the gray coat?",
        ),
        "Your clothes, and the days you wore them.", 7450, 73, "daily", Design(Glyph.SHIRT), ownPicture = true,
    ),
    Shared(
        "where", "Where Next", "Weekend plans", "Lena", "Can't decide where to go? Spin for a place on your list.",
        listOf(
            "Pick somewhere close",
            "Add the botanical garden",
        ),
        "The places on your list.", 1630, 19, "friends", Design(Glyph.DOOR, Form.WHEEL, paint = 4, ground = 2), HERO,
        words = "Choose where we go this weekend.",
    ),
    Shared(
        "quest", "Side Quest", "Small adventures", "Tomas", "One small thing to find on your way, every day.",
        listOf(
            "Give me an easier one",
            "What did I find last week?",
        ),
        "Your quests, and what you found.", 4410, 60, "daily friends", Design(Glyph.DOOR), ownPicture = true,
    ),
    Shared(
        "days", "Days Until", "Countdowns", "Priya", "Counts down to what you're looking forward to.",
        listOf(
            "How long until Lisbon?",
            "Add Theo's birthday",
        ),
        "Names and dates.", 3890, 24, "daily", Design(Glyph.DAY, Form.RING, paint = 3, ground = 3), ownPicture = true,
    ),
    Shared(
        "glasses", "Eight Glasses", "Water tracking", "Kenji", "Fills up while you drink.",
        listOf(
            "How many are left?",
        ),
        "How much you drank today.", 2980, 33, "daily", Design(Glyph.DROP), words = "Count my glasses of water.",
    ),
    Shared(
        "nights", "Moon Nights", "Sleep tracking", "Lucia",
        "Every night as a moon. The better you slept, the fuller it is.",
        listOf(
            "How did I sleep this week?",
        ),
        "One moon for each night.", 3420, 47, "daily quiet", Design(Glyph.MOON, Form.GRID),
        words = "Draw how I slept as little moons.",
    ),
    Shared(
        "wins", "Small Wins", "Everyday wins", "Teo", "A star for every small thing that went well.",
        listOf(
            "What went well today?",
        ),
        "Your wins, in your own words.", 1870, 29, "daily", Design(Glyph.STAR),
        words = "Give me a star for every small win.",
    ),
    Shared(
        "reading", "Reading Pile", "Reading progress", "Hana", "The books you still want to read, on one shelf.",
        listOf(
            "What should I read next?",
        ),
        "Your books, and which ones you finished.", 2650, 31, "quiet", Design(Glyph.BOOK),
        words = "Show the books I still want to read.",
    ),
    Shared(
        "songs", "Songs We Like", "Shared music", "Priya", "One song from each friend, every week.",
        listOf(
            "Whose song is this?",
        ),
        "The songs, and who added them.", 1420, 18, "friends", Design(Glyph.NOTE, paint = 2, ground = 2),
        words = "A song from each of us, every week.",
    ),
    Shared(
        "calls", "Call Home", "Staying in touch", "Bea", "Shows who you haven't called in a while.",
        listOf(
            "Who should I call?",
        ),
        "Names, and when you last talked.", 2110, 22, "friends",
        Design(Glyph.PERSON, Form.SHELF, paint = 2, ground = 2), words = "Who haven't I called in a while?",
    ),
    Shared(
        "cats", "Cat Moods", "Just for fun", "Sanne", "Spin to guess the cat's mood. It is often right.",
        listOf(
            "What mood is the cat in?",
        ),
        "Every guess so far.", 5230, 81, "quiet", Design(Glyph.PET, Form.WHEEL, paint = 2, ground = 4),
        words = "Which mood is the cat in?",
    ),
    Shared(
        "herbs", "Herb Wheel", "Balcony garden", "Marco", "What you can pick from the balcony this month.",
        listOf(
            "What can I pick now?",
        ),
        "Your herbs, and their months.", 760, 9, "quiet", Design(Glyph.PLANT, Form.RING, ground = 3),
        words = "What can I pick this month?",
    ),
    Shared(
        "movies", "Movie Night", "Picking together", "Wren", "Chooses a movie that none of you has seen.",
        listOf(
            "Pick something short",
        ),
        "Your list, and who has seen what.", 4080, 55, "friends",
        Design(
            Glyph.STAR,
            Form.WHEEL,
            paint = 3,
            ground = NIGHT,
        ),
        words = "Choose a movie none of us has seen.",
    ),
    Shared(
        "coffee", "Coffee Count", "Caffeine tracking", "Anouk", "Counts your coffees, and never judges.",
        listOf(
            "How many so far?",
        ),
        "When you had each one.", 1990, 14, "daily", Design(Glyph.COFFEE, Form.SHELF, paint = 3, ground = 4),
        words = "How many coffees was that?",
    ),
    Shared(
        "gooddays", "Good Days", "Mood tracking", "Tomas", "Give every day a color and see your month.",
        listOf(
            "How was last week?",
        ),
        "One color for each day.", 3340, 36, "daily", Design(Glyph.DAY), words = "Give every day of the month a color.",
    ),
    Shared(
        "rain", "Rain Watch", "Weather diary", "Jonas", "Did it rain on the garden? Look back at the whole month.",
        listOf(
            "When did it last rain?",
        ),
        "Rain, day by day.", 640, 5, "quiet", Design(Glyph.DROP, Form.WAVE, paint = 1, ground = 4),
        words = "Did it rain on my garden?",
    ),
)

/** Works out what an idea is about, or null if none of the samples fits. */
fun glyphFor(idea: String): Glyph? {
    val words = idea.lowercase().split(Regex("[^a-z]+"))
    return Glyph.entries.firstOrNull { glyph -> glyph.words.split(' ').any { key -> words.any { it.startsWith(key) } } }
}

/** The apps in the moving gallery, with how tall each picture is for a width of 1. The columns fill from left to right. */
val WALL = listOf(
    "plants" to 1.2f, "gooddays" to 0.95f, "yearsounds" to 0.95f, "calls" to 1.25f, "glasses" to 1.05f,
    "cats" to 1.1f, "nights" to 0.95f, HERO to 1.1f, "coffee" to 1.2f,
    "wins" to 0.95f, "reading" to 1.25f, "herbs" to 1.1f, "songs" to 0.95f, "where" to 1.1f, "teashelf" to 1.2f,
    "movies" to 1.1f, "tea" to 1.05f, "rain" to 0.95f,
)

/** What a new person might miss. None of the shared apps does it. */
class Idea(val text: String, val name: String? = null, val glyph: Glyph? = null)
val IDEAS = listOf(
    Idea("Who walked the dog today", "Dog Walks", Glyph.PERSON),
    Idea("Which books I lent out", "Lent Out", Glyph.BOOK),
    Idea("How often I play guitar", "Guitar Days", Glyph.NOTE),
)
