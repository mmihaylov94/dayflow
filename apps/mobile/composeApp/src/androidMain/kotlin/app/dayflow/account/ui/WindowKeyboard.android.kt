package app.dayflow.account.ui

import android.os.Build
import android.view.View
import android.view.WindowInsets as PlatformInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal actual fun rememberWindowKeyboard(): WindowKeyboard {
    val view = LocalView.current
    val density = LocalDensity.current
    val window = LocalWindowInfo.current
    val controller = LocalSoftwareKeyboardController.current
    val source = WindowInsets.imeAnimationSource
    val target = WindowInsets.imeAnimationTarget
    return remember(view, density, window, controller, source, target) {
        AndroidWindowKeyboard(view, density, window, controller, source, target)
    }
}

private class AndroidWindowKeyboard(
    private val view: View,
    private val density: Density,
    private val window: WindowInfo,
    private val controller: SoftwareKeyboardController?,
    private val source: WindowInsets,
    private val target: WindowInsets,
) : WindowKeyboard {
    override val isWindowFocused get() = window.isWindowFocused
    override val isMoving get() = source.getBottom(density) != target.getBottom(density)

    /** Not from its height where the window can tell: a floating keyboard has none. */
    override val isOpen: Boolean
        get() =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) view.rootWindowInsets?.isVisible(PlatformInsets.Type.ime()) == true
            else target.getBottom(density) > 0

    override fun show() {
        controller?.show()
    }

    /**
     * To the window itself: text input would send only the last of a hide and a show of one frame. It does nothing when
     * nothing is asked for. Before Android 11 the window counts nothing, so there is nothing to take back.
     */
    override fun forget() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) view.windowInsetsController?.hide(PlatformInsets.Type.ime())
    }
}
