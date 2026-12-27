plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val issunoVersion = providers.gradleProperty("issuno.version").get()
val generated = layout.buildDirectory.dir("generated/buildinfo")
val buildInfo = tasks.register("buildInfo") {
    val version = issunoVersion
    val out = generated
    inputs.property("version", version)
    outputs.dir(out)
    doLast {
        val f = out.get().file("issuno/cli/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package issuno.cli\n\ninternal object BuildInfo {\n    const val VERSION = \"$version\"\n}\n")
    }
}

kotlin {
    listOf(macosArm64(), linuxX64(), linuxArm64(), mingwX64()).forEach { target ->
        target.binaries.executable {
            baseName = "issuno"
            entryPoint = "issuno.cli.main"
        }
    }
    sourceSets {
        nativeMain {
            kotlin.srcDir(buildInfo)
            dependencies {
                implementation(project(":issuno-core"))
                implementation(project(":issuno-mcp"))
                implementation(libs.clikt)
            }
        }
        nativeTest.dependencies { implementation(kotlin("test")) }
    }
    compilerOptions {
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlin.experimental.ExperimentalNativeApi", "kotlinx.cinterop.ExperimentalForeignApi")
    }
}
