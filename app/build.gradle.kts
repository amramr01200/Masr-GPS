plugins { id("com.android.application") }
android {
    namespace = "ai.infinall.masrgps"
    compileSdk = 35
    defaultConfig {
        applicationId = "ai.infinall.masrgps"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }
    buildTypes {
        release { isMinifyEnabled = false }
        debug { isDebuggable = true }
    }
}
dependencies { implementation("org.osmdroid:osmdroid-android:6.1.20") }
