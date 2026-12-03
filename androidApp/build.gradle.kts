plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlinSerialization)
}

val androidAppId: String by rootProject.extra
val appName: String by rootProject.extra
val backendUrl: String by rootProject.extra
val projectVersionCode: Int by rootProject.extra
val projectVersionName: String by rootProject.extra
val googleMapsApiKey: String by rootProject.extra
val periodicBookkeepingIntervalHours: Long by rootProject.extra

android {
    namespace = "org.multipaz.wallet.android"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = androidAppId
        resValue("string", "app_name", appName)
        manifestPlaceholders["googleMapsApiKey"] = googleMapsApiKey
        buildConfigField("String", "GOOGLE_MAPS_API_KEY", "\"$googleMapsApiKey\"")
        buildConfigField("long", "PERIODIC_BOOKKEEPING_INTERVAL_HOURS", "${periodicBookkeepingIntervalHours}L")
        manifestPlaceholders["appName"] = appName
        manifestPlaceholders["applinkHost"] = backendUrl.removePrefix("https://").removePrefix("http://")
        minSdk = 29
        targetSdk = 36
        versionCode = projectVersionCode
        versionName = projectVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("devkey") {
            storeFile = file("devkey.keystore")
            storePassword = "devkey"
            keyAlias = "devkey-alias"
            keyPassword = "devkey"
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("devkey")
        }
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("devkey")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets {
        getByName("main") {
            assets.directories.add("../facematcher")
        }
    }
    buildFeatures {
        compose = true
        resValues = true
        buildConfig = true
    }
    androidResources {
        ignoreAssetsPattern = "*.md"
    }
    packaging {
        resources {
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/DEPENDENCIES"
            // Work-around for https://github.com/openwallet-foundation/multipaz/issues/1714#issuecomment-4432798229
            pickFirsts += "values-*/strings.json"
            pickFirsts += "values/strings.json"
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    lint {
        // A string added without its translations is shown in English until they are added.
        warning += "MissingTranslation"
    }
}

configurations.all {
    exclude(group = "com.google.ai.edge.litert", module = "litert-support")
    exclude(group = "com.google.ai.edge.litert", module = "litert-support-api")
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui.text)
    ksp(libs.multipaz.cbor.rpc)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.browser)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.multipaz)
    implementation(libs.multipaz.facenet)
    implementation(libs.multipaz.doctypes)
    implementation(libs.multipaz.utopia)
    implementation(libs.multipaz.dcapi.credman)
    implementation(libs.multipaz.compose)
    implementation(libs.multipaz.longfellow)
    implementation(libs.ktor.client.android)
    implementation(libs.androidx.credentials)
    implementation(libs.play.services.auth)
    implementation(libs.play.services.location)
    implementation(libs.identity.googleid)
    implementation(libs.coil.compose)
    implementation(libs.coil.ktor3)
    implementation(libs.lottie)
    implementation(libs.play.services.coroutines)
    implementation(libs.google.maps.compose)
    implementation(libs.play.services.maps)
    implementation(libs.google.api.client.android)

    implementation(libs.google.api.services.drive)
    implementation(libs.gson)
    implementation(libs.accompanist.drawablepainter)
    implementation(libs.accompanist.permissions)
    implementation(libs.bouncy.castle.bcprov)
    implementation(libs.haze)
    implementation(libs.haze.materials)
    implementation(libs.androidx.camera.core)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}