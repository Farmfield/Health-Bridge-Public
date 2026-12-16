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
        versionCode = 1
        versionName = "1.0.0"
        buildConfigField("int", "RELAY_PORT", (pairing["port"] ?: 52841).toString())
    }
    buildFeatures { buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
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