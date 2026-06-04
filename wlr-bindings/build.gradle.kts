import org.jetbrains.kotlin.gradle.tasks.CInteropProcess

plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

val shimIncludeDir = rootProject.layout.projectDirectory
    .dir("native-shim/include")
    .asFile
    .absolutePath

val shimSourceFile = rootProject.layout.projectDirectory
    .file("native-shim/src/knwm_listener.c")
    .asFile
    .absolutePath

val shimBuildDir = layout.buildDirectory
    .dir("knwm-shim")
    .get()
    .asFile
    .absolutePath

val shimObjectFile = "$shimBuildDir/knwm_listener.o"
val shimStaticLibrary = "$shimBuildDir/libknwmshim.a"

val buildKnwmShim by tasks.registering(Exec::class) {
    inputs.file(shimSourceFile)
    inputs.dir(shimIncludeDir)
    outputs.file(shimStaticLibrary)

    commandLine(
        "sh",
        "-c",
        """
        set -eu
        mkdir -p "$shimBuildDir"
        cc -fPIC -c \
          -I"$shimIncludeDir" \
          $(pkg-config --cflags wayland-server wlroots-0.20 xkbcommon cairo pangocairo) \
          -DWLR_USE_UNSTABLE \
          "$shimSourceFile" \
          -o "$shimObjectFile"
        ar rcs "$shimStaticLibrary" "$shimObjectFile"
        """.trimIndent(),
    )
}

kotlin {
    linuxX64 {
        compilations.getByName("main") {
            cinterops {
                val wlroots by creating {
                    defFile(project.file("src/nativeInterop/cinterop/wlroots.def"))
                    packageName("dev.junckes.knwm.bindings.wlroots")

                    compilerOpts(
                        "-I$shimIncludeDir",
                    )

                    extraOpts(
                        "-libraryPath",
                        shimBuildDir,
                        "-staticLibrary",
                        "libknwmshim.a",
                    )
                }
            }
        }
    }
}

tasks.withType<CInteropProcess>().configureEach {
    dependsOn(buildKnwmShim)
    inputs.dir(shimIncludeDir)
}
