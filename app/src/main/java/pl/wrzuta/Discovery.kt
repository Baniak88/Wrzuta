package pl.wrzuta

import java.util.Locale

/**
 * Search terms that make Shorts follow the region chosen in Settings and the user's own taste,
 * and helpers that mix several result lists so one source does not fill the whole feed.
 */
internal object Discovery {
    /** Main language of each region offered in Settings; anything else falls back to English. */
    private val languages = mapOf(
        "PL" to "pl", "US" to "en", "GB" to "en", "IE" to "en", "CA" to "en", "AU" to "en", "IN" to "hi",
        "DE" to "de", "AT" to "de", "CH" to "de", "FR" to "fr", "BE" to "fr", "IT" to "it", "ES" to "es",
        "MX" to "es", "PT" to "pt", "BR" to "pt", "NL" to "nl", "UA" to "uk", "CZ" to "cs", "SK" to "sk",
        "SE" to "sv", "NO" to "nb", "DK" to "da", "JP" to "ja", "KR" to "ko", "TR" to "tr"
    )

    /** Shorts topics in the region's language, so results come from creators there. */
    private val topics = mapOf(
        "pl" to listOf("śmieszne", "muzyka", "gry", "piłka nożna", "jedzenie", "taniec", "zwierzęta", "kabaret",
            "triki", "motoryzacja", "polska wieś", "vlog"),
        "de" to listOf("lustig", "Musik", "Gaming", "Fußball", "Essen", "Tanz", "Tiere", "Comedy", "Lifehacks", "Autos"),
        "fr" to listOf("drôle", "musique", "jeux vidéo", "football", "cuisine", "danse", "animaux", "humour", "astuces",
            "voitures"),
        "es" to listOf("gracioso", "música", "videojuegos", "fútbol", "comida", "baile", "animales", "humor", "trucos",
            "coches"),
        "it" to listOf("divertenti", "musica", "videogiochi", "calcio", "cucina", "ballo", "animali", "comici", "trucchi",
            "auto"),
        "pt" to listOf("engraçado", "música", "jogos", "futebol", "comida", "dança", "animais", "humor", "dicas", "carros"),
        "en" to listOf("funny", "music", "gaming", "sport", "food", "dance", "animals", "comedy", "life hacks", "cars")
    )

    fun language(country: String): String = languages[country.uppercase(Locale.ROOT)] ?: "en"

    class ShortsPlan(val opening: List<String>, val topics: List<String>)

    /**
     * Searches for one region: the first batch names the country and its language ("#shorts Polska",
     * "#shorts polski"), later batches add topics in that language. English topics outside the US carry
     * the country name, because they alone would bring mostly American shorts.
     */
    fun shortsPlan(country: String): ShortsPlan {
        val code = country.uppercase(Locale.ROOT)
        val language = language(code)
        val locale = Locale(language, code)
        val place = if (code.length == 2) Locale("", code).getDisplayCountry(locale).takeIf(String::isNotBlank) else null
        val speech = Locale(language).getDisplayLanguage(Locale(language)).lowercase(locale).takeIf { language != "en" }
        val opening = listOfNotNull(
            place?.let { "#shorts $it" },
            speech?.let { "#shorts $it" },
            place?.let { "shorts $it" },
            "#shorts"
        ).distinct()
        val words = topics[language]
        val topicQueries = if (words != null && (language != "en" || code == "US" || place == null)) {
            words.map { "#shorts $it" }
        } else {
            (words ?: topics.getValue("en")).map { "#shorts $it ${place.orEmpty()}".trim() }
        }
        return ShortsPlan(opening, topicQueries)
    }

    /** Takes one item from each list in turn, skipping repeats: a fair mix of several sources. */
    fun <T, K> interleave(lists: List<List<T>>, key: (T) -> K): List<T> {
        val seen = HashSet<K>()
        val result = ArrayList<T>()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (index in 0 until longest) {
            for (list in lists) {
                val item = list.getOrNull(index) ?: continue
                if (seen.add(key(item))) result.add(item)
            }
        }
        return result
    }

    /** Puts one [extra] item after every [step] items of [main], keeping both orders. */
    fun <T> sprinkle(main: List<T>, extra: List<T>, step: Int = 2): List<T> {
        if (extra.isEmpty()) return main
        val result = ArrayList<T>(main.size + extra.size)
        var next = 0
        main.forEachIndexed { index, item ->
            result.add(item)
            if ((index + 1) % step == 0 && next < extra.size) result.add(extra[next++])
        }
        while (next < extra.size) result.add(extra[next++])
        return result
    }
}
