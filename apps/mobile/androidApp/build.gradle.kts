import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.BuildConfigField
import java.net.URI
import java.net.URISyntaxException
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.w3c.dom.Element

plugins {
    // AGP 9 compiles Kotlin itself; org.jetbrains.kotlin.android must not be applied.
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "app.dayflow"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "app.dayflow"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 2
        versionName = "3.0.0"
    }

    buildFeatures {
        buildConfig = true
    }

    flavorDimensions += "channel"
    productFlavors {
        // The owner's installed planner: application ID, name, icon and signing stay as they were.
        create("everyday") {
            dimension = "channel"
            isDefault = true
            buildConfigField("String", "BUILD_CHANNEL", "\"everyday\"")
            buildConfigField("boolean", "ACCOUNTS_ENABLED", "true")
            buildConfigField("String", "BACKEND_BASE_URL", "\"https://dayflow-api.mihaylov.io\"")
        }
        // Installs beside everyday with its own data. BACKEND_BASE_URL is set in onVariants below.
        create("dev") {
            dimension = "channel"
            applicationIdSuffix = ".dev"
            // The version is written into backups, so the restore preview tells dev's from everyday's.
            versionNameSuffix = "-dev"
            buildConfigField("String", "BUILD_CHANNEL", "\"dev\"")
            buildConfigField("boolean", "ACCOUNTS_ENABLED", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(project(":composeApp"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.ktor.client.android)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.googleid)
    implementation(libs.androidx.work.runtime)
    constraints {
        implementation(libs.androidx.fragment) {
            because("The app contains it; without this, compilation and lint see 1.2.5, which breaks registerForActivityResult")
        }
    }
}

/** The only host the dev app may reach without TLS: this machine, as an Android emulator sees it. */
val emulatorHost = "10.0.2.2"

/** Returns [value] if it is a usable backend base URL. The messages never repeat the value: it may hold credentials. */
fun requireBackendUrl(value: String): String {
    fun reject(reason: String): Nothing = throw GradleException(
        "Invalid dayflow.dev.backendUrl: $reason. Use an absolute http or https URL without credentials, " +
            "for example -Pdayflow.dev.backendUrl=http://10.0.2.2:3000.",
    )
    val uri = try {
        URI(value)
    } catch (e: URISyntaxException) {
        reject("it is not a valid URL (${e.reason})")
    }
    if (uri.scheme?.lowercase() !in setOf("http", "https")) reject("it must start with http:// or https://")
    if (uri.rawAuthority.orEmpty().contains('@')) reject("it must not contain a user name or password")
    if (uri.host.isNullOrEmpty()) reject("it has no valid host")
    if (uri.scheme.lowercase() == "http" && uri.host != emulatorHost) {
        reject("http is allowed only for the emulator host $emulatorHost; use https for any other host")
    }
    if (uri.rawQuery != null || uri.rawFragment != null) reject("it must not contain a query or fragment")
    return value
}

// The default is the backend's default port on the development machine, as an Android emulator reaches it.
val devBackendUrl: Provider<String> = providers.gradleProperty("dayflow.dev.backendUrl")
    .orElse("http://10.0.2.2:3000")
    .map { requireBackendUrl(it) }

// The Google web client ID the dev app asks tokens for (docs/GOOGLE_SETUP.md). It is not a secret, but none is committed:
// without one the app says that Google sign-in is not set up.
val devGoogleClientId: Provider<String> = providers.gradleProperty("dayflow.dev.googleServerClientId").orElse("").map {
    if (!Regex("([A-Za-z0-9_-]+\\.apps\\.googleusercontent\\.com)?").matches(it)) {
        throw GradleException("Invalid dayflow.dev.googleServerClientId: use the web client ID ending in .apps.googleusercontent.com.")
    }
    it
}

/**
 * Checks one variant's final merged manifest, dependencies included, and its channel configuration (AC-DS5, D-166).
 * The expected values are literals, so changing the build configuration alone cannot change what is approved.
 */
@CacheableTask
abstract class CheckMergedManifest : DefaultTask() {
    @get:Input
    abstract val channel: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    /** The variant's own resource directories, highest priority first. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resources: ListProperty<Collection<Directory>>

    /** BuildConfig field values as Java literals. */
    @get:Input
    abstract val buildConfigValues: MapProperty<String, String>

    /** The resolved modules of the variant's runtime classpath, as `group:name:version`. */
    @get:Input
    abstract val runtimeModules: SetProperty<String>

    @get:OutputFile
    abstract val marker: RegularFileProperty

    @TaskAction
    fun check() {
        val everyday = when (val name = channel.get()) {
            "everyday" -> true
            "dev" -> false
            else -> throw GradleException("Build channel '$name' has no manifest rules. Add them to CheckMergedManifest.")
        }
        val manifest = parse(mergedManifest.get().asFile)
        val application = manifest.children().single { it.tagName == "application" }
        val violations = buildList {
            addAll(identityViolations(manifest, application, everyday))
            addAll(permissionViolations(manifest, everyday))
            addAll(componentViolations(application, everyday))
            if (everyday) addAll(dependencyViolations())
            else addAll(namespaceViolations(manifest, application))
            addAll(connectedResourceViolations(application, everyday))
            addAll(buildConfigViolations(everyday))
        }
        if (violations.isNotEmpty()) {
            throw GradleException(
                "The merged manifest or configuration of the ${channel.get()} channel is not approved " +
                    "(docs/V3_SPEC.md section 8):\n" + violations.joinToString("\n") { "  - $it" } +
                    "\nManifest: ${mergedManifest.get().asFile}",
            )
        }
        marker.get().asFile.writeText("The ${channel.get()} merged manifest and configuration are approved.\n")
    }

    private fun identityViolations(manifest: Element, application: Element, everyday: Boolean) = buildList {
        val expectedId = if (everyday) "app.dayflow" else "app.dayflow.dev"
        val id = manifest.getAttribute("package")
        if (id != expectedId) {
            add(
                "Application ID is '$id', expected '$expectedId'. " +
                    if (everyday) "Restore it: another ID cannot update the installed app or reach its data."
                    else "Keep applicationIdSuffix \".dev\" so dev installs beside the everyday app.",
            )
        }
        if (manifest.hasAndroid("sharedUserId")) {
            add("android:sharedUserId is set. Remove it: the two apps must not share data access.")
        }
        if (everyday && (manifest.android("versionCode").toIntOrNull() ?: 0) < 2) add("Everyday needs version code 2 or later.")
        val versionName = manifest.android("versionName")
        if (!everyday && !versionName.endsWith("-dev")) {
            add("Version name is '$versionName', expected the suffix '-dev'. Keep versionNameSuffix: it marks dev's backups.")
        }
        val expectedLabel = if (everyday) "Dayflow" else "Dayflow Dev"
        val label = application.android("label")
        val labels = resolveLabel(label)
        if (labels.isEmpty()) add("Application label '$label' does not resolve to a string of this app, expected '$expectedLabel'.")
        labels.filterValues { it != expectedLabel }.forEach { (source, text) ->
            add("Application label '$label' is '$text' in $source, expected '$expectedLabel'. Correct the string resource.")
        }
        mapOf("icon" to "@mipmap/ic_launcher", "roundIcon" to "@mipmap/ic_launcher_round").forEach { (name, expected) ->
            val actual = application.android(name)
            if (actual != expected) add("android:$name is '$actual', expected '$expected'. Override the resource, not the reference.")
        }
        // The launcher prefers a name or icon set on its activity, or on that activity's filter, to the application's.
        application.children().filter { it.tagName == "activity" && it.android("name") == "app.dayflow.MainActivity" }
            .flatMap { activity -> listOf(activity) + activity.children().filter { it.tagName == "intent-filter" } }
            .forEach { element ->
                listOf("label", "icon", "roundIcon").filter { element.hasAndroid(it) }.forEach {
                    add(
                        "MainActivity's ${element.tagName} sets android:$it to '${element.android(it)}', which the launcher " +
                            "would show instead of the approved application name or icon. Remove it.",
                    )
                }
            }
    }

    private fun permissionViolations(manifest: Element, everyday: Boolean) = buildList {
        // uses-permission and uses-permission-sdk-23.
        val used = manifest.children().filter { it.tagName.startsWith("uses-permission") }.map { it.android("name") }.toSet()
        // Permissions named after the application ID differ in dev, which may also add permissions.
        APPROVED_PERMISSIONS.filter { it !in used && (everyday || it.startsWith("android.permission.")) }
            .forEach { add("Approved permission $it is missing. Restore its declaration or dependency.") }
        if (!everyday) {
            if (INTERNET !in used) add("$INTERNET is missing. Declare it in androidApp/src/dev/AndroidManifest.xml.")
            return@buildList
        }
        (used - APPROVED_PERMISSIONS).forEach { add("Unapproved permission $it. $HOW_TO_REMOVE") }
    }

    private fun componentViolations(application: Element, everyday: Boolean) = buildList {
        val components = application.children().filter { it.tagName in COMPONENT_TAGS }
        val found = components.associateBy { "${it.tagName} ${it.android("name")}" }
        APPROVED_COMPONENTS.forEach { (component, approved) ->
            val element = found[component]
            if (element == null) {
                add("Approved component $component is missing. Restore its declaration or dependency.")
                return@forEach
            }
            val exported = element.android("exported") == "true"
            if (exported != approved.exported) {
                add("Component $component has android:exported=\"$exported\", approved \"${approved.exported}\". Restore it.")
            }
            val permission = element.android("permission")
            if (permission != approved.permission) {
                add(
                    "Component $component has android:permission ${permission.ifEmpty { "(none)" }}, " +
                        "approved ${approved.permission.ifEmpty { "(none)" }}. Restore it.",
                )
            }
            val filters = element.children().filter { it.tagName == "intent-filter" }.map { it.filterEntries() }.toSet()
            (approved.filters - filters).forEach {
                add("Component $component lacks the approved intent filter ${it.sorted()}. Restore it.")
            }
            // Dev may add filters: a later sign-in link is declared there first.
            if (everyday) {
                (filters - approved.filters).forEach {
                    add("Component $component has an unapproved intent filter ${it.sorted()}. Move it to the dev manifest. $BASELINE")
                }
            }
        }
        val initializers = components.filter { it.android("name") == "androidx.startup.InitializationProvider" }
            .flatMap { it.children() }
            .filter { it.tagName == "meta-data" && it.android("value") == "androidx.startup" }
            .map { it.android("name") }.toSet()
        (APPROVED_INITIALIZERS - initializers).forEach {
            add("Approved startup initializer $it is missing. Restore its declaration or dependency.")
        }
        // Dev may add components: later v3 tasks declare them there first.
        if (everyday) {
            (found.keys - APPROVED_COMPONENTS.keys).forEach { add("Unapproved runnable component $it. $HOW_TO_REMOVE") }
            (initializers - APPROVED_INITIALIZERS).forEach { add("Unapproved startup initializer $it. $HOW_TO_REMOVE") }
        }
    }

    private fun dependencyViolations() = buildList {
        val modules = runtimeModules.get().map { it.substringBeforeLast(':') }.toSet()
        for (required in listOf("io.ktor:ktor-client-android", "androidx.credentials:credentials",
            "androidx.credentials:credentials-play-services-auth", "com.google.android.libraries.identity.googleid:googleid",
            "androidx.work:work-runtime")) {
            if (modules.none { it == required || it == "$required-jvm" || it == "$required-android" }) add("Missing $required")
        }
        modules.filter { OTHER_ENGINE.containsMatchIn(it) }.forEach { add("Unexpected HTTP engine $it") }
    }

    private fun connectedResourceViolations(application: Element, everyday: Boolean) = buildList {
        if (application.hasAndroid("usesCleartextTraffic")) add("android:usesCleartextTraffic is set. The network security config decides that.")
        if (application.android("allowBackup") == "false") add("android:allowBackup is false. Device transfer ignores it; keep the extraction rules.")
        mapOf(
            "networkSecurityConfig" to (if (everyday) setOf(HTTPS_ONLY) else NETWORK_CONFIG),
            "dataExtractionRules" to setOf(EXCLUDED.map { "cloud-backup $it" }, EXCLUDED.map { "device-transfer $it" }).flatten().toSet(),
            "fullBackupContent" to EXCLUDED,
        ).forEach { (attribute, approved) ->
            val reference = application.android(attribute)
            val files = xmlResources(reference)
            if (files.isEmpty()) add("android:$attribute is '$reference', which is no XML resource of this app. Restore it in androidApp/src.")
            files.forEach { file ->
                val found = parse(file).leaves()
                (approved - found).forEach { add("$file lacks the approved rule '$it'. Restore it.") }
                (found - approved).forEach { add("$file has the unapproved rule '$it'. Remove it.") }
            }
        }
    }

    /** Every version of the `@xml/` resource [reference], also for qualified directories such as `xml-v31`. */
    private fun xmlResources(reference: String): List<File> {
        if (!reference.startsWith("@xml/")) return emptyList()
        return resources.get().flatten().map { it.asFile }.flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.isDirectory && (it.name == "xml" || it.name.startsWith("xml-")) }
            .map { File(it, reference.removePrefix("@xml/") + ".xml") }.filter { it.isFile }
    }

    /** Each innermost element as the elements above it, its name, its attributes and its text, without the root. */
    private fun Element.leaves(path: String = ""): Set<String> = children().flatMap { child ->
        val attributes = (0 until child.attributes.length).map { child.attributes.item(it) }
            .map { "${it.nodeName}=${it.nodeValue}" }.sorted()
        val text = child.textContent.trim().takeIf { child.children().isEmpty() }.orEmpty()
        val name = (listOf(path, child.tagName) + attributes + text).filter { it.isNotEmpty() }.joinToString(" ")
        child.leaves(name).ifEmpty { setOf(name) }
    }.toSet()

    /** An authority or permission that everyday could own would block one of the two installations. */
    private fun namespaceViolations(manifest: Element, application: Element): List<String> {
        val authorities = application.children().filter { it.tagName == "provider" }.flatMap { provider ->
            provider.android("authorities").split(';').map { "Provider ${provider.android("name")} authority" to it.trim() }
        }
        val permissions = manifest.children().filter { it.tagName.startsWith("permission") }
            .map { "Declared ${it.tagName}" to it.android("name") }
        return (authorities + permissions).filter { (_, name) -> EVERYDAY_NAMESPACE.matches(name) }.map { (what, name) ->
            "$what '$name' is in the everyday namespace. Build it from \${applicationId}."
        }
    }

    private fun buildConfigViolations(everyday: Boolean) = buildList {
        val values = buildConfigValues.get()
        fun expect(field: String, expected: String) {
            if (values[field] != expected) add("BuildConfig.$field is ${values[field]}, expected $expected for this channel.")
        }
        expect("BUILD_CHANNEL", if (everyday) "\"everyday\"" else "\"dev\"")
        expect("ACCOUNTS_ENABLED", "true")
        if (everyday) {
            expect("BACKEND_BASE_URL", "\"https://dayflow-api.mihaylov.io\"")
            val id = values["GOOGLE_SERVER_CLIENT_ID"]?.trim('"')
            if (id == null || !Regex("""(\d+(-[A-Za-z0-9_-]+)?\.apps\.googleusercontent\.com)?""").matches(id)) {
                add("Invalid Google Web client ID")
            }
        } else if (!DEV_BACKEND.containsMatchIn(values["BACKEND_BASE_URL"].orEmpty().trim('"'))) {
            add("BuildConfig.BACKEND_BASE_URL is neither https nor http to the emulator host (dayflow.dev.backendUrl).")
        }
    }

    /** The label's text by values directory, so a translation cannot rename the app either. */
    private fun resolveLabel(label: String): Map<String, String> {
        if (!label.startsWith("@string/")) return mapOf("the manifest" to label)
        val texts = linkedMapOf<String, String>()
        resources.get().forEach { layer ->
            layer.map { it.asFile }.flatMap { it.listFiles().orEmpty().toList() }
                .filter { it.isDirectory && (it.name == "values" || it.name.startsWith("values-")) }
                .forEach { values ->
                    values.listFiles { file -> file.extension == "xml" }.orEmpty().flatMap { parse(it).children() }
                        .firstOrNull { it.tagName == "string" && it.getAttribute("name") == label.removePrefix("@string/") }
                        ?.let { texts.putIfAbsent(values.name, it.textContent.trim()) }
                }
        }
        return if ("values" in texts) texts else emptyMap()
    }

    /** The filter's entries, for example "action android.intent.action.VIEW" or "data host=a scheme=b". */
    private fun Element.filterEntries(): Set<String> = children().map { entry ->
        val attributes = (0 until entry.attributes.length).map { entry.attributes.item(it) }
            .filter { it.namespaceURI == ANDROID }
            .map { if (it.localName == "name") it.nodeValue else "${it.localName}=${it.nodeValue}" }
        "${entry.tagName} ${attributes.sorted().joinToString(" ")}"
    }.toSet()

    private fun parse(file: File): Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement

    private fun Element.children(): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

    private fun Element.android(name: String): String = getAttributeNS(ANDROID, name)

    private fun Element.hasAndroid(name: String): Boolean = hasAttributeNS(ANDROID, name)

    /** What is approved for one component. Each filter is the set of its entries, so their order does not matter. */
    private class Approved(val exported: Boolean, val permission: String = "", val filters: Set<Set<String>> = emptySet())

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val INTERNET = "android.permission.INTERNET"
        const val BASELINE = "Extending the approved baseline needs the owner's approval."
        const val HOW_TO_REMOVE = "Declare the dependency that adds it with devImplementation, or remove it in the " +
            "everyday manifest with tools:node=\"remove\". $BASELINE"
        val COMPONENT_TAGS = setOf("activity", "activity-alias", "service", "receiver", "provider")
        val EVERYDAY_NAMESPACE = Regex("""app\.dayflow(?!\.dev(\.|$))(\..*)?""")

        val OTHER_ENGINE = Regex("""^(io\.ktor:ktor-client-(okhttp|cio|java|jetty|apache|curl|darwin|winhttp|mock)|com\.squareup\.okhttp)""")
        val DEV_BACKEND = Regex("^(https://|http://10\\.0\\.2\\.2(:\\d+)?(/|$))")

        // Dev's approved rules (V3-14, P-90), as leaves() reads them.
        const val HTTPS_ONLY = "base-config cleartextTrafficPermitted=false trust-anchors certificates src=system"
        val NETWORK_CONFIG = setOf(
            HTTPS_ONLY,
            "domain-config cleartextTrafficPermitted=true domain includeSubdomains=false 10.0.2.2",
        )
        val EXCLUDED = setOf(
            "exclude domain=database path=.",
            "exclude domain=sharedpref path=.",
            "exclude domain=file path=.",
            "exclude domain=file path=sync/",
            "exclude domain=root path=no_backup/",
            "exclude domain=root path=no_backup/account/",
            "exclude domain=root path=no_backup/restore/",
        )

        // The approved everyday baseline: connected staging.
        val APPROVED_PERMISSIONS = setOf(
            INTERNET,
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.WAKE_LOCK",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.USE_BIOMETRIC",
            "android.permission.USE_FINGERPRINT",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.SCHEDULE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "app.dayflow.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        )

        val APPROVED_COMPONENTS = mapOf(
            "activity androidx.credentials.playservices.controllers.identityauth.HiddenActivity" to Approved(false),
            "activity androidx.credentials.playservices.controllers.identitycredentials.IdentityCredentialApiHiddenActivity" to Approved(false),
            "service androidx.credentials.playservices.CredentialProviderMetadataHolder" to Approved(false),
            "activity com.google.android.gms.auth.api.signin.internal.SignInHubActivity" to Approved(false),
            "activity com.google.android.gms.common.api.GoogleApiActivity" to Approved(false),
            "service com.google.android.gms.auth.api.signin.RevocationBoundService" to Approved(
                true, "com.google.android.gms.auth.api.signin.permission.REVOCATION_NOTIFICATION"),
            "service androidx.work.impl.background.systemjob.SystemJobService" to Approved(true, "android.permission.BIND_JOB_SERVICE"),
            "service androidx.work.impl.foreground.SystemForegroundService" to Approved(false),
            "receiver androidx.work.impl.utils.ForceStopRunnable\$BroadcastReceiver" to Approved(false),
            "receiver androidx.work.impl.background.systemalarm.RescheduleReceiver" to Approved(
                false, filters = setOf(setOf("action android.intent.action.BOOT_COMPLETED"))),
            "receiver androidx.work.impl.diagnostics.DiagnosticsReceiver" to Approved(
                true, "android.permission.DUMP", setOf(setOf("action androidx.work.diagnostics.REQUEST_DIAGNOSTICS"))),
            "activity app.dayflow.MainActivity" to Approved(
                exported = true,
                filters = setOf(setOf("action android.intent.action.MAIN", "category android.intent.category.LAUNCHER")),
            ),
            "receiver app.dayflow.reminder.ReminderAlarmReceiver" to Approved(exported = false),
            "receiver app.dayflow.reminder.ReminderRescheduleReceiver" to Approved(
                exported = true,
                filters = setOf(
                    setOf(
                        "action android.intent.action.BOOT_COMPLETED",
                        "action android.intent.action.MY_PACKAGE_REPLACED",
                        "action android.intent.action.TIMEZONE_CHANGED",
                        "action android.intent.action.TIME_SET",
                        "action android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
                    ),
                ),
            ),
            "receiver androidx.profileinstaller.ProfileInstallReceiver" to Approved(
                exported = true,
                permission = "android.permission.DUMP",
                filters = setOf(
                    setOf("action androidx.profileinstaller.action.INSTALL_PROFILE"),
                    setOf("action androidx.profileinstaller.action.SKIP_FILE"),
                    setOf("action androidx.profileinstaller.action.SAVE_PROFILE"),
                    setOf("action androidx.profileinstaller.action.BENCHMARK_OPERATION"),
                ),
            ),
            "service androidx.room.MultiInstanceInvalidationService" to Approved(exported = false),
            "provider androidx.startup.InitializationProvider" to Approved(exported = false),
        )
        val APPROVED_INITIALIZERS = setOf(
            "androidx.work.WorkManagerInitializer",
            "androidx.emoji2.text.EmojiCompatInitializer",
            "androidx.lifecycle.ProcessLifecycleInitializer",
            "androidx.profileinstaller.ProfileInstallerInitializer",
        )
    }
}

val checkMergedManifests = tasks.register("checkMergedManifests") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Checks the merged manifest and channel configuration of every variant."
}
// `lint` covers only the default variant (everydayDebug); dev has its own sources and manifest.
tasks.named("check") { dependsOn(checkMergedManifests, "lintDevDebug") }

