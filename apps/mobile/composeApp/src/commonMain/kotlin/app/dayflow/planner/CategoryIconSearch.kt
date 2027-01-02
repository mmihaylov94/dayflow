package app.dayflow.planner

import app.dayflow.task.CategoryIcon

private val BETWEEN_WORDS = Regex("[^\\p{L}\\p{N}]+")

private fun wordsOf(text: String): List<String> = text.lowercase().split(BETWEEN_WORDS).filter { it.isNotEmpty() }

/** What one icon can be found by: its name, its [iconKeywords] in their order, and the heading of its group. */
private class SearchableIcon(val icon: CategoryIcon) {
    val name = CategoryText.iconName(icon).lowercase()
    val nameWords = wordsOf(name)
    val keywords = wordsOf(iconKeywords(icon))
    val groupWords = wordsOf(CategoryText.groupName(icon.group))

    /**
     * How well [word] fits: a whole word of the name, a keyword (an earlier one fits better), a word of the group, the start of
     * a word of the name, the start of any other word, then any part of the name. 0 is no match.
     */
    fun score(word: String): Double {
        val keyword = keywords.indexOf(word)
        return when {
            word in nameWords -> 6.0
            keyword >= 0 -> 5 - keyword / 100.0
            word in groupWords -> 4.0
            nameWords.any { it.startsWith(word) } -> 3.0
            keywords.any { it.startsWith(word) } || groupWords.any { it.startsWith(word) } -> 2.0
            word.length > 2 && word in name -> 1.0
            else -> 0.0
        }
    }
}

private val searchableIcons: List<SearchableIcon> by lazy { CategoryIcon.entries.map(::SearchableIcon) }

/**
 * The icons that match every word of [query], best first, and in picker order where they match equally well (D-220). Null when
 * the query has no word, so the groups show. It runs on the device and knows only English, like the app.
 */
internal fun searchCategoryIcons(query: String): List<CategoryIcon>? {
    val words = wordsOf(query).ifEmpty { return null }
    return searchableIcons
        .map { it.icon to words.minOf(it::score) }
        .filter { (_, score) -> score > 0 }
        .sortedByDescending { (_, score) -> score }
        .map { (icon, _) -> icon }
}

