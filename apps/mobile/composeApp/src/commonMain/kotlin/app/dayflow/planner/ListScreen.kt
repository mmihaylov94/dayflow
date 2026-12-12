package app.dayflow.planner

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.theme.LocalDayflowColors

/** The widest list content grows; wider windows centre it (DESIGN.md "Adaptation"). */
internal val ListMaxContentWidth = 640.dp

/** The list panel's rounded upper corners, showing against the header colour behind it. */
internal val ListPanelShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

/**
 * The frame of the Backlog, Profile, review and history screens: the compact plum top bar with Back and [title] (like the
 * editor's), or [header] instead when given (the Inbox tab's title-only header), then one Iris list panel, by default
 * with rounded upper corners as on the weekly planner ([panelShape]). The toolbar arrow and system Back call [onBack].
 * The panel runs behind the navigation bar while its [content] stays inside the safe insets and above [bottomBar], if
 * any.
 */
@Composable
internal fun ListScreen(
    title: String,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    floatingActionButton: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    header: (@Composable () -> Unit)? = null,
    panelShape: Shape = ListPanelShape,
    content: @Composable () -> Unit,
) {
    backHandler(true, onBack)
    Scaffold(
        containerColor = LocalDayflowColors.current.header,
        topBar = {
            if (header != null) {
                header()
            } else {
                CompactTopBar(
                    title = title,
                    enabled = true,
                    onBack = onBack,
                    insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
            }
        },
        bottomBar = bottomBar,
        floatingActionButton = floatingActionButton,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = panelShape,
            modifier = Modifier.fillMaxSize().padding(top = innerPadding.calculateTopPadding()),
        ) {
            val sides = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
                    .windowInsetsPadding(sides),
            ) { content() }
        }
    }
}
