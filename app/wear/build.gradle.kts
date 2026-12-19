plugins { alias(libs.plugins.android.application) }
setupCommon()
android {
    namespace = "wegisk.wear"
    defaultConfig {
        applicationId = "io.github.wohdek21.wegisk"
        minSdk = 30
        targetSdk = 35
        versionCode = providers.gradleProperty("wegiskCode").orNull?.toInt() ?: 1
        versionName = "0.1.$versionCode"
    }
}
dependencies {
    implementation(project(":link"))
    implementation(libs.libsu.core)
}
