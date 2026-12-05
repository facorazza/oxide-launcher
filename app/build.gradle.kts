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

// ABIs shipped to devices. Release is arm64-only (plan.md section 12); debug
// also carries x86_64 so the app runs on the emulator and instrumentation can
// exercise the JNI boundary there.
val deviceAbis = listOf("arm64-v8a")
val debugAbis = deviceAbis + "x86_64"
// The Rust build produces every ABI we might package; the filters below decide
// what a given APK actually contains.
val rustAbis = debugAbis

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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            ndk {
                abiFilters += debugAbis
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            ndk {
                abiFilters += deviceAbis
            }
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

// The launcher ships no baseline profile and no startup initialiser, so drop
// the two components that only exist to support them. That keeps the manifest
// inventory to the components the app declares itself (scripts/apk-audit.py).
configurations.configureEach {
    exclude(group = "androidx.profileinstaller")
    exclude(group = "androidx.startup")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.espresso.intents)
}

// --- Rust wiring -----------------------------------------------------------
// Plain Exec tasks rather than a plugin, to keep the build auditable
// (plan.md section 7). Both run before `preBuild`.

val buildRust by tasks.registering(Exec::class) {
    group = "rust"
    description = "Cross-compile the Rust core for the shipped ABIs."
    workingDir = coreDir.asFile
    val out = jniLibsDir.get().asFile.absolutePath
    val targets = rustAbis.flatMap { listOf("-t", it) }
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
