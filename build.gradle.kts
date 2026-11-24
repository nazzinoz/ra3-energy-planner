plugins {
    kotlin("jvm") version "2.3.10"
    application
}

repositories {
    mavenCentral()
}

val ktorVersion = "3.4.2"

// Thí nghiệm dùng OR-Tools CP-SAT (src/experiments), tách khỏi server để server không phải mang dependency này.
// Số liệu công trình và bản đồ (data/) dùng chung với web/, Model.kt đọc từ classpath.
sourceSets {
    main {
        resources.srcDir("data")
    }
    create("experiments") {
        compileClasspath += sourceSets.main.get().output
        runtimeClasspath += sourceSets.main.get().output
    }
}
val experimentsImplementation by configurations.getting {
    extendsFrom(configurations.implementation.get())
}

dependencies {
    experimentsImplementation("com.google.ortools:ortools-java:9.12.4544")

    implementation("io.ktor:ktor-server-core:$ktorVersion")
    implementation("io.ktor:ktor-server-cio:$ktorVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.17")

    testImplementation(kotlin("test"))
}

application {
    mainClass = "ra3.ServerKt"
}

// Server đọc public/ và ghi .local/results/ theo đường dẫn tương đối với thư mục project.
tasks.named<JavaExec>("run") {
    workingDir = projectDir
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
