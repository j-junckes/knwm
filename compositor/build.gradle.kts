plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinxSerialization)
}

kotlin {
    linuxX64 {
        compilations.getByName("main") {
            cinterops {
                val lua by creating {
                    defFile(project.file("src/nativeInterop/cinterop/lua.def"))
                    packageName("dev.junckes.knwm.bindings.lua")
                }
            }
        }
    }

    sourceSets {
        nativeMain {
            dependencies {
                implementation(project(":wlr-bindings"))
                implementation(libs.kotlinxSerializationJson)
            }
        }

        all {
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
        }
    }
}
