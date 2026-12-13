import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// SQLite is compiled from the official amalgamation into every target (SPEC 4.14: static, no system
// libsqlite3). The archive is pinned by the SHA3-256 published on https://www.sqlite.org/download.html.
val sqliteVersion = "3550000"
val sqliteUrl = "https://www.sqlite.org/2026/sqlite-amalgamation-$sqliteVersion.zip"
val sqliteSha3 = "d1ae05ff834bde94ce8d795034d3727ea12fae09711b96703539ba580b824214"
val sqliteDir = layout.buildDirectory.dir("sqlite/$sqliteVersion")

val fetchSqlite = tasks.register("fetchSqlite") {
    description = "Downloads and verifies the SQLite amalgamation."
    inputs.property("sha3", sqliteSha3)
    outputs.dir(sqliteDir)
    doLast {
        val out = sqliteDir.get().asFile
        val bytes = URI(sqliteUrl).toURL().openStream().use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA3-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(digest == sqliteSha3) { "SQLite archive checksum mismatch: $digest" }
        out.mkdirs()
        ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.filter { it.name.endsWith("sqlite3.c") || it.name.endsWith("sqlite3.h") }
                .forEach { entry -> File(out, entry.name.substringAfterLast('/')).writeBytes(zip.readBytes()) }
        }
        check(File(out, "sqlite3.c").isFile && File(out, "sqlite3.h").isFile) { "amalgamation incomplete" }
    }
}

kotlin {
    applyDefaultHierarchyTemplate {
        common { group("native") { group("posix") { group("apple"); group("linux") } } }
    }
    listOf(macosArm64(), linuxX64(), linuxArm64(), mingwX64()).forEach { target ->
        target.compilations.getByName("main").cinterops.create("sqlite3") {
            definitionFile.set(file("src/nativeInterop/cinterop/sqlite3.def"))
            includeDirs(sqliteDir, file("src/nativeInterop/cinterop"))
        }
    }
    sourceSets {
        commonMain.dependencies {
            api(libs.okio)
            api(libs.serialization.json)
            implementation(libs.kaml)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.okio.fake)
        }
    }
    compilerOptions {
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlin.experimental.ExperimentalNativeApi", "kotlinx.cinterop.ExperimentalForeignApi")
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
}

tasks.matching { it.name.startsWith("cinteropSqlite3") }.configureEach { dependsOn(fetchSqlite) }
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest>().configureEach {
    environment("ISSUNO_TESTDATA", file("src/commonTest/testdata").absolutePath)
}
