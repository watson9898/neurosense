plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "br.com.neurosense"
    compileSdk = 36

    defaultConfig {
        applicationId = "br.com.neurosense"
        minSdk = 28
        targetSdk = 36
        versionCode = 9
        versionName = "0.7.0"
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

    // motores puros (estado do corpo, sinais coincidindo) usados também pelo app do relógio
    sourceSets["main"].kotlin.srcDir("../shared/src")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.health.connect:connect-client:1.1.0")
    // ligação com o app do Galaxy Watch (Wear OS Data Layer)
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    // agente online opcional: SDK oficial da Anthropic (Claude). O Gemini é chamado por HTTP simples.
    implementation("com.anthropic:anthropic-java:3.3.0")
    testImplementation("junit:junit:4.13.2")
}
