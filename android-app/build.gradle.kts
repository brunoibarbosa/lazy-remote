buildscript {
    // The licence plugin raises kotlin-daemon-client above the Kotlin plugin version, which breaks
    // the Kotlin daemon. Keep it equal to the Kotlin version below.
    configurations.classpath {
        resolutionStrategy.force("org.jetbrains.kotlin:kotlin-daemon-client:2.1.0")
    }
}

// Versões a conferir quando o Android SDK estiver instalado.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("com.android.library") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
    id("org.jetbrains.kotlin.jvm") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
    id("com.jaredsburrows.license") version "0.9.91" apply false
}
