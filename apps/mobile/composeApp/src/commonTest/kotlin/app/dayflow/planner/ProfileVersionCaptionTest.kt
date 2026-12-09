package app.dayflow.planner

import kotlin.test.Test
import kotlin.test.assertEquals

/** The Profile page's version caption below Log out (D-75): "Version " followed by the host's version name as given. */
class ProfileVersionCaptionTest {

    @Test
    fun theCaptionIsVersionFollowedByTheVersionName() {
        assertEquals("Version 0.1.0", PlannerText.versionCaption("0.1.0"))
    }

    @Test
    fun aPreReleaseVersionNameIsShownUnchanged() {
        assertEquals("Version 1.2.3-beta", PlannerText.versionCaption("1.2.3-beta"))
    }

    @Test
    fun theVersionNameIsNotTrimmedOrRewritten() {
        assertEquals("Version  1.0 ", PlannerText.versionCaption(" 1.0 "))
        assertEquals("Version ", PlannerText.versionCaption(""))
    }
}
