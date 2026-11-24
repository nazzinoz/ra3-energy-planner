plugins {
    kotlin("jvm") version "2.3.10"
}

repositories {
    mavenCentral()
}

// Toàn bộ code Kotlin nằm ở src/experiments: mô hình, các cận và thí nghiệm dùng OR-Tools CP-SAT. Test chạy trên
// cùng code đó. Số liệu công trình và bản đồ (data/) dùng chung với web/, Model.kt đọc từ classpath.
sourceSets {
    create("experiments") {
        resources.srcDir("data")
    }
    test {
        compileClasspath += sourceSets["experiments"].output
        runtimeClasspath += sourceSets["experiments"].output
    }
}
val experimentsImplementation by configurations.getting {
    extendsFrom(configurations.implementation.get())
}
configurations.testImplementation {
    extendsFrom(experimentsImplementation)
}

dependencies {
    experimentsImplementation("com.google.ortools:ortools-java:9.12.4544")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    testImplementation(kotlin("test"))
}

// .\gradlew.bat experiment --args="..." (cách dùng ở src/experiments/kotlin/ra3/experiments/Experiments.kt)
tasks.register<JavaExec>("experiment") {
    classpath = sourceSets["experiments"].runtimeClasspath
    mainClass = "ra3.experiments.ExperimentsKt"
    jvmArgs("-Dstdout.encoding=UTF-8", "--enable-native-access=ALL-UNNAMED")
    workingDir = projectDir
}

tasks.test {
    useJUnitPlatform()
    workingDir = projectDir
    testLogging { showStandardStreams = true }
}
