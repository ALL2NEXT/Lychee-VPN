// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    id("com.android.application") version "9.1.1" apply false
    id("org.jetbrains.kotlin.android") version "2.2.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
    id("com.google.devtools.ksp") version "2.2.10-2.0.2" apply false
}

val architectureCompiler by configurations.creating {
    isCanBeConsumed = false
}

dependencies {
    architectureCompiler("org.jetbrains.kotlin:kotlin-compiler-embeddable:2.2.10")
}

val compileArchitectureCheck by tasks.registering(JavaCompile::class) {
    source(fileTree("scripts/architecture") { include("*.java") })
    classpath = architectureCompiler
    destinationDirectory.set(layout.buildDirectory.dir("architecture/classes"))
    sourceCompatibility = "17"
    targetCompatibility = "17"
    options.release.set(17)
    options.encoding = "UTF-8"
}

val architectureCheck by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Checks Android Kotlin and Java source boundaries"
    classpath = files(compileArchitectureCheck.flatMap { it.destinationDirectory }, architectureCompiler)
    mainClass.set("architecture.ArchitectureCheck")
    args(layout.projectDirectory.dir("app/src").asFile.absolutePath)
    if (providers.gradleProperty("architecture.graph").isPresent) args("--graph")
}

val architectureCheckTest by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Runs passing and failing architecture checker fixtures"
    classpath = files(compileArchitectureCheck.flatMap { it.destinationDirectory }, architectureCompiler)
    mainClass.set("architecture.ArchitectureCheckTest")
}
