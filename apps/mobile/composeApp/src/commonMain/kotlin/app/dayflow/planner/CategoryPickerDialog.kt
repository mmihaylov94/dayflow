package app.dayflow.planner

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** A dialog window over the whole screen that is told where the system bars and the keyboard are. */
internal expect val FullWindowDialog: DialogProperties

/**
 * The frame of the color and the icon dialog of the category editor: a dialog named [title] in the space the system bars and the
 * keyboard leave, so its [content] can lay itself out for that space ([BoxWithConstraintsScope.maxHeight]). A dialog of its
 * own size would slide under the keyboard instead. Back and a tap outside call [onDismiss].
 */
@Composable
internal fun CategoryPickerDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
) = Dialog(onDismiss, FullWindowDialog) {
    val dismiss by rememberUpdatedState(onDismiss)
    Box(Modifier.fillMaxSize()) {
        // The window covers the screen, so the tap outside is the dialog's own to notice.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            val space = this
            Surface(
                shape = AlertDialogDefaults.shape,
                color = AlertDialogDefaults.containerColor,
                tonalElevation = AlertDialogDefaults.TonalElevation,
                modifier = modifier.semantics { paneTitle = title },
            ) { space.content() }
        }
    }
}

@Composable
internal fun PickerTitle(title: String) {
    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
}

/** Cancel and Apply. */
@Composable
internal fun PickerButtons(actions: CategoryPickerActions, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = actions::dismissPicker, modifier = Modifier.heightIn(min = 48.dp)) { Text(PlannerText.CANCEL) }
        Button(onClick = actions::applyPicker, modifier = Modifier.heightIn(min = 48.dp)) { Text(CategoryText.APPLY) }
    }
}