/** The words that find [icon] besides its name, the most fitting first. */
private fun iconKeywords(icon: CategoryIcon): String = when (icon) {
    CategoryIcon.WORK -> "work job office business career employment"
    CategoryIcon.EVENT -> "date appointment plan agenda month"
    CategoryIcon.GROUPS -> "team people business conference colleagues work"
    CategoryIcon.ASSIGNMENT -> "tasks list form report work paperwork document"
    CategoryIcon.TASK_ALT -> "complete check finished todo tick"
    CategoryIcon.LIGHTBULB -> "light bulb inspiration creative thought"
    CategoryIcon.FOLDER -> "files documents work archive"
    CategoryIcon.SCHEDULE -> "time hour deadline watch"
    CategoryIcon.CALL -> "telephone contact ring talk"
    CategoryIcon.HOME -> "home rent building household"
    CategoryIcon.CLEANING_SERVICES -> "clean broom chores tidy housework"
    CategoryIcon.LOCAL_LAUNDRY_SERVICE -> "washing machine clothes wash chores"
    CategoryIcon.HANDYMAN -> "tools hammer fix repair diy maintenance"
    CategoryIcon.YARD -> "gardening plants outdoor lawn"
    CategoryIcon.KITCHEN -> "fridge refrigerator appliance cook food"
    CategoryIcon.BED -> "bedroom sleep furniture rest"
    CategoryIcon.FITNESS -> "gym workout exercise training weights sport strength"
    CategoryIcon.DIRECTIONS_RUN -> "run jog gym exercise sport cardio workout"
    CategoryIcon.DIRECTIONS_BIKE -> "bike bicycle ride gym exercise sport"
    CategoryIcon.POOL -> "swim water gym exercise sport"
    CategoryIcon.SELF_IMPROVEMENT -> "yoga mindfulness relax gym calm breathing"
    CategoryIcon.LOCAL_HOSPITAL -> "doctor medical health clinic emergency"
    CategoryIcon.MEDICATION -> "medicine pills tablets pharmacy health"
    CategoryIcon.SPA -> "wellness beauty massage relax"
    CategoryIcon.BEDTIME -> "moon night rest bed"
    CategoryIcon.SHOPPING -> "groceries supermarket buy market food trolley"
    CategoryIcon.SHOPPING_BAG -> "shop buy clothes purchase"
    CategoryIcon.STOREFRONT -> "shop market business"
    CategoryIcon.RESTAURANT -> "food eat dinner lunch meal cutlery dining"
    CategoryIcon.LOCAL_CAFE -> "cafe tea drink cup breakfast food"
    CategoryIcon.SOUP_KITCHEN -> "cook pot soup food recipe meal"
    CategoryIcon.OUTDOOR_GRILL -> "bbq barbecue food cook"
    CategoryIcon.LOCAL_BAR -> "bar cocktail wine alcohol party drink"
    CategoryIcon.FLIGHT -> "airplane plane travel trip airport holiday vacation"
    CategoryIcon.DIRECTIONS_CAR -> "auto automobile vehicle drive driving transport"
    CategoryIcon.TRAIN -> "rail railway metro subway commute transport"
    CategoryIcon.DIRECTIONS_BUS -> "transport commute coach vehicle"
    CategoryIcon.LOCAL_GAS_STATION -> "gas petrol car station diesel vehicle"
    CategoryIcon.CAR_REPAIR -> "garage mechanic vehicle maintenance auto"
    CategoryIcon.HOTEL -> "accommodation stay travel bed trip"
    CategoryIcon.BEACH_ACCESS -> "holiday vacation umbrella sea travel summer"
    CategoryIcon.ACCOUNT_BALANCE -> "money finance banking"
    CategoryIcon.ACCOUNT_BALANCE_WALLET -> "money cash finance budget"
    CategoryIcon.CREDIT_CARD -> "money payment bank pay finance"
    CategoryIcon.PAYMENTS -> "money cash pay payment bills finance"
    CategoryIcon.SAVINGS -> "money piggy bank finance budget"
    CategoryIcon.RECEIPT_LONG -> "bill receipt invoice money tax finance payment"
    CategoryIcon.TRENDING_UP -> "money stocks growth finance chart business"
    CategoryIcon.SCHOOL -> "education study university graduation student college class"
    CategoryIcon.MENU_BOOK -> "book read study novel"
    CategoryIcon.LOCAL_LIBRARY -> "books reading study"
    CategoryIcon.SCIENCE -> "lab chemistry experiment research"
    CategoryIcon.CALCULATE -> "math maths numbers accounting budget"
    CategoryIcon.TRANSLATE -> "language words learn foreign"
    CategoryIcon.PSYCHOLOGY -> "brain thinking mental head therapy"
    CategoryIcon.MUSIC_NOTE -> "song tune sound"
    CategoryIcon.HEADPHONES -> "music listen audio podcast"
    CategoryIcon.SPORTS_ESPORTS -> "game games controller console play video"
    CategoryIcon.PHOTO_CAMERA -> "photo camera picture photos"
    CategoryIcon.MOVIE -> "film cinema tv video"
    CategoryIcon.PALETTE -> "paint painting drawing creative design"
    CategoryIcon.THEATER_COMEDY -> "theatre drama masks comedy show"
    CategoryIcon.PIANO -> "music keyboard instrument"
    CategoryIcon.HIKING -> "walk walking trek hike trail outdoors"
    CategoryIcon.PERSON -> "me self profile contact"
    CategoryIcon.FAMILY_RESTROOM -> "parents children kids household"
    CategoryIcon.CHILD_CARE -> "baby kid children kids toddler"
    CategoryIcon.ELDERLY -> "senior grandparents old"
    CategoryIcon.FAVORITE -> "love like health romance relationship"
    CategoryIcon.CELEBRATION -> "party confetti festival fun"
    CategoryIcon.CAKE -> "party dessert anniversary"
    CategoryIcon.CARD_GIFTCARD -> "present voucher birthday"
    CategoryIcon.ECO -> "nature plant environment green ecology"
    CategoryIcon.PETS -> "dog cat animal paw puppy vet"
    CategoryIcon.PARK -> "trees nature outdoors bench"
    CategoryIcon.NATURE -> "forest plant wood"
    CategoryIcon.LOCAL_FLORIST -> "florist plant bouquet blossom"
    CategoryIcon.WB_SUNNY -> "weather summer day sunshine"
    CategoryIcon.TERRAIN -> "mountain hiking outdoors nature hill"
    CategoryIcon.COMPUTER -> "laptop pc work desktop"
    CategoryIcon.SMARTPHONE -> "mobile cell device"
    CategoryIcon.CODE -> "programming developer software coding"
    CategoryIcon.WIFI -> "wifi internet network wireless"
    CategoryIcon.PRINT -> "paper office"
    CategoryIcon.WATCH -> "time smartwatch clock"
    CategoryIcon.SPARKLE -> "magic special random"
    CategoryIcon.LABEL -> "tag"
    CategoryIcon.STAR -> "favourite favorite rating important"
    CategoryIcon.BOOKMARK -> "save saved read later"
    CategoryIcon.PUSH_PIN -> "pinned important location"
    CategoryIcon.EMOJI_EVENTS -> "award win achievement prize cup"
    CategoryIcon.FLAG -> "goal country"
    CategoryIcon.BOLT -> "energy electricity power fast"
    CategoryIcon.TRACK_CHANGES -> "goal aim focus"
    CategoryIcon.ALARM -> "clock wake reminder time morning"
    CategoryIcon.PUBLIC -> "world earth travel international web country"
}
