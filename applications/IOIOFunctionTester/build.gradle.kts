plugins {
    id("com.android.application")
}

android {
    namespace = "ioio.examples.functiontester"

    defaultConfig {
        minSdk = 21
        compileSdk = 34
        targetSdk = 34

        versionCode = getGitCommitCount()
        versionName = getTag()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":IOIOLibAndroidBluetooth"))
    implementation(project(":IOIOLibAndroidAccessory"))
    implementation(project(":IOIOLibAndroidDevice"))

    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.fragment:fragment-ktx:1.6.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.7.0")
}
