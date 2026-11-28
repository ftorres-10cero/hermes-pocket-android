import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "es.agentesia.cliente"
    compileSdk = 35

    defaultConfig {
        applicationId = "es.agentesia.cliente"
        minSdk = 26
        targetSdk = 35
        versionCode = 26
        versionName = "0.18.1"
        // Solo los idiomas de la interfaz (evita que las librerías arrastren traducciones sin usar).
        resourceConfigurations += listOf("es", "fr", "en")
    }


    // Firma de release con la clave propia, fuera del repo (~/.android-keys, o la ruta de AGENTIA_SIGNING).
    // Sin ese fichero, la build release sale sin firmar (p. ej. en otra máquina).
    val signingProps = Properties().apply {
        val file = File(System.getenv("AGENTIA_SIGNING") ?: "${System.getProperty("user.home")}/.android-keys/agente-ia-release.properties")
        if (file.isFile) file.inputStream().use { load(it) }
    }
    signingConfigs {
        if (signingProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = File(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:tools"))
    implementation(project(":core:network"))
    implementation(project(":core:common"))
    implementation(project(":core:security"))
    implementation(project(":feature-chat"))
    implementation(project(":feature-voice"))
    implementation(project(":feature-settings"))
    implementation(project(":tool-device"))
    implementation(project(":tool-location"))
    implementation(project(":tool-apps"))
    implementation(project(":tool-audio"))
    implementation(project(":tool-camera"))
    implementation(project(":tool-accessibility"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)
}
