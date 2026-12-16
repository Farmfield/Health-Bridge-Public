plugins { id("com.android.application") }
val pairingFile = rootProject.file("pairing.local.json").takeIf { it.exists() } ?: rootProject.file("pairing.local.example.json")
val pairing = groovy.json.JsonSlurper().parse(pairingFile) as Map<*, *>

android {
    namespace = "se.farmfield.healthbridge"
    compileSdk = 35
    defaultConfig {
        applicationId = "se.farmfield.healthbridge.public"
        minSdk = 34
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"
        buildConfigField("int", "RELAY_PORT", (pairing["port"] ?: 52841).toString())
    }
    signingConfigs {
        // Distributed releases are signed with a persistent repository keystore supplied by CI secrets.
        val releaseKeystore = System.getenv("HEALTH_BRIDGE_KEYSTORE_PATH")
        if (!releaseKeystore.isNullOrBlank()) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("HEALTH_BRIDGE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("HEALTH_BRIDGE_KEY_ALIAS")
                keyPassword = System.getenv("HEALTH_BRIDGE_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    buildFeatures { buildConfig = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Robolectric fetches its Android runtime jar itself; the Google-hosted Maven Central
            // mirror is less prone to rate limiting on shared CI runners than repo1.maven.org.
            it.systemProperty("robolectric.dependency.repo.id", "google-maven-central")
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("androidx.work:work-runtime:2.10.5")
    implementation("com.nimbusds:nimbus-jose-jwt:9.40")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("org.robolectric:robolectric:4.16.1")
}

android.sourceSets.getByName("main").java.srcDir(rootProject.file("android-ui-shared"))
