plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.steam.academy.lab01.wear"
    compileSdk = 37

    defaultConfig {
        // DEBE ser identico al del telefono. Google Play services exige que el
        // nombre de paquete Y la firma coincidan en los dos dispositivos para
        // dejar pasar trafico de la Data Layer; con ".wear" al final, el reloj
        // no encuentra la capacidad y cree que la app del telefono no existe.
        // No hay colision: cada APK se instala en un dispositivo distinto.
        applicationId = "com.steam.academy.lab01"
        // Wear OS 3 en adelante. El telefono usa 26; el reloj necesita 30.
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            optimization { enable = false }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Compose para Wear OS (no es el mismo Material que el del telefono).
    implementation(libs.androidx.wear.compose.material)
    implementation(libs.androidx.wear.compose.foundation)

    // Sin OkHttp a proposito: el reloj ya no abre WebSockets contra el ESP32.
    // Habla con el telefono por la Data Layer de Wear (Bluetooth).
    implementation(libs.play.services.wearable)
    implementation(libs.androidx.wear.remote.interactions)
    implementation(libs.androidx.datastore.preferences)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
