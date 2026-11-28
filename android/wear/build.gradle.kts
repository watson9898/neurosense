// App NeuroSense para o Galaxy Watch (Wear OS). Mesmo applicationId e mesma assinatura do app do
// celular: é isso que deixa os dois conversarem pela Data Layer.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "br.com.neurosense.wear"
    compileSdk = 36

    defaultConfig {
        applicationId = "br.com.neurosense"
        minSdk = 30
        targetSdk = 36
        versionCode = 6
        versionName = "0.6.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // mesmos motores do celular: o relógio consegue avisar sozinho quando o celular está longe
    sourceSets["main"].kotlin.srcDir("../shared/src")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.wear.compose:compose-material:1.4.1")
    implementation("androidx.wear.compose:compose-foundation:1.4.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    // Samsung Health Sensor SDK (suor/EDA e temperatura da pele): baixe do site da Samsung e coloque
    // samsung-health-sensor-api.aar em wear/libs. Sem o arquivo o app compila e funciona sem esses dois sensores.
    implementation(fileTree("libs") { include("*.aar") })
}
