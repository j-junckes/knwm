import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

kotlin {
    linuxX64()

    targets.withType<KotlinNativeTarget>().configureEach {
        binaries {
            executable {
                entryPoint = "dev.junckes.knwm.main"
                baseName = "knwm"
                linkerOpts("-llua", "-lm", "-ldl", "-Wl,--allow-shlib-undefined")
            }
        }
    }

    sourceSets {
        nativeMain.dependencies {
            implementation(project(":compositor"))
            implementation(libs.clikt)
        }
    }
}
