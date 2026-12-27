package app.dayflow.account.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.account.AccountController
import app.dayflow.account.AccountStatus

/**
 * The "Dayflow account" card on Profile (V3-14, dev only). It asks for the account each time it opens. While a session is
 * stored, Sign out is its only action; after one ended it also offers to sign in again.
 */
@Composable
internal fun AccountCard(accounts: AccountController) {
    LaunchedEffect(accounts) { accounts.refresh() }
    val state = accounts.uiState
    val (title, lines) = AccountText.card(state.status)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                AccountText.ACCOUNT,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            }
            state.notice?.let { AccountNote(AccountText.noticeOnProfile(it), isError = true) }
            (lines + AccountText.NOTHING_SYNCHRONIZED).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (state.isSigningOut) AccountProgressNote(AccountText.SIGNING_OUT)
            val enabled = !state.isSigningOut
            when (state.status) {
                AccountStatus.Loading -> Unit
                AccountStatus.NotSignedIn -> StartButton(AccountText.START, enabled, accounts::open)
                is AccountStatus.Ended -> {
                    StartButton(AccountText.SIGN_IN_AGAIN, enabled, accounts::open)
                    SignOutButton(enabled, accounts::signOut)
                }
                is AccountStatus.SignedIn, is AccountStatus.Deleted -> SignOutButton(enabled, accounts::signOut)
            }
        }
    }
}

@Composable
private fun StartButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(text, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SignOutButton(enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(AccountText.SIGN_OUT) }
}
