import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

/** Release signing secrets, kept out of version control. */
val releaseSigning: Properties? = rootProject.file("keystore.properties")
    .takeIf { it.isFile }
    ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

android {
    androidResources {
        // Per-app language picker (Android 13+): English and Arabic.
        generateLocaleConfig = true
    }
    namespace = "com.wallet.shortcut"
    compileSdk {
        // Compose 1.13 and AndroidX Core 1.19 need the Android 17 QPR1 (37.1) SDK to compile against.
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.wallet.shortcut"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 34
        targetSdk = 37
        versionCode = 15
        versionName = "2.0.2"
    }

    signingConfigs {
        releaseSigning?.let { props ->
            create("release") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Release key from keystore.properties (git-ignored). Without it (e.g. on CI) the build is
            // debug-signed so it still assembles, but such an APK cannot update a release-signed install.
            signingConfig = if (releaseSigning != null) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("keystore.properties not found: release build is signed with the debug key")
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    lint {
        // Fail the build on new lint errors; existing warnings are tracked, not fatal.
        abortOnError = true
        checkReleaseBuilds = true
        // Promote checks that guard the audit fixes from regressing.
        error += setOf(
            "UnsafeOptInUsageError",
            "CoroutineCreationDuringComposition",
            "FlowOperatorInvokedInComposition",
            "StateFlowValueCalledInComposition",
            "UnrememberedMutableState",
            "UnrememberedAnimatable",
            "RememberReturnType",
            "ProduceStateDoesNotAssignValue",
            "AutoboxingStateCreation",
            "RtlHardcoded",
            "DataExtractionRules"
        )
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2"
                )
            }
        }
    }
}

composeCompiler {
    // Shared stability rules (e.g. immutable model classes from the data layer).
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose_stability.conf"))
    // ./gradlew assembleRelease -PcomposeCompilerReports=true  ->  app/build/compose_compiler/
    if (providers.gradleProperty("composeCompilerReports").orNull == "true") {
        reportsDestination = layout.buildDirectory.dir("compose_compiler")
        metricsDestination = layout.buildDirectory.dir("compose_compiler")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.mlkit.genai.prompt)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.sqlite)
    implementation(libs.androidx.sqlite.framework)
    implementation(libs.sqlcipher.android) { artifact { type = "aar" } }
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.runtime.compose)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    parallel = true
}

ktlint {
    android = true
}
