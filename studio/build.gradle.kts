plugins { alias(libs.plugins.android.library) }
android { namespace = "dev.miniapp.studio"; compileSdk { version = release(37) { minorApiLevel = 2 } }; buildToolsVersion = "37.0.0"; defaultConfig { minSdk = 31 } }
