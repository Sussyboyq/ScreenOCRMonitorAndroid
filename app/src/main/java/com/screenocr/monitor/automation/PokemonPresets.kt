package com.screenocr.monitor.automation

/**
 * Optional shortcuts for filling in the "text to look for" box. The user picks them; nothing here
 * runs automatically. OCR reads the on-screen name, so these must match how the game spells it.
 */
object PokemonPresets {
    data class Group(val title: String, val names: List<String>)

    val starters: List<Group> = listOf(
        Group("Kanto starters", listOf("Bulbasaur", "Charmander", "Squirtle")),
        Group("Johto starters", listOf("Chikorita", "Cyndaquil", "Totodile")),
        Group("Hoenn starters", listOf("Treecko", "Torchic", "Mudkip")),
        Group("Sinnoh starters", listOf("Turtwig", "Chimchar", "Piplup")),
        Group("Unova starters", listOf("Snivy", "Tepig", "Oshawott")),
        Group("Kalos starters", listOf("Chespin", "Fennekin", "Froakie")),
        Group("Alola starters", listOf("Rowlet", "Litten", "Popplio")),
        Group("Galar starters", listOf("Grookey", "Scorbunny", "Sobble")),
        Group("Paldea starters", listOf("Sprigatito", "Fuecoco", "Quaxly")),
        Group("Partner Pokémon (Let's Go)", listOf("Pikachu", "Eevee"))
    )

    /** Adds [names] to a comma-separated list without creating duplicates (case-insensitive). */
    fun merge(existingCsv: String, names: List<String>): String {
        val current = AutomationTriggerMatcher.splitTargets(existingCsv).toMutableList()
        names.forEach { n -> if (current.none { it.equals(n, ignoreCase = true) }) current += n }
        return current.joinToString(", ")
    }
}
