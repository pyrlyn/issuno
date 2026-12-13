plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// MCP server (SPEC 4.7, 4.14 module issuno-mcp) on the official Kotlin MCP SDK. The SDK's stdio
// transport is replaced by LineTransport (requests in arrival order, answers flushed before exit).
kotlin {
    listOf(macosArm64(), linuxX64(), linuxArm64(), mingwX64())
    sourceSets {
        nativeMain.dependencies {
            api(project(":issuno-core"))
            implementation(libs.mcp.server)
            implementation(libs.coroutines)
            implementation(libs.kotlin.logging)
        }
        nativeTest.dependencies { implementation(kotlin("test")) }
    }
    compilerOptions {
        optIn.addAll("kotlin.time.ExperimentalTime", "kotlin.experimental.ExperimentalNativeApi", "kotlinx.cinterop.ExperimentalForeignApi")
    }
}
