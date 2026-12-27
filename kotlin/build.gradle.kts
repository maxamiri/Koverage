plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jlleitschuh.gradle.ktlint") version "11.6.0"
}

group = "io.github.maxamiri"
version = "1.0.0"

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(kotlin("test"))
}

// Every relative path (tests, tools, command-line arguments) starts at the repository root.
val repoRoot: File = rootDir.parentFile

tasks.test {
    workingDir = repoRoot
    useJUnitPlatform()
    // Enough for the largest tests: a 5000 x 5000 grid.
    maxHeapSize = "3g"
}

// The Python tools of tools/ (trace codec, converters, harness): stdlib unittest, run from the
// repository root (spec IMPLEMENTING.md §1, "How to test").
tasks.register<Exec>("pythonToolsTest") {
    group = "verification"
    description = "Runs the Python tests of tools/ (python3 -m unittest discover -s tools)"
    workingDir = repoRoot
    commandLine("python3", "-m", "unittest", "discover", "-s", "tools", "-p", "test_*.py")
}

// The trace-generator CLI (spec IMPLEMENTING.md §1, "How to test"):
// ./gradlew -q --no-daemon traceGen --args="--line '<csv line>' --out /tmp/x.kvt" [--legacy]
tasks.register<JavaExec>("traceGen") {
    workingDir = repoRoot
    group = "koverage"
    description = "Generates a kvtrace with one of the Kotlin generators (TraceGen.kt: --line, --out, --legacy)"
    mainClass.set("io.github.maxamiri.TraceGenKt")
    classpath = sourceSets["main"].runtimeClasspath
}

// The core CLI (spec IMPLEMENTING.md §1, "How to test"):
// ./gradlew -q --no-daemon core --args="--trace /tmp/x.kvt --area 5000x5000 --radius-m 50 --history -1 --out /tmp/x"
tasks.register<JavaExec>("core") {
    workingDir = repoRoot
    group = "koverage"
    description = "Runs the coverage core on a kvtrace (Core.kt: --trace, --area, --history, --out)"
    mainClass.set("io.github.maxamiri.CoreKt")
    classpath = sourceSets["main"].runtimeClasspath
}

// The experiment driver (spec experiment-driver.md):
// ./gradlew -q --no-daemon driver --args="--config cfg.csv --out out --runs 2 --seed-stride 1"
tasks.register<JavaExec>("driver") {
    workingDir = repoRoot
    group = "koverage"
    description = "Runs the experiment driver (ExperimentDriver.kt: the options of REQ-D-1)"
    mainClass.set("io.github.maxamiri.ExperimentDriverKt")
    classpath = sourceSets["main"].runtimeClasspath
}

// The differential harness (diffharness/README.md, spec conformance.md §4):
// ./gradlew --no-daemon diffHarness          the committed corpus, Kotlin against the expected files
// ./gradlew --no-daemon diffHarnessTest      the harness's own Python tests (H2, H3 stub, H4, H5)
// `./gradlew --no-daemon build` runs the fast subset: DifferentialCorpusTest (the JUnit twin).
tasks.register<Exec>("diffHarness") {
    group = "verification"
    description = "Runs the differential harness on the committed corpus (diffharness/run.py)"
    workingDir = repoRoot
    commandLine(
        "python3",
        "diffharness/run.py",
        "--out",
        "diffharness/results/latest",
        "--jobs",
        "4",
    )
}

tasks.register<Exec>("diffHarnessTest") {
    group = "verification"
    description = "Runs the harness's own Python tests (python3 -m unittest discover -s diffharness)"
    workingDir = repoRoot
    commandLine(
        "python3",
        "-m",
        "unittest",
        "discover",
        "-s",
        "diffharness",
        "-p",
        "test_*.py",
    )
}
kotlin {
    jvmToolchain(21)
}

// ktlint plugin configuration
ktlint {
    version.set("0.49.1")
    verbose.set(true)
    android.set(false)
    ignoreFailures.set(false)
}
