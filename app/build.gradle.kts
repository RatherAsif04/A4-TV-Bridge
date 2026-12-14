import com.android.build.api.artifact.SingleArtifact
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

plugins {
    id("com.android.application")
}

val isPlayBuild = providers.gradleProperty("playStore")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)
    .get()

abstract class StripPlayDisallowedPermissionsTask : DefaultTask() {
    @get:InputFile
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val updatedManifest: RegularFileProperty

    @TaskAction
    fun strip() {
        val original = mergedManifest.get().asFile.readText(Charsets.UTF_8)
        val stripped = original.replace(
            Regex("""(?m)^\s*<uses-permission\b[^>]*android:name="android\.permission\.REQUEST_INSTALL_PACKAGES"[^>]*/>\s*\r?\n?"""),
            ""
        )
        updatedManifest.get().asFile.writeText(stripped, Charsets.UTF_8)
    }
}

android {
    namespace = "dev.a4tvbridge.independent"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.a4tvbridge.app"
        minSdk = 26
        targetSdk = 36
        versionName = "1.4.7.4"
        versionCode = 23
        buildConfigField("boolean", "IS_PLAY_BUILD", isPlayBuild.toString())
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    androidResources {
        localeFilters += listOf("en")
    }
    buildFeatures { buildConfig = true }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    packaging {
        jniLibs {
            useLegacyPackaging = true
            excludes += setOf("**/x86/**")
        }
        resources {
            excludes += setOf(
                "org/bouncycastle/pqc/**",
                "org/bouncycastle/util/test/**",
                "org/bouncycastle/x509/CertPathReviewerMessages*.properties",
                "org/bouncycastle/pkix/CertPathReviewerMessages*.properties",
                "META-INF/androidx/**",
                "META-INF/*.kotlin_module",
                "META-INF/*.version",
                "META-INF/com.android.tools/**",
                "META-INF/proguard/**",
                "META-INF/CHANGES",
                "META-INF/README.md",
                "META-INF/INDEX.LIST",
                "kotlin-tooling-metadata.json",
                "kotlin/**/*.kotlin_builtins",
                "kotlin/**/*.kotlin_metadata",
                "DebugProbesKt.bin"
            )
            merges += setOf("META-INF/LICENSE", "META-INF/LICENSE.md", "META-INF/NOTICE", "META-INF/DEPENDENCIES")
        }
    }
}

dependencies {
    implementation("androidx.core:core:1.15.0")
    constraints {
        implementation("androidx.annotation:annotation:1.9.1")
        implementation("androidx.collection:collection:1.5.0")
        implementation("androidx.lifecycle:lifecycle-runtime:2.8.7")
        implementation("androidx.profileinstaller:profileinstaller:1.4.0")
    }
    implementation("com.flyfishxu:kadb:2.1.4")
    implementation("org.conscrypt:conscrypt-android:2.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
}

configurations.configureEach { exclude(group = "org.lsposed.hiddenapibypass") }

if (isPlayBuild) {
    androidComponents {
        onVariants { variant ->
            val taskName = "stripPlayPermissions${variant.name.replaceFirstChar { it.uppercaseChar() }}"
            val taskProvider = tasks.register<StripPlayDisallowedPermissionsTask>(taskName)
            variant.artifacts.use(taskProvider)
                .wiredWithFiles(
                    StripPlayDisallowedPermissionsTask::mergedManifest,
                    StripPlayDisallowedPermissionsTask::updatedManifest
                )
                .toTransform(SingleArtifact.MERGED_MANIFEST)
        }
    }
}
