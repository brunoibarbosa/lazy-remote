plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
}

tasks.test {
    useJUnitPlatform()
    // Vetores compartilhados com o host Go (SPEC-001, AC-1).
    val vectors = rootProject.projectDir.resolve("../testdata/protocol")
    inputs.dir(vectors)
    systemProperty("protocol.vectors", vectors.absolutePath)
}
