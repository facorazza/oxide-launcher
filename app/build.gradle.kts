import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// The Rust core lives in `core/`; its Kotlin bindings and .so are build
// outputs, never committed. See plan.md sections 5 and 7.
val coreDir = rootProject.layout.projectDirectory.dir("core")
val bindingsDir = layout.buildDirectory.dir("generated/uniffi")
val jniLibsDir = layout.buildDirectory.dir("generated/jniLibs")

// ABIs shipped. arm64 by default; add armeabi-v7a / x86_64 for wider reach.
val abis = listOf("arm64-v8a")

// Changes that must invalidate the Rust build/bindings, not just core/src.
val cargoInputs = files(
    rootProject.file("Cargo.toml"),
    rootProject.file("Cargo.lock"),
    coreDir.file("Cargo.toml"),
    coreDir.file("build.rs"),
)

android {
    namespace = "dev.oxide.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.oxide.launcher"
        minSdk = 33
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            abiFilters += abis
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets["main"].java.srcDir(bindingsDir)
    sourceSets["main"].jniLibs.srcDir(jniLibsDir)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}

// --- Rust wiring -----------------------------------------------------------
// Plain Exec tasks rather than a plugin, to keep the build auditable
// (plan.md section 7). Both run before `preBuild`.

val buildRust by tasks.registering(Exec::class) {
    group = "rust"
    description = "Cross-compile the Rust core for the shipped ABIs."
    workingDir = coreDir.asFile
    val out = jniLibsDir.get().asFile.absolutePath
    val targets = abis.flatMap { listOf("-t", it) }
    commandLine(listOf("cargo", "ndk", "-o", out) + targets + listOf("build", "--release", "--locked"))
    inputs.files(cargoInputs)
    inputs.dir(coreDir.dir("src"))
    outputs.dir(jniLibsDir)
}

val generateBindings by tasks.registering(Exec::class) {
    group = "rust"
    description = "Generate the Kotlin bindings from the Rust core."
    workingDir = rootProject.projectDir
    val out = bindingsDir.get().asFile.absolutePath
    commandLine("cargo", "run", "-q", "-p", "bindgen", "--", "bindings", "src:launcher_core", out)
    inputs.files(cargoInputs)
    inputs.dir(coreDir.dir("src"))
    inputs.dir(rootProject.layout.projectDirectory.dir("bindgen/src"))
    outputs.dir(bindingsDir)
}

tasks.named("preBuild") {
    dependsOn(buildRust, generateBindings)
}
