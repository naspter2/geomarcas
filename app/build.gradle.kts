plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
}

android {
    namespace = "co.diro.geomarcas"
    compileSdk = 35

    defaultConfig {
        applicationId = "co.diro.geomarcas"
        minSdk = 26
        targetSdk = 34
        versionCode = 12
        versionName = "1.7.4"
    }
    // Con la llave propia en app/geomarcas.jks el APK se instala encima del anterior. Sin ella se firma solo para pruebas.
    val key = file("geomarcas.jks")
    if (key.exists()) signingConfigs.create("fija") {
        storeFile = key; storePassword = "geomarcas"; keyAlias = "geomarcas"; keyPassword = "geomarcas"
    }
    buildTypes {
        release { signingConfig = signingConfigs.findByName("fija") ?: signingConfigs["debug"] }
    }
    // Mapsforge 0.31.0 (LGPL v3) dibuja los mapas de calles descargados. Se compila desde su código, en la carpeta mapsforge, porque no hay paquete publicado de esta versión.
    sourceSets["main"].apply {
        for (m in listOf("core", "map", "map-reader", "themes", "map-android")) java.srcDir("../mapsforge/mapsforge-$m/src/main/java")
        resources.srcDir("../mapsforge/mapsforge-themes/src/main/resources")
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.caverock:androidsvg:1.4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
