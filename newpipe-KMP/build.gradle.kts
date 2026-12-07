import com.vanniktech.maven.publish.DeploymentValidation
import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.kotlinx.serialization)
    id("com.vanniktech.maven.publish") version "0.37.0"
}

group = "io.github.yushosei"
version = "2.0.0"

tasks.withType<Test>().configureEach {
    systemProperty(
        "newpipe.liveTests",
        providers.systemProperty("newpipe.liveTests").orElse("false").get()
    )
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = true, validateDeployment = DeploymentValidation.PUBLISHED)
    signAllPublications()

    coordinates(group.toString(), "newpipe-extractor-kmp", version.toString())

    pom {
        name.set("NewPipeExtractor-KMP")
        description.set("YouTube and SoundCloud media extraction for Kotlin Multiplatform applications, adapted from NewPipeExtractor.")
        inceptionYear.set("2025")
        url.set("https://github.com/yushosei/NewPipeExtractor-KMP")

        licenses {
            license {
                name.set("GNU General Public License, Version 3.0")
                url.set("https://www.gnu.org/licenses/gpl-3.0.en.html")
                distribution.set("repo")
            }
        }

        developers {
            developer {
                id.set("yushosei")
                name.set("Yushosei")
                email.set("dev.yushosei@gmail.com")
                url.set("https://github.com/yushosei")
            }
        }

        scm {
            url.set("https://github.com/yushosei/NewPipeExtractor-KMP")
            connection.set("scm:git:git://github.com/yushosei/NewPipeExtractor-KMP.git")
            developerConnection.set("scm:git:ssh://git@github.com/yushosei/NewPipeExtractor-KMP.git")
        }
    }
}



kotlin {

// Target declarations - add or remove as needed below. These define
// which platforms this KMP module supports.
// See: https://kotlinlang.org/docs/multiplatform-discover-project.html#targets
    //explicitApi()

    jvmToolchain(17)

    android {
        namespace = "com.yushosei.newpipe.extractor"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }

        withHostTest {}

        withDeviceTest {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }

    jvm("desktop")

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser {

        }
    }

// For iOS targets, this is also where you should
// configure native binary output. For more information, see:
// https://kotlinlang.org/docs/multiplatform-build-native-binaries.html#build-xcframeworks

// A step-by-step guide on how to include this library in an XCode
// project can be found here:
// https://developer.android.com/kotlin/multiplatform/migrate
    val xcfName = "newpipe-KMPKit"

    iosX64 {
        binaries.framework {
            baseName = xcfName
        }
    }

    iosArm64 {
        binaries.framework {
            baseName = xcfName
        }
    }

    iosSimulatorArm64 {
        binaries.framework {
            baseName = xcfName
        }
    }

    watchosArm64()
    watchosSimulatorArm64()
    macosX64()
    macosArm64()

// Source set declarations.
// Declaring a target automatically creates a source set with the same name. By default, the
// Kotlin Gradle Plugin creates additional source sets that depend on each other, since it is
// common to share sources between related targets.
// See: https://kotlinlang.org/docs/multiplatform-hierarchy.html
    sourceSets {
        commonMain {
            dependencies {
                implementation(libs.kotlin.stdlib)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.io.core)

                implementation(libs.ktor.core)
                implementation(libs.ktor.serialization.kotlinx.json)
                implementation(libs.ktor.client.content.negotiation)
            }
        }

        commonTest {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        androidMain {
            dependencies {
                implementation(libs.ktor.client.okhttp)
                implementation(libs.ktor.client.android)
                implementation(libs.kotlinx.coroutines.android)
            }
        }

        appleMain {
            dependencies {
                implementation(libs.ktor.client.darwin)
            }
        }

        getByName("desktopMain") {
            dependencies {
                implementation(libs.ktor.client.cio)
            }
        }

        getByName("wasmJsMain") {
            dependencies {
                implementation(libs.ktor.client.js)
            }
        }
    }
}
