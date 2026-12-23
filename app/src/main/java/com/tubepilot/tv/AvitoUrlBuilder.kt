package com.tubepilot.tv

import java.net.URLEncoder
import java.util.Locale

/**
 * Pure-Kotlin Avito URL, region, category, and search parameter builder.
 */
object AvitoUrlBuilder {

    data class AvitoSearchSpec(
        val query: String = "",
        val region: String = "",
        val category: String = "",
        val priceMin: Int? = null,
        val priceMax: Int? = null,
        val sort: String = "default",
        val sellerType: String = "all",
        val deliveryOnly: Boolean = false,
        val page: Int = 1
    )

    private val REGION_ALIASES = mapOf(
        "россия" to "rossiya",
        "все регионы" to "rossiya",
        "москва" to "moskva",
        "мск" to "moskva",
        "московская область" to "moskovskaya_oblast",
        "мо" to "moskovskaya_oblast",
        "москва и мо" to "moskva_i_mo",
        "санкт-петербург" to "sankt-peterburg",
        "санкт петербург" to "sankt-peterburg",
        "спб" to "sankt-peterburg",
        "питер" to "sankt-peterburg",
        "ленинградская область" to "leningradskaya_oblast",
        "ло" to "leningradskaya_oblast",
        "казань" to "kazan",
        "екатеринбург" to "ekaterinburg",
        "екб" to "ekaterinburg",
        "новосибирск" to "novosibirsk",
        "нск" to "novosibirsk",
        "краснодар" to "krasnodar",
        "нижний новгород" to "nizhniy_novgorod",
        "нн" to "nizhniy_novgorod",
        "самара" to "samara",
        "ростов-на-дону" to "rostov-na-donu",
        "ростов на дону" to "rostov-na-donu",
        "воронеж" to "voronezh",
        "уфа" to "ufa",
        "челябинск" to "chelyabinsk",
        "пермь" to "perm",
        "красноярск" to "krasnoyarsk",
        "сочи" to "sochi",
        "волгоград" to "volgograd",
        "тюмень" to "tyumen",
        "саратов" to "saratov",
        "омск" to "omsk",
        "калининград" to "kaliningrad",
        "владивосток" to "vladivostok",
        "иркутск" to "irkutsk",
        "хабаровск" to "khabarovsk",
        "ярославль" to "yaroslavl",
        "тула" to "tula",
        "рязань" to "ryazan",
        "тверь" to "tver",
        "калуга" to "kaluga"
    )

    private val CATEGORY_ALIASES = mapOf(
        "все" to "",
        "all" to "",
        "бытовая техника" to "bytovaya_tehnika",
        "техника" to "bytovaya_tehnika",
        "электроника" to "elektronika",
        "телефоны" to "telefony",
        "смартфоны" to "telefony",
        "ноутбуки" to "noutbuki",
        "компьютеры" to "kompyutery",
        "аудио и видео" to "audio_i_video",
        "тв" to "audio_i_video",
        "автомобили" to "avtomobili",
        "авто" to "avtomobili",
        "недвижимость" to "nedvizhimost",
        "квартиры" to "kvartiry",
        "дома" to "doma_dachi_kottedzhi",
        "мебель" to "mebel_i_interer",
        "мебель и интерьер" to "mebel_i_interer",
        "ремонт и строительство" to "remont_i_stroitelstvo",
        "инструменты" to "remont_i_stroitelstvo",
        "одежда" to "odezhda_obuv_aksessuary",
        "детские товары" to "tovary_dlya_detey_i_igrushki",
        "спорт и отдых" to "sport_i_otdyh",
        "хобби и отдых" to "hobbi_i_otdyh",
        "работа" to "vakansii",
        "услуги" to "predlozheniya_uslug"
    )

    private val TRANSLIT = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d",
        'е' to "e", 'ё' to "yo", 'ж' to "zh", 'з' to "z", 'и' to "i",
        'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n",
        'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t",
        'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch",
        'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "",
        'э' to "e", 'ю' to "yu", 'я' to "ya"
    )

    fun resolveRegionSlug(raw: String?): String {
        val cleaned = raw.orEmpty().trim().lowercase(Locale.ROOT)
        if (cleaned.isEmpty()) return "all"
        REGION_ALIASES[cleaned]?.let { return it }
        if (cleaned.all { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }) {
            return cleaned
        }
        val sb = StringBuilder()
        var lastUnderscore = false
        for (ch in cleaned) {
            val mapped = TRANSLIT[ch]
            when {
                mapped != null -> {
                    sb.append(mapped)
                    lastUnderscore = false
                }
                ch in 'a'..'z' || ch in '0'..'9' || ch == '-' -> {
                    sb.append(ch)
                    lastUnderscore = false
                }
                ch == ' ' || ch == '_' -> {
                    if (!lastUnderscore && sb.isNotEmpty()) {
                        sb.append('_')
                        lastUnderscore = true
                    }
                }
            }
        }
        return sb.toString().trim('_', '-').ifBlank { "all" }
    }

    fun resolveCategorySlug(raw: String?): String {
        val cleaned = raw.orEmpty().trim().lowercase(Locale.ROOT)
        if (cleaned.isEmpty()) return ""
        CATEGORY_ALIASES[cleaned]?.let { return it }
        return if (cleaned.all { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }) {
            cleaned
        } else {
            ""
        }
    }

    fun sortCode(raw: String?): Int? = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        "cheapest", "price_asc", "cheap", "1" -> 1
        "expensive", "price_desc", "2" -> 2
        "newest", "date", "recent", "104" -> 104
        else -> null
    }

    fun buildSearchUrl(spec: AvitoSearchSpec): String {
        val regionSlug = resolveRegionSlug(spec.region)
        val catSlug = resolveCategorySlug(spec.category)
        val path = buildString {
            append("https://www.avito.ru/")
            append(regionSlug)
            if (catSlug.isNotEmpty()) {
                append('/')
                append(catSlug)
            }
        }
        val params = mutableListOf<String>()
        val q = spec.query.trim()
        if (q.isNotEmpty()) {
            params += "q=${URLEncoder.encode(q, "UTF-8")}"
        }
        spec.priceMin?.takeIf { it > 0 }?.let { params += "pmin=$it" }
        spec.priceMax?.takeIf { it > 0 }?.let { params += "pmax=$it" }
        sortCode(spec.sort)?.let { params += "s=$it" }
        when (spec.sellerType.trim().lowercase(Locale.ROOT)) {
            "private", "1" -> params += "user=1"
            "company", "shop", "2" -> params += "user=2"
        }
        if (spec.deliveryOnly) {
            params += "d=1"
        }
        if (spec.page > 1) {
            params += "p=${spec.page}"
        }
        return if (params.isEmpty()) path else "$path?${params.joinToString("&")}"
    }
}
