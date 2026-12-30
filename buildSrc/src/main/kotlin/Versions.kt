import org.gradle.api.JavaVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

@Suppress("ConstPropertyName")
object Versions {

    // Local test build: base AndroidAPS 4.0.1 plus Apex v4 firmware-6.27 fixes.
    const val appVersion = "4.0.1-fw627.10"
    const val versionCode = 2010

    const val compileSdk = 37
    // Compose 1.13 needs 37.1 or later. Set through `compileSdk { release(..) { minorApiLevel } }`,
    // the one form both the plain Android and the multiplatform library DSL have.
    const val compileSdkMinor = 1
    const val minSdk = 31
    const val targetSdk = 35
    const val wearMinSdk = 30
    const val wearTargetSdk = 30

    val javaVersion = JavaVersion.VERSION_21
    val jvmTarget = JvmTarget.JVM_21
    const val jacoco = "0.8.11"
}
