plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Lockfiles make resolved versions reproducible across hosts and CI, and
// gradle/verification-metadata.xml pins the sha256 of every downloaded artifact.
// After a version change refresh both:
//   ./gradlew lockDependencies --write-locks --write-verification-metadata sha256 <build and link tasks>
// The Kotlin/Native compiler is a different artifact per build host: add the Linux and Windows
// archives by hand, checked against Maven Central's sha1 and the JetBrains/kotlin release sha256.
allprojects {
    dependencyLocking { lockAllConfigurations() }

    tasks.register("lockDependencies") {
        val resolvable = configurations.filter { it.isCanBeResolved }
        notCompatibleWithConfigurationCache("resolves every configuration to record its lock state")
        doLast { resolvable.forEach { it.resolve() } }
    }
}
