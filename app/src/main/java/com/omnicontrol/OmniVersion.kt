package com.omnicontrol

/**
 * Single source of truth for the application version.
 *
 * The Gradle build file, the MCP `serverInfo` block, `/health` and the About
 * screen all read this value. `OmniVersionConsistencyTest` fails the build when
 * `app/build.gradle.kts` no longer matches these constants, so a version can
 * never drift between the APK metadata and the running server again.
 */
object OmniVersion {
    const val NAME = "0.8.0"
    const val CODE = 12
}
