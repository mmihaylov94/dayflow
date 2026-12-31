package app.dayflow

/** The Android build channels (D-194): the owner's planner and the connected v3 development app. */
enum class BuildChannel { Everyday, Dev }

/**
 * This build's channel configuration, fixed at build time by the `channel` flavor in `androidApp/build.gradle.kts`.
 * [DayflowApplication] hands it to the channel's `createAccounts` (V3-14).
 *
 * @property accountsEnabled enabled in both channels.
 * @property backendBaseUrl null when the channel has no backend.
 */
data class BuildChannelConfig(
    val channel: BuildChannel,
    val accountsEnabled: Boolean,
    val backendBaseUrl: String?,
) {
    companion object {
        fun fromBuildConfig(): BuildChannelConfig = BuildChannelConfig(
            channel = if (BuildConfig.BUILD_CHANNEL == "dev") BuildChannel.Dev else BuildChannel.Everyday,
            accountsEnabled = BuildConfig.ACCOUNTS_ENABLED,
            backendBaseUrl = BuildConfig.BACKEND_BASE_URL.ifEmpty { null },
        )
    }
}
