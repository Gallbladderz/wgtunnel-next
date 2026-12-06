import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.BuildConfigField
import com.android.build.api.variant.FilterConfiguration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.grgit)
    alias(libs.plugins.licensee)
    alias(libs.plugins.aboutlibraries)
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

licensee {
    allowedLicenses().forEach { allow(it) }
    allowedLicenseUrls().forEach { allowUrl(it) }
    allowDependency("com.github.T8RIN.QuickieExtended", "quickie-foss", "1.19.0") {
        because("The 1.19.0 source LICENSE is MIT and JitPack omits the license metadata")
        allow("MIT")
    }

    allowDependency("com.github.topjohnwu.libsu", "core", "6.0.0") {
        because("FOSS library, but JitPack doesn't publish license metadata")
        allow("Apache-2.0")
    }
}

configure<ApplicationExtension> {
    namespace = Constants.APP_ID
    compileSdk {
        version =
            release(libs.versions.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
            }
    }

    androidResources { generateLocaleConfig = true }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // fix okhttp proguard issue
    packaging { resources { pickFirsts.add("okhttp3/internal/publicsuffix/publicsuffixes.gz") } }

    splits {
        abi {
            val noSplits = providers.gradleProperty("noSplits").isPresent
            isEnable = !noSplits
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = !noSplits
        }
    }

    defaultConfig {
        buildConfigField("String", "GEO_ROUTING_POC_RULES", "\"\"")
        buildConfigField("boolean", "GEO_ROUTING_ENABLED", "false")
        manifestPlaceholders["remoteActionPrefix"] = Constants.APP_ID
        buildConfigField("String", "REMOTE_ACTION_PREFIX", "\"${Constants.APP_ID}\"")
        applicationId = Constants.APP_ID
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = libs.versions.versionCode.get().toInt()
        versionName = libs.versions.versionName.get()

        experimentalProperties["android.experimental.disableGitVersion"] = true

        sourceSets {
            getByName("main").assets.directories += rootProject.file("LICENSES").path
            getByName("debug").assets.directories += "$projectDir/schemas"
        }

        val languagesProvider = project.languageListProvider()
        val languagesArray = buildLanguagesArray(languagesProvider.get())
        buildConfigField("String[]", "LANGUAGES", "new String[]{ $languagesArray }")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    val releaseStorePath = System.getenv("KEY_STORE_PATH")
    val releaseStorePassword =
        LocalProperties.get("SIGNING_STORE_PASSWORD") ?: System.getenv("SIGNING_STORE_PASSWORD")
    val releaseKeyAlias = LocalProperties.get("SIGNING_KEY_ALIAS") ?: System.getenv("SIGNING_KEY_ALIAS")
    val releaseKeyPassword =
        LocalProperties.get("SIGNING_KEY_PASSWORD") ?: System.getenv("SIGNING_KEY_PASSWORD")
    val releaseSigning = listOf(releaseStorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    require(releaseSigning.all { it.isNullOrBlank() } || releaseSigning.none { it.isNullOrBlank() }) {
        "Provide the keystore path, alias and both passwords together for a signed release."
    }

    signingConfigs {
        if (releaseSigning.none { it.isNullOrBlank() }) create(Constants.RELEASE) {
            storeFile = file(requireNotNull(releaseStorePath))
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }

    buildTypes {
        packaging.jniLibs.keepDebugSymbols.addAll(
            listOf("libwg-go.so", "libwg-quick.so", "libwg.so"),
        )

        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName(Constants.RELEASE)
        }

        debug {
            buildConfigField("boolean", "GEO_ROUTING_ENABLED", "true")
            val routingRules = providers.gradleProperty("geoRoutingPocRules").orElse("").get()
            require(routingRules.length <= 2048 && routingRules.matches(Regex("[A-Za-z0-9=:.,/ ]*"))) {
                "Invalid geoRoutingPocRules"
            }
            buildConfigField("String", "GEO_ROUTING_POC_RULES", "\"$routingRules\"")
            applicationIdSuffix = ".debug"
            resValue("string", "app_name", "WG Tunnel Next Debug")
            isDebuggable = true
        }

        create("geoCandidate") {
            initWith(getByName(Constants.RELEASE))
            matchingFallbacks += Constants.RELEASE
            applicationIdSuffix = ".georc"
            signingConfig = signingConfigs.getByName("debug")
            resValue("string", "app_name", "WG Tunnel Next Geo Candidate")
            buildConfigField("boolean", "GEO_ROUTING_ENABLED", "true")
        }

        create(Constants.NIGHTLY) {
            initWith(buildTypes.getByName(Constants.RELEASE))
            applicationIdSuffix = ".nightly"
            resValue("string", "app_name", "WG Tunnel Next Nightly")
        }
    }

    flavorDimensions.add("type")
    productFlavors {
        create("next") {
            dimension = "type"
            applicationId = "com.gallbladderz.wgtunnelnext"
            versionName = "1.0.0-beta.1"
            versionCode = 51001
            buildConfigField("boolean", "GEO_ROUTING_ENABLED", "true")
            buildConfigField("String", "FLAVOR", "\"next\"")
        }
        create("fdroid") {
            dimension = "type"
            buildConfigField("String", "FLAVOR", "\"fdroid\"")
        }
        create("google") {
            dimension = "type"
            buildConfigField("String", "FLAVOR", "\"google\"")
        }
        create("standalone") {
            dimension = "type"
            buildConfigField("String", "FLAVOR", "\"standalone\"")
        }
    }

    compileOptions { isCoreLibraryDesugaringEnabled = true }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

androidComponents {
    // The test-signed candidate uses the flavor without the upstream APK updater.
    beforeVariants(selector().withBuildType("geoCandidate")) { variant ->
        variant.enable = variant.productFlavors.any { it.second == "fdroid" }
    }
    beforeVariants(selector().withBuildType(Constants.NIGHTLY).withFlavor("type" to "next")) {
        it.enable = false
    }
    onVariants(selector().withFlavor("type" to "next")) { variant ->
        val buildConfigFields = checkNotNull(variant.buildConfigFields)
        variant.manifestPlaceholders.put("remoteActionPrefix", variant.applicationId)
        buildConfigFields.put(
            "REMOTE_ACTION_PREFIX",
            variant.applicationId.map { BuildConfigField("String", "\"$it\"", null) },
        )
    }
    onVariants { variant ->
        val isNightly = project.isNightlyBuild()

        if (isNightly) {
            variant.outputs.forEach { output ->
                output.versionCode.set(output.versionCode.get() + project.getVersionCodeIncrement())

                val currentVersion = output.versionName.get()
                val nextVersion = bumpToNextPatchVersion(currentVersion)
                val gitHash = project.getGitCommitHash()

                output.versionName.set("$nextVersion-nightly+git.$gitHash")
            }
        }

        val abiNameMap =
            mapOf(
                "armeabi-v7a" to "armv7",
                "arm64-v8a" to "arm64",
                "x86" to "x86",
                "x86_64" to "x64",
            )

        variant.outputs.forEach { output ->
            val abi =
                output.filters
                    .find { it.filterType == FilterConfiguration.FilterType.ABI }
                    ?.identifier
            val flavorName = variant.productFlavors.joinToString("-") { it.second }
            val versionName = output.versionName.get()
            val artifactName =
                if (flavorName == "next") "wgtunnel-next" else "${Constants.APP_NAME}-$flavorName"
            val baseFileName = "$artifactName-v$versionName"

            val outputFileName =
                if (!abi.isNullOrEmpty()) {
                    val shortAbiName = abiNameMap.getOrDefault(abi, abi)
                    "${baseFileName}-${shortAbiName}.apk"
                } else {
                    "${baseFileName}.apk"
                }

            output.outputFileName.set(outputFileName)
        }
    }
}

dependencies {
    implementation(project(":logcatter"))
    implementation(project(":networkmonitor"))
    implementation(libs.bundles.wgtunnel.core)

    // Core foundations
    implementation(libs.bundles.androidx.core.full)
    implementation(libs.bundles.androidx.lifecycle.core)
    implementation(libs.bundles.androidx.appcompat)
    implementation(libs.bundles.androidx.storage)

    // Compose setup
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.bundles.androidx.compose.ui)
    implementation(libs.bundles.androidx.compose.material)
    implementation(libs.androidx.activity.compose)

    // Navigation
    implementation(libs.bundles.androidx.navigation3)
    implementation(libs.bundles.navigation.lifecycle)

    // Material and icons
    implementation(libs.bundles.google.material)
    implementation(libs.bundles.material.icons)

    // Database
    implementation(libs.bundles.androidx.room)
    implementation(libs.bundles.androidx.datastore)
    ksp(libs.androidx.room.compiler)

    implementation(libs.bundles.androidx.work)

    // Networking and serialization
    implementation(libs.bundles.ktor.client)
    implementation(libs.bundles.kotlinx.serialization)
    implementation(libs.ipaddress)

    // State management
    implementation(libs.bundles.orbit.mvi)

    // Shizuku
    implementation(libs.bundles.shizuku)

    // UI utilities
    implementation(libs.bundles.ui.utilities)
    implementation(libs.sonner)
    implementation(libs.aboutlibraries.compose)

    // Misc utilities
    implementation(libs.bundles.misc.utilities)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    // Accompanist
    implementation(libs.bundles.accompanist)

    // Lifecycle Compose
    implementation(libs.lifecycle.runtime.compose)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.work.testing)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.manifest)

    debugImplementation(libs.leakcanary.android)

    // DI
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.koin.android)
    implementation(libs.koin.compose.viewmodel)
    implementation(libs.koin.androidx.compose)
    implementation(libs.koin.androidx.navigation)
    implementation(libs.koin.lazy)
    implementation(libs.koin.worker)
}

// https://gist.github.com/obfusk/61046e09cee352ae6dd109911534b12e#fix-proposed-by-linsui-disable-baseline-profiles
tasks.configureEach {
    if (name.contains("ArtProfile")) {
        enabled = false
    }
}
