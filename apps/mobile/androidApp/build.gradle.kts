import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.BuildConfigField
import java.net.URI
import java.net.URISyntaxException
import javax.xml.parsers.DocumentBuilderFactory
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
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        buildConfig = true
    }

    // Build channels (D-194, docs/V3_SPEC.md section 8). They exist only in this module. A dependency that adds
    // manifest components or INTERNET (WorkManager, Credential Manager, Ktor) is declared with devImplementation.
    flavorDimensions += "channel"
    productFlavors {
        // The owner's installed offline planner: application ID, name, icon and signing stay as they were.
        create("everyday") {
            dimension = "channel"
            isDefault = true
            buildConfigField("String", "BUILD_CHANNEL", "\"everyday\"")
            buildConfigField("boolean", "ACCOUNTS_ENABLED", "false")
            buildConfigField("String", "BACKEND_BASE_URL", "\"\"")
        }
        // Installs beside everyday with its own data. BACKEND_BASE_URL is set in onVariants below.
        create("dev") {
            dimension = "channel"
            applicationIdSuffix = ".dev"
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
}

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
    if (uri.rawQuery != null || uri.rawFragment != null) reject("it must not contain a query or fragment")
    return value
}

// The default is the backend's default port on the development machine, as an Android emulator reaches it.
val devBackendUrl: Provider<String> = providers.gradleProperty("dayflow.dev.backendUrl")
    .orElse("http://10.0.2.2:3000")
    .map { requireBackendUrl(it) }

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
            if (everyday) addAll(networkConfigViolations(application)) else addAll(namespaceViolations(manifest, application))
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
    }

    private fun permissionViolations(manifest: Element, everyday: Boolean) = buildList {
        // uses-permission and uses-permission-sdk-23.
        val used = manifest.children().filter { it.tagName.startsWith("uses-permission") }.map { it.android("name") }.toSet()
        if (!everyday) {
            if (INTERNET !in used) add("$INTERNET is missing. Declare it in androidApp/src/dev/AndroidManifest.xml.")
            return@buildList
        }
        if (INTERNET in used) {
            add(
                "$INTERNET is present. The everyday app stays offline until the activation gate V3-19 (P-87, D-166). " +
                    "Declare the dependency that adds it with devImplementation, or remove the permission in the " +
                    "everyday manifest with tools:node=\"remove\".",
            )
        }
        (used - APPROVED_PERMISSIONS - INTERNET).forEach { add("Unapproved permission $it. $HOW_TO_REMOVE") }
        (APPROVED_PERMISSIONS - used).forEach { add("Approved permission $it is missing. Restore its declaration or dependency.") }
    }

    private fun componentViolations(application: Element, everyday: Boolean) = buildList {
        val components = application.children().filter { it.tagName in COMPONENT_TAGS }
        val found = components.associate { "${it.tagName} ${it.android("name")}" to (it.android("exported") == "true") }
        APPROVED_COMPONENTS.forEach { (component, exported) ->
            when (found[component]) {
                null -> add("Approved component $component is missing. Restore its declaration or dependency.")
                exported -> Unit
                else -> add("Component $component has android:exported=\"${!exported}\", approved \"$exported\". Restore it.")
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

    private fun networkConfigViolations(application: Element) =
        listOf("usesCleartextTraffic", "networkSecurityConfig").filter { application.hasAndroid(it) }.map {
            "android:$it is set. The everyday app has no network until V3-19 (P-87, D-166); move it to the dev manifest."
        }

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
        expect("ACCOUNTS_ENABLED", if (everyday) "false" else "true")
        if (everyday) {
            expect("BACKEND_BASE_URL", "\"\"")
        } else if (values["BACKEND_BASE_URL"].orEmpty().trim('"').isEmpty()) {
            add("BuildConfig.BACKEND_BASE_URL is empty, expected the dev backend URL (dayflow.dev.backendUrl).")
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

    private fun parse(file: File): Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement

    private fun Element.children(): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

    private fun Element.android(name: String): String = getAttributeNS(ANDROID, name)

    private fun Element.hasAndroid(name: String): Boolean = hasAttributeNS(ANDROID, name)

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val INTERNET = "android.permission.INTERNET"
        const val HOW_TO_REMOVE = "Declare the dependency that adds it with devImplementation, or remove it in the " +
            "everyday manifest with tools:node=\"remove\". Extending the approved baseline needs the owner's approval."
        val COMPONENT_TAGS = setOf("activity", "activity-alias", "service", "receiver", "provider")
        val EVERYDAY_NAMESPACE = Regex("""app\.dayflow(?!\.dev(\.|$))(\..*)?""")

        // The approved everyday baseline: the merged manifest before the build channels (2026-12-27).
        val APPROVED_PERMISSIONS = setOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.SCHEDULE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "app.dayflow.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        )

        /** Component to its approved exported state. */
        val APPROVED_COMPONENTS = mapOf(
            "activity app.dayflow.MainActivity" to true,
            "receiver app.dayflow.reminder.ReminderAlarmReceiver" to false,
            "receiver app.dayflow.reminder.ReminderRescheduleReceiver" to true,
            "receiver androidx.profileinstaller.ProfileInstallReceiver" to true,
            "service androidx.room.MultiInstanceInvalidationService" to false,
            "provider androidx.startup.InitializationProvider" to false,
        )
        val APPROVED_INITIALIZERS = setOf(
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
tasks.named("check") { dependsOn(checkMergedManifests) }

androidComponents.onVariants { variant ->
    val buildConfigFields = checkNotNull(variant.buildConfigFields) { "buildConfig must stay enabled" }
    if (variant.flavorName == "dev") {
        // Lazy, so an invalid URL fails dev builds only and the value never reaches everyday.
        buildConfigFields.put("BACKEND_BASE_URL", devBackendUrl.map { BuildConfigField("String", "\"$it\"", null) })
    }

    val variantName = variant.name.replaceFirstChar { it.uppercase() }
    val checkManifest = tasks.register<CheckMergedManifest>("check${variantName}MergedManifest") {
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        description = "Checks the merged manifest and channel configuration of the ${variant.name} variant."
        channel.set(variant.flavorName)
        mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        variant.sources.res?.let { resources.set(it.all) }
        buildConfigValues.set(buildConfigFields.map { fields -> fields.mapValues { it.value.value.toString() } })
        marker.set(layout.buildDirectory.file("reports/checkMergedManifest/${variant.name}.txt"))
    }
    checkMergedManifests.configure { dependsOn(checkManifest) }
    // Packaging waits for the check, so a violating APK or bundle is never produced, assembled or installed.
    val guarded = setOf("package$variantName", "package${variantName}Bundle", "assemble$variantName", "install$variantName")
    tasks.named { it in guarded }.configureEach { dependsOn(checkManifest) }
}
