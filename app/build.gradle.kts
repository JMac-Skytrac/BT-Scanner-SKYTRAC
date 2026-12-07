plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.parcelize")
}

val gitHash = providers.exec {
    commandLine("git", "rev-parse", "--short=7", "HEAD")
}.standardOutput.asText.get().trim()

val processedAssetsDir = layout.buildDirectory.dir("processed-assets")

val isBuildingBundle = gradle.startParameter.taskNames.any {
    it.lowercase().contains("bundle")
}

tasks.register<Copy>("processAssets") {
    filteringCharset = "UTF-8"
    from("src/main/assets") { exclude("**/*.layout") }
    from("src/main/assets") {
        include("**/*.layout")
        filter { line: String ->
            line.takeUnless { it.startsWith("##") || it.isBlank() }
        }
    }
    into(processedAssetsDir)
}

tasks.matching {
    val n = it.name.lowercase()
    (n.startsWith("merge") && n.endsWith("assets")) || n.contains("lint")
}.configureEach {
    dependsOn("processAssets")
}

kotlin {
    jvmToolchain(11)
}

// SKYTRAC builds (see SKYTRAC.md). The GitHub workflow passes the build number and repo and sets the
// signing key; on a PC none of these are set and builds get the ".skytrac.dev" ID instead.
val skytracBuildNumber = (findProperty("buildNumber") as String?)?.toIntOrNull()
val skytracUpdateRepo = (findProperty("updateRepo") as String?) ?: "JMac-Skytrac/BT-Scanner-SKYTRAC"
val skytracKeystore = System.getenv("SKYTRAC_KEYSTORE")?.takeIf { it.isNotBlank() && file(it).exists() }
val skytracKeyPassword = System.getenv("SKYTRAC_KEYSTORE_PASSWORD") ?: ""

android {
    namespace = "dev.fabik.bluetoothhid"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.fabik.bluetoothhid"
        minSdk = 28
        targetSdk = 37
        versionCode = skytracBuildNumber ?: 61
        versionName = "2.3.3"

        buildConfigField("String", "GIT_COMMIT_HASH", "\"$gitHash\"")
        buildConfigField("String", "UPDATE_REPO", "\"\"")   // SKYTRAC: set only in the skytrac build

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = false
        }
    }

    androidResources {
        generateLocaleConfig = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // SKYTRAC: the GitHub workflow's permanent signing key (never in the repo).
    signingConfigs {
        if (skytracKeystore != null) create("skytrac") {
            storeFile = file(skytracKeystore)
            storePassword = skytracKeyPassword
            keyAlias = "skytrac"
            keyPassword = skytracKeyPassword
        }
    }

    buildTypes {
        // SKYTRAC: PC test build. Installs beside the official app and the GitHub build; no updates.
        getByName("debug") {
            applicationIdSuffix = ".skytrac.dev"
            versionNameSuffix = "-skytrac-dev"
            manifestPlaceholders["appLabel"] = "BT Scanner SKYTRAC DEV"
        }
        getByName("release") {
            isShrinkResources = true
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
        // SKYTRAC: the build GitHub publishes. Shrunk like release; with the permanent key it is
        // "BT Scanner SKYTRAC" with in-app updates, without it (a PC) the DEV ID and no updates.
        create("skytrac") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            versionNameSuffix = "-skytrac"
            if (skytracKeystore != null) {
                applicationIdSuffix = ".skytrac"
                signingConfig = signingConfigs.getByName("skytrac")
                manifestPlaceholders["appLabel"] = "BT Scanner SKYTRAC"
                buildConfigField("String", "UPDATE_REPO", "\"$skytracUpdateRepo\"")
            } else {
                applicationIdSuffix = ".skytrac.dev"
                manifestPlaceholders["appLabel"] = "BT Scanner SKYTRAC DEV"
            }
        }
    }

    splits {
        abi {
            // split abi not supported for bundles
            isEnable = !isBuildingBundle

            reset()
            include("x86", "x86_64", "armeabi-v7a", "arm64-v8a")

            isUniversalApk = true
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "DebugProbesKt.bin"
        }
    }

    sourceSets {
        getByName("main") {
            assets.setSrcDirs(listOf(processedAssetsDir))
        }
        // SKYTRAC: debug shares the skytrac manifest changes (src/skytrac/AndroidManifest.xml).
        getByName("debug") {
            manifest.srcFile("src/skytrac/AndroidManifest.xml")
        }
    }
}

configurations.all {
    exclude(group = "androidx.appcompat", module = "appcompat")
}

// Version variables from root project or literals
val compose_ui_version = rootProject.extra["compose_ui_version"] as String
val compose_mat_version = rootProject.extra["compose_mat_version"] as String
val camerax_version = rootProject.extra["camerax_version"] as String
val accomp_version = rootProject.extra["accomp_version"] as String

dependencies {
    implementation("androidx.javascriptengine:javascriptengine:1.1.1")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.activity:activity-compose:$compose_ui_version")

    implementation("androidx.compose.ui:ui-android:$compose_ui_version")
    implementation("androidx.compose.material:material-icons-extended:$compose_mat_version")
    implementation("androidx.compose.runtime:runtime-livedata:$compose_ui_version")
    implementation("androidx.compose.material3:material3:1.4.0")

    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.datastore:datastore-preferences:1.3.0")

    implementation("androidx.camera:camera-core:$camerax_version")
    implementation("androidx.camera:camera-camera2:$camerax_version")
    implementation("androidx.camera:camera-lifecycle:$camerax_version")
    implementation("androidx.camera:camera-view:$camerax_version")
    implementation("androidx.camera:camera-compose:$camerax_version")

    implementation("io.github.zxing-cpp:android:3.2.0")

    implementation("com.google.accompanist:accompanist-permissions:$accomp_version")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.25.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:6.4.0")
    testImplementation("org.robolectric:robolectric:4.18.1")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:$compose_ui_version")

    implementation("androidx.compose.ui:ui-tooling-preview:$compose_ui_version")
    debugImplementation("androidx.compose.ui:ui-tooling:$compose_ui_version")
    debugImplementation("androidx.compose.ui:ui-test-manifest:$compose_ui_version")
}
