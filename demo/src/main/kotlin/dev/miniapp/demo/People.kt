package dev.miniapp.demo

/** An app that someone shared. All of these people and numbers are made up. */
class Shared(
    val id: String, val name: String, val maker: String, val about: String, val asks: List<String>, val keeps: String,
    val downloads: Int, val remixes: Int, val tags: String, val design: Design, val from: String? = null,
    /** True if the app draws its own picture and [design] is only what a remix starts from. */
    val ownPicture: Boolean = false,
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
    Shared(HERO, "Whose Turn", "Sam", "Spin it to see who does the dishes. It remembers, so it stays fair.", listOf("Whose turn is it?", "Skip Ben this week"), "Names, and whose turn it was.", 8210, 164, "friends", Design(Glyph.PERSON)),
    Shared("plants", "Thirsty Plants", "Jun", "Shows which plants need water today.", listOf("Which plants need water?", "I watered the basil"), "Your plants, and when you watered them.", 5320, 97, "daily", Design(Glyph.PLANT)),
    Shared("tea", "Tea Timer", "Priya", "Picks the right time for the tea you made.", listOf("Three minutes for green tea", "How long for oolong?"), "Your teas, and how long each one takes.", 3105, 41, "quiet daily", Design(Glyph.CUP)),
    Shared(LIFE, "Life in Pixels", "Ola", "Your year as one picture. A color for every day.", listOf("How was my week?", "Today was good"), "One mood and one short note for each day.", 12480, 210, "daily quiet", Design(Glyph.DAY), ownPicture = true),
    Shared("pets", "Hungry Pets", ME, "Everyone at home sees who has been fed.", listOf("Did Miso eat?", "I fed Pepper"), "Your pets, and when they ate.", 1204, 38, "daily friends", Design(Glyph.PET), "plants"),
    Shared("yearsounds", "A Sound a Day", "Tomas", "One sound for every day of the year.", listOf("Play last Tuesday", "Save this sound"), "One recording for each day.", 2270, 52, "quiet", Design(Glyph.BAR, Form.GRID, paint = 2), "sound"),
    Shared("sound", "Sound Diary", "Ola", "Short sounds from your days, kept in order.", listOf("Play the rain from Tuesday", "How many sounds this month?"), "Your recordings, with a name and a date.", 6940, 88, "quiet daily", Design(Glyph.BAR), ownPicture = true),
    Shared("teashelf", "Tea Shelf", "Jun", "See what's left in the cupboard.", listOf("Am I out of mint?", "I finished the oolong"), "Your teas, and what's left of them.", 890, 6, "quiet", Design(Glyph.CUP, Form.SHELF, paint = 3, ground = 3), "tea"),
    Shared("closet", "Closet", "Lena", "Knows your clothes and the weather, and suggests what to wear.", listOf("What should I wear today?", "When did I last wear the gray coat?"), "Your clothes, and the days you wore them.", 7450, 73, "daily", Design(Glyph.SHIRT), ownPicture = true),
    Shared("where", "Where Next", "Lena", "Can't decide where to go? Spin for a place on your list.", listOf("Pick somewhere close", "Add the botanical garden"), "The places on your list.", 1630, 19, "friends", Design(Glyph.DOOR, Form.WHEEL, paint = 4, ground = 2), HERO),
    Shared("quest", "Side Quest", "Tomas", "One small thing to find on your way, every day.", listOf("Give me an easier one", "What did I find last week?"), "Your quests, and what you found.", 4410, 60, "daily friends", Design(Glyph.DOOR), ownPicture = true),
    Shared("days", "Days Until", "Priya", "Counts down to what you're looking forward to.", listOf("How long until Lisbon?", "Add Theo's birthday"), "Names and dates.", 3890, 24, "daily", Design(Glyph.DAY, Form.RING, paint = 3, ground = 3), ownPicture = true),
)

/** Works out what an idea is about, or null if none of the samples fits. */
fun glyphFor(idea: String): Glyph? {
    val words = idea.lowercase().split(Regex("[^a-z]+"))
    return Glyph.entries.firstOrNull { glyph -> glyph.words.split(' ').any { key -> words.any { it.startsWith(key) } } }
}
