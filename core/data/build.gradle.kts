// SPDX-License-Identifier: LicenseRef-Mocha-1.0
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.kotlin.multiplatform.library")
}

val foundationAudioDir =
    rootProject.file(
        providers.gradleProperty("foundationAudioDir").getOrElse("vendor/foundation-audio")
    )

kotlin {
    jvmToolchain(21)

    android {
        namespace = "com.mocharealm.bell.core.data"
        compileSdk = 37
        minSdk = 33
    }
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(project(":core:model"))
            implementation(project(":core:playback"))
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.websockets)
            implementation(libs.ktor.serialization.json)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
        }
        androidMain {
            kotlin.srcDir("src/jvmSharedMain/kotlin")
            kotlin.srcDir(
                foundationAudioDir.resolve(
                    "android/app/src/main/java/com/mocharealm/foundation/audio"
                )
            )
            kotlin.exclude("**/MusicAnalysis.kt")
            dependencies {
                implementation(libs.ktor.client.okhttp)
                implementation(libs.coroutines.android)
                api("com.github.MetrolistGroup.innertubex:innertubex:v0.7.0")
                implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
            }
        }
        jvmMain {
            kotlin.srcDir("src/jvmSharedMain/kotlin")
            dependencies {
                implementation(libs.ktor.client.cio)
                implementation(libs.ktor.client.okhttp)
                implementation(libs.icu4j)
                implementation(libs.jna)
                implementation(libs.jna.platform)
                api("com.github.MetrolistGroup.innertubex:innertubex:v0.7.0")
                implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
            }
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
            implementation(libs.coroutines.test)
            implementation("com.squareup.okhttp3:mockwebserver:5.3.2")
        }
    }
}
