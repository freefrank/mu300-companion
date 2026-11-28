plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}

// The source tree lives in a synced folder (ownCloud). Keep build output outside it so the sync client never
// locks or uploads intermediate files. Set MU300_BUILD_DIR to override; CI falls back to the default build/ dir.
val outRoot = System.getenv("MU300_BUILD_DIR")
    ?: System.getenv("LOCALAPPDATA")?.let { "$it/mu300-companion-build" }
if (outRoot != null && System.getenv("CI") == null) {
    allprojects {
        layout.buildDirectory.set(file("$outRoot/${project.name}"))
    }
}
