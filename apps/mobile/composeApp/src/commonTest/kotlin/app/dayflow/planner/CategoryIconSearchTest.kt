package app.dayflow.planner

import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryIconGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The icon dialog's offline search (D-220). */
class CategoryIconSearchTest {

    private fun search(query: String): List<CategoryIcon> = assertNotNull(searchCategoryIcons(query), query)

    private fun assertFinds(query: String, vararg icons: CategoryIcon) {
        val found = search(query)
        assertTrue(found.containsAll(icons.toList()), "$query finds ${found.map { it.key }}")
    }

    @Test
    fun anEmptyQueryHasNoResultsSoTheGroupsShow() {
        for (query in listOf("", "  ", "-", " , ")) assertNull(searchCategoryIcons(query), "'$query'")
    }

    @Test
    fun everydayWordsFindWhatTheyMean() {
        assertFinds("gym", CategoryIcon.FITNESS, CategoryIcon.DIRECTIONS_RUN, CategoryIcon.DIRECTIONS_BIKE, CategoryIcon.POOL)
        assertFinds("work", CategoryIcon.WORK, CategoryIcon.GROUPS, CategoryIcon.ASSIGNMENT, CategoryIcon.COMPUTER)
        assertFinds("travel", CategoryIcon.FLIGHT, CategoryIcon.HOTEL, CategoryIcon.BEACH_ACCESS, CategoryIcon.PUBLIC)
        assertFinds("dog", CategoryIcon.PETS)
        assertFinds("money", CategoryIcon.ACCOUNT_BALANCE, CategoryIcon.ACCOUNT_BALANCE_WALLET, CategoryIcon.SAVINGS, CategoryIcon.PAYMENTS)
        assertFinds("food", CategoryIcon.RESTAURANT, CategoryIcon.SHOPPING, CategoryIcon.KITCHEN)
        assertFinds("car", CategoryIcon.DIRECTIONS_CAR, CategoryIcon.CAR_REPAIR, CategoryIcon.LOCAL_GAS_STATION)
        assertFinds("home", CategoryIcon.HOME)
        assertFinds("wifi", CategoryIcon.WIFI)
    }

    @Test
    fun everyIconIsFoundByItsOwnNameBeforeAllIconsThatOnlyMentionIt() {
        for (icon in CategoryIcon.entries) {
            val name = CategoryText.iconName(icon)
            val found = search(name)
            val words = name.lowercase().split(' ', '-')
            assertTrue(icon in found, "$name is found")
            val sameWords = found.takeWhile { other -> words.all { it in CategoryText.iconName(other).lowercase().split(' ', '-') } }
            assertTrue(icon in sameWords, "$name comes first: ${found.map(CategoryText::iconName)}")
        }
    }

    @Test
    fun everyIconIsFoundByTheNameOfItsGroup() {
        for (group in CategoryIconGroup.entries) {
            assertTrue(search(CategoryText.groupName(group)).containsAll(CategoryIcon.entries.filter { it.group == group }), group.name)
        }
    }

    @Test
    fun aResultIsListedOnceWhateverItMatches() {
        for (query in listOf("gym", "work", "a", "sport exercise")) assertEquals(search(query).distinct(), search(query), query)
    }

    @Test
    fun caseAndSpacesDoNotMatter() {
        for (query in listOf("GYM", "Gym", "  gym ")) assertEquals(search("gym"), search(query), query)
        assertEquals(search("credit card"), search("Card,  CREDIT"))
    }

    @Test
    fun theBeginningOfAWordIsEnough() {
        assertEquals(CategoryIcon.FITNESS, search("dumb").single())
        assertFinds("trav", CategoryIcon.FLIGHT)
        assertFinds("hosp", CategoryIcon.LOCAL_HOSPITAL)
        assertFinds("bell", CategoryIcon.FITNESS)
    }

    @Test
    fun everyWordHasToMatch() {
        assertEquals(listOf(CategoryIcon.CAR_REPAIR), search("car mechanic"))
        assertEquals(emptyList(), search("dog airplane"))
    }

    @Test
    fun anUnknownWordFindsNothing() {
        assertEquals(emptyList(), search("zzz"))
        assertEquals(emptyList(), search("gymx"))
    }

    @Test
    fun namesComeBeforeKeywordsAndThoseBeforeGroupsAndParts() {
        assertEquals(listOf(CategoryIcon.DIRECTIONS_CAR, CategoryIcon.CAR_REPAIR), search("car").take(2), "the name, then the keyword")
        assertEquals(CategoryIcon.SMARTPHONE, search("phone").first { it != CategoryIcon.CALL })
        assertEquals(CategoryIcon.FITNESS, search("gym").first(), "its first keyword")
        val home = search("home")
        assertEquals(CategoryIcon.HOME, home.first(), "the keyword House has, before its group")
        val watch = search("watch")
        assertEquals(CategoryIcon.WATCH, watch.first())
        assertTrue(watch.indexOf(CategoryIcon.SCHEDULE) > 0)
    }
}
