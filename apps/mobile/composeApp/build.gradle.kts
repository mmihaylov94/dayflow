import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidxRoom)
}

kotlin {
    // Room's @ConstructedBy needs an expect object; this silences the "expect/actual classes are in Beta" warning.
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "app.dayflow.composeapp"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        // For Google's G (D-230), whose image shared code may neither draw again nor tint.
        androidResources { enable = true }
        // Compiles and runs commonTest on the JVM host (testAndroidHostTest).
        withHostTest {
            // For host tests of Compose screens, which need the resources of Compose itself.
            isIncludeAndroidResources = true
        }
        // Test-only acceptance harness (androidDeviceTest), run manually on a named emulator; never in a production APK.
        // The "test" tree lets it use commonTest's FakeTaskOperations and TestClock.
        withDeviceTestBuilder {
            sourceSetTreeName = "test"
        }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            targetSdk { version = release(libs.versions.android.targetSdk.get().toInt()) }
        }
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.androidx.room.runtime)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.jetbrains.lifecycle.viewmodel.compose)
            // The account client without an engine: an engine comes from the app, in the dev channel only (V3-14).
            implementation(libs.ktor.client.core)
        }
        androidMain.dependencies {
            implementation(libs.androidx.sqlite.framework)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        // Real Room/SQLite tests on the JVM host need an Android Context, which Robolectric provides (test-only).
        getByName("androidHostTest").dependencies {
            implementation(libs.robolectric)
            implementation(libs.androidx.test.core)
            implementation(libs.ktor.client.mock)
            // The real connection of the live two-client tests.
            implementation(libs.ktor.client.android)
            implementation(libs.compose.ui.test.junit4)
            implementation(libs.androidx.activity.compose)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.androidx.test.runner)
            implementation(libs.androidx.test.ext.junit)
            implementation(libs.compose.ui.test.junit4)
            implementation(libs.androidx.activity.compose)
        }
    }
}

// Host tests read the language-independent contract fixtures from disk (never through Node). Declared as an input, so a
// changed fixture reruns them.
val contracts = layout.projectDirectory.dir("../../../packages/contracts")
tasks.withType<Test>().configureEach {
    inputs.dir(contracts.dir("conformance")).withPropertyName("contractFixtures").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(contracts.dir("examples")).withPropertyName("contractExamples").withPathSensitivity(PathSensitivity.RELATIVE)
    // Checks of the whole app read the channels' sources too, for example where they keep something private.
    inputs.dir(layout.projectDirectory.dir("../androidApp/src")).withPropertyName("appSources").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("dayflow.contracts", contracts.asFile.canonicalPath)
    // The live two-client tests run only against a server named here, and are reported as skipped without one.
    val liveBackend = providers.systemProperty("dayflow.live.backend")
    if (liveBackend.isPresent) {
        systemProperty("dayflow.live.backend", liveBackend.get())
        outputs.upToDateWhen { false }
    }
}

// The exported schema JSON is committed so schema changes show up in review.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    add("kspAndroid", libs.androidx.room.compiler)
}

/**
 * Rejects Android SDK references (android.*, dalvik.*) in shared source sets. With Android as the only
 * target the compiler accepts them there, so this text check is the guardrail. It does not detect other
 * platform-only APIs (java.*, Android-only androidx libraries) and is not proof of iOS compatibility.
 */
abstract class CheckSharedSources : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputFile
    abstract val marker: RegularFileProperty

    @TaskAction
    fun scan() {
        // androidx.* stays allowed: Compose Multiplatform's common APIs use that namespace.
        val androidReference = Regex("""(?<![\w.])(?:android|dalvik)\.[a-z]\w*""")
        val violations = sources.asFileTree.matching { include("**/*.kt") }.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                val code = line.substringBefore("//").trim()
                if (code.startsWith("*") || code.startsWith("/*")) return@mapIndexedNotNull null
                androidReference.find(code)?.let { "  ${file.path}:${index + 1}: ${it.value}" }
            }
        }
        if (violations.isNotEmpty()) {
            throw GradleException(
                "Shared source sets must not reference Android SDK packages (android.*, dalvik.*):\n" +
                    violations.joinToString("\n") +
                    "\nMove Android-specific code to composeApp/src/androidMain or the androidApp module " +
                    "and expose it to shared code through an interface or expect/actual declaration.",
            )
        }
        marker.get().asFile.writeText("No Android SDK references in shared source sets.\n")
    }
}

val checkSharedSources = tasks.register<CheckSharedSources>("checkSharedSources") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Fails if non-Android Kotlin source sets reference Android SDK packages."
    sources.from(provider {
        kotlin.sourceSets.filterNot { it.name.startsWith("android") }.map { it.kotlin.sourceDirectories }
    })
    marker.set(layout.buildDirectory.file("reports/checkSharedSources/result.txt"))
}

// Run before every Kotlin compilation in this module, so assemble/install builds fail too, not only `check`.
tasks.withType<KotlinCompilationTask<*>>().configureEach { dependsOn(checkSharedSources) }
tasks.named("check") {
    dependsOn(checkSharedSources)
    // `build` (and so CI) compiles and packages the device-test APK but does not run it.
    dependsOn("assembleAndroidDeviceTest")
}
