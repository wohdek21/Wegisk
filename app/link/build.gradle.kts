plugins { alias(libs.plugins.android.library) }
setupCommon()
android {
    namespace = "wegisk.link"
    defaultConfig { minSdk = 30 }
}
dependencies {
    api("com.google.android.gms:play-services-wearable:20.0.1")
    api(libs.core.ktx)
    api(libs.activity)
    api("androidx.fragment:fragment:1.8.9")
    testImplementation("junit:junit:4.13.2")
}
