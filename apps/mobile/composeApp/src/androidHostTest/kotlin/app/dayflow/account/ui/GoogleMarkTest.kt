package app.dayflow.account.ui

import androidx.compose.ui.graphics.Color
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Google's G and the colors of its button, which are Google's and not the app's (D-230). */
class GoogleMarkTest {
    @Test
    fun everyDensityHasItsOwnImageOfTwentyDp() {
        for ((density, pixels) in mapOf("mdpi" to 20, "hdpi" to 30, "xhdpi" to 40, "xxhdpi" to 60, "xxxhdpi" to 80)) {
            // The files themselves: with the module's resources every host test would run under another package.
            val image = assertNotNull(ImageIO.read(File("src/androidMain/res/drawable-$density/google_g.png")), density)
            assertEquals(pixels to pixels, image.width to image.height, density)
        }
    }

    @Test
    fun theButtonHasGooglesColors() {
        fun GoogleButtonColors.all() = listOf(fill, stroke, text)
        assertEquals(listOf(Color(0xFFFFFFFF), Color(0xFF747775), Color(0xFF1F1F1F)), GoogleButtonColors.Light.all())
        assertEquals(listOf(Color(0xFF131314), Color(0xFF8E918F), Color(0xFFE3E3E3)), GoogleButtonColors.Dark.all())
    }
}
