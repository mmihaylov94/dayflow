package app.dayflow.account

import kotlinx.serialization.Serializable

// The JSON bodies of the account operations. None is a data class: most hold a password, a code or a token, and a
// generated toString would print it.

@Serializable
internal class RegisterDto(val email: String, val password: String, val displayName: String)

@Serializable
internal class VerifyEmailDto(val email: String, val password: String, val code: String, val installationId: String)

@Serializable
internal class EmailDto(val email: String)

@Serializable
internal class SignInDto(val email: String, val password: String, val installationId: String)

@Serializable
internal class ConfirmResetDto(val email: String, val code: String, val newPassword: String)

@Serializable
internal class ChangePasswordDto(val currentPassword: String, val newPassword: String)

@Serializable
internal class NonceRequestDto(val purpose: String)

@Serializable
internal class GoogleSignInDto(val idToken: String, val nonce: String, val installationId: String)

@Serializable
internal class VerifyGoogleDto(val challengeToken: String, val installationId: String, val code: String)

@Serializable
internal class GoogleLinkDto(val idToken: String, val nonce: String, val password: String)

/** Exactly one proof: a password, a code, or an ID token with its nonce. The others stay null and are not sent. */
@Serializable
internal class DeletionProofDto(
    val password: String? = null,
    val code: String? = null,
    val idToken: String? = null,
    val nonce: String? = null,
)

@Serializable
internal class SessionDto(val token: String, val accountId: String)

@Serializable
internal class AccountDto(val accountId: String, val email: String, val displayName: String? = null)

@Serializable
internal class UpdateAccountDto(val displayName: String)

@Serializable
internal class DevicesDto(val devices: List<DeviceDto>)

@Serializable
internal class DeviceDto(val installationId: String, val current: Boolean)

@Serializable
internal class GoogleNonceDto(val nonce: String, val expiresAt: String)

@Serializable
internal class MailboxVerificationDto(val status: String, val challengeToken: String)

@Serializable
internal class RecoveryDto(val cancellationToken: String, val purgeAt: String, val expiresAt: String)

/** RFC 9457 problem details. Only [code] and the names in [errors] are read. */
@Serializable
internal class ProblemDto(
    val type: String,
    val title: String,
    val status: Int,
    val code: String,
    val requestId: String,
    val errors: List<ProblemFieldDto> = emptyList(),
)

@Serializable
internal class ProblemFieldDto(val field: String, val code: String)
