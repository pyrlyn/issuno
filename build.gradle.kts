plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Lockfiles make resolved versions reproducible across hosts and CI.
// Refresh them after a version change: ./gradlew lockDependencies --write-locks
allprojects {
    dependencyLocking { lockAllConfigurations() }

    tasks.register("lockDependencies") {
        val resolvable = configurations.filter { it.isCanBeResolved }
        notCompatibleWithConfigurationCache("resolves every configuration to record its lock state")
        doLast { resolvable.forEach { it.resolve() } }
    }
}
