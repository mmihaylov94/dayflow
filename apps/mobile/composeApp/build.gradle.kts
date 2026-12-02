import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    android {
        namespace = "app.dayflow.composeapp"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        // Compiles and runs commonTest on the JVM host (testAndroidHostTest).
        withHostTest {}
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
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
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
tasks.named("check") { dependsOn(checkSharedSources) }
