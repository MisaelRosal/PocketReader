plugins {
    alias(libs.plugins.android.application)
    //Plugin para Room (KSP):
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.rosales.pocketreader"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.rosales.pocketreader"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)

    // Jalar la biblioteca hacia abajo para re-sincronizar carpetas
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    //1. Persistencia Local (Room / SQLite)
    val room_version = "2.8.5"
    implementation("androidx.room:room-runtime:$room_version")
    implementation("androidx.room:room-ktx:$room_version") // Soporte para Corrutinas
    ksp("androidx.room:room-compiler:$room_version") // <-- COMPILADOR DE ROOM FALTANTE

    //2. Manejo de Archivos CBR/CBZ
    implementation("net.lingala.zip4j:zip4j:2.11.5")
    implementation("com.github.awxkee:unrar-android:1.0.1") // <-- Librería Nativa NDK para RAR5

    //3. Carga de imagenes (Coil)
    implementation("io.coil-kt:coil:2.6.0")

    //4. Corrutinas (Operaciones asincronas)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")

    //5. Preferencias (Modo oscuro)
    implementation("androidx.preference:preference-ktx:1.2.1")

    //Componentes de Arquitectura (ViewModel y LiveData)
    val lifecycle_version = "2.7.0"
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:$lifecycle_version")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:$lifecycle_version")
    
    // Dependencia para el calendario interactivo
    implementation("com.kizitonwose.calendar:view:2.4.0")

    // Zoom capability
    implementation("com.github.chrisbanes:PhotoView:2.3.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    implementation("com.facebook.shimmer:shimmer:0.5.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")
}