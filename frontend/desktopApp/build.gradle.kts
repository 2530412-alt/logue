import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// Aplicación de escritorio del delegado: la misma app de Kotlin Multiplatform (módulo :shared)
// en una ventana de Windows, macOS o Linux, conectada a la misma API y base de datos.
// Ejecutar:  gradlew :desktopApp:run
// Instalador: gradlew :desktopApp:packageDistributionForCurrentOS   (o packageUberJarForCurrentOS)
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvm()

    sourceSets {
        jvmMain.dependencies {
            implementation(project(":shared"))
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.ui)
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.logue.frontend.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "AquaGo"
            packageVersion = "1.0.0"
            description = "AquaGo · Panel del delegado de Las Camelinas"
            vendor = "Universidad Politécnica de Tulancingo"
        }
    }
}
