plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.vedanth.film24a"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vedanth.film24a"
        minSdk = 29
        targetSdk = 35
        versionCode = 4
        versionName = "0.4"
        manifestPlaceholders["appLabel"] = "24A"
    }
    buildTypes {
        // Installs next to the real app (own id, recipes and storage), so a new version can be tried without touching it.
        create("beta") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta"
            manifestPlaceholders["appLabel"] = "24A β"
            matchingFallbacks += "debug"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // Compress dex inside the APK: halves the sideload file (phone uploads cap at ~30MB). Installs a touch slower.
    packaging { dex { useLegacyPackaging = true } }
}

dependencies {
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-extensions:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    val media3 = "1.8.0"
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    testImplementation("junit:junit:4.13.2")
}

// `./gradlew dist` -> dist/24a.apk (updates the installed app); `distBeta` -> dist/24a-beta.apk (installs beside it).
for ((task, type, apk) in listOf(Triple("dist", "debug", "24a"), Triple("distBeta", "beta", "24a-beta"))) {
    tasks.register<Copy>(task) {
        dependsOn("assemble${type.replaceFirstChar { it.uppercase() }}")
        from(layout.buildDirectory.file("outputs/apk/$type/app-$type.apk"))
        into(rootProject.layout.projectDirectory.dir("dist"))
        rename { "$apk.apk" }
    }
}
