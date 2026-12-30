plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

dependencies {
    api(project(":protocol"))
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
}

tasks.test {
    useJUnitPlatform()
    // Tabela de posições compartilhada com o host Go (SPEC-007, AC-1).
    val vectors = rootProject.projectDir.resolve("../testdata/protocol")
    inputs.dir(vectors)
    systemProperty("protocol.vectors", vectors.absolutePath)
    // Read by the test of the licenses screen: written by scripts/generate-notices.sh.
    inputs.file(rootProject.projectDir.resolve("app/src/main/res/raw/third_party_licenses.txt"))
}
