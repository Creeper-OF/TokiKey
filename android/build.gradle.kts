plugins {
    id("com.android.application") version "9.4.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}

// Keep all build outputs outside the repository when tokikeyBuildDir is set
val externalBuildRoot = providers.gradleProperty("tokikeyBuildDir").orNull
if (!externalBuildRoot.isNullOrBlank()) {
    allprojects {
        layout.buildDirectory.set(file("$externalBuildRoot/${project.name}"))
    }
}
