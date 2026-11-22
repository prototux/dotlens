// Plain Android library (not KMP): it will host the liblc3 JNI build, which the KMP Android plugin can't.
plugins { id("ne.android.library") }

android {
    namespace = "net.prototux.nothingeven.platform.android"
    compileSdk = 37
    defaultConfig { minSdk = 31 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

dependencies {
    api(projects.core.features)
    api(projects.device.g2)
}