androidComponents.onVariants { variant ->
    val buildConfigFields = checkNotNull(variant.buildConfigFields) { "buildConfig must stay enabled" }
    if (variant.flavorName == "dev") {
        // Lazy, so an invalid URL fails dev builds only and the value never reaches everyday.
        buildConfigFields.put("BACKEND_BASE_URL", devBackendUrl.map { BuildConfigField("String", "\"$it\"", null) })
        buildConfigFields.put("GOOGLE_SERVER_CLIENT_ID", devGoogleClientId.map { BuildConfigField("String", "\"$it\"", null) })
    } else {
        val client = providers.gradleProperty("dayflow.everyday.googleServerClientId").orElse("").map {
            require(Regex("""(\d+(-[A-Za-z0-9_-]+)?\.apps\.googleusercontent\.com)?""").matches(it)) { "Invalid Google Web client ID" }
            BuildConfigField("String", "\"$it\"", null)
        }
        buildConfigFields.put("GOOGLE_SERVER_CLIENT_ID", client)
    }

    val variantName = variant.name.replaceFirstChar { it.uppercase() }
    val checkManifest = tasks.register<CheckMergedManifest>("check${variantName}MergedManifest") {
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        description = "Checks the merged manifest and channel configuration of the ${variant.name} variant."
        channel.set(variant.flavorName)
        mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        variant.sources.res?.let { resources.set(it.all) }
        buildConfigValues.set(buildConfigFields.map { fields -> fields.mapValues { it.value.value.toString() } })
        runtimeModules.set(
            variant.runtimeConfiguration.incoming.resolutionResult.rootComponent.map { root ->
                val seen = linkedSetOf<ResolvedComponentResult>()
                val queue = ArrayDeque(listOf(root))
                while (queue.isNotEmpty()) {
                    val component = queue.removeFirst()
                    if (seen.add(component)) {
                        component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { queue.add(it.selected) }
                    }
                }
                seen.mapNotNull { (it.id as? ModuleComponentIdentifier)?.displayName }.toSet()
            },
        )
        marker.set(layout.buildDirectory.file("reports/checkMergedManifest/${variant.name}.txt"))
    }
    checkMergedManifests.configure { dependsOn(checkManifest) }
    // Packaging waits for the check, so a violating APK or bundle is never produced, assembled or installed.
    val guarded = setOf("package$variantName", "package${variantName}Bundle", "assemble$variantName", "install$variantName")
    tasks.named { it in guarded }.configureEach { dependsOn(checkManifest) }
}
