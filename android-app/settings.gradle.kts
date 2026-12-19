pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "HhAutoApply"

include(":core")

// Модуль :app собирается только там, где есть Android SDK (GitHub Actions, Android Studio).
// Без SDK (например, в облачной песочнице) собирается и тестируется только :core.
val hasAndroidSdk = System.getenv("ANDROID_HOME") != null ||
    System.getenv("ANDROID_SDK_ROOT") != null ||
    file("local.properties").exists()
if (hasAndroidSdk) include(":app")
