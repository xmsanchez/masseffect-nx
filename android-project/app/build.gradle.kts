plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val repoRoot: File = rootDir.parentFile
val sdlJavaSources: File = repoRoot.resolve("sdk/thirdparty/sdl3/android-project/app/src/main/java")
val stagedJniLibs = layout.buildDirectory.dir("generated/jniLibs")

android {
    namespace = "org.rexglue.masseffect"
    compileSdk = 36
    buildToolsVersion = "35.0.0"
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "org.rexglue.masseffect"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        named("main") {
            // SDL's Java side, from the same vendored tree as libSDL3.so so the JNI interface matches.
            java.srcDir(sdlJavaSources)
            jniLibs.srcDir(stagedJniLibs)
        }
    }

    packaging {
        jniLibs {
            // Extract the libraries to nativeLibraryDir as real files: the SDK finds the GPU plugin next to
            // the binary (dladdr in GetExecutablePath) and dlopens it by path.
            useLegacyPackaging = true
        }
    }

    lint {
        abortOnError = true
        // Only SDL's vendored Java (org/libsdl/app) is in the baseline: it is upstream code.
        baseline = file("lint-baseline.xml")
        // Versions are pinned on purpose (updated deliberately, not on every release), and the game is
        // arm64-v8a only (recompiled AArch64 code), so x86_64/ChromeOS does not apply.
        disable += setOf("AndroidGradlePluginVersion", "NewerVersionAvailable", "GradleDependency", "ChromeOsAbiSupport")
    }
}

kotlin {
    // Java 17 bytecode, compiled by whatever JDK runs Gradle (no separate toolchain download).
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
}

// Native libraries are built by tools/android/build_native.sh (CMake), not by Gradle: copy them in.
val meEdition = providers.gradleProperty("meEdition").getOrElse("ru")
val meNativeConfig = providers.gradleProperty("meNativeConfig").getOrElse("Release")
val ndkDirectory = androidComponents.sdkComponents.ndkDirectory

val collectNativeLibs by tasks.registering(Sync::class) {
    description = "Copies the prebuilt native libraries (build_native.sh output) into the APK's jniLibs."
    val appBuildDir = repoRoot.resolve(
        if (meEdition == "en") "out/android-arm64/app-$meNativeConfig"
        else "out/android-arm64/app-$meEdition-$meNativeConfig",
    )
    val sdkBuildDir = repoRoot.resolve("sdk/out/android-arm64")
    val libcxxShared = ndkDirectory.map {
        it.file("toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so")
    }
    val sources = listOf(
        appBuildDir.resolve("libmain.so"),
        appBuildDir.resolve("librexgpu-xenos.so"),
        sdkBuildDir.resolve("librexruntime.so"),
        sdkBuildDir.resolve("libSDL3.so"),
        // libadrenotools' hooks (custom Vulkan drivers): dlopened by name from nativeLibraryDir.
        sdkBuildDir.resolve("libhook_impl.so"),
        sdkBuildDir.resolve("libmain_hook.so"),
        sdkBuildDir.resolve("libfile_redirect_hook.so"),
        sdkBuildDir.resolve("libgsl_alloc_hook.so"),
    )
    // Frame generation (LSFG), dlopened only when it is on: optional, packaged when built by
    // tools/android/build_bloodframe.sh (the game then just reports frame generation as unavailable).
    val bloodframe = sdkBuildDir.resolve("bloodframe/libbloodframe.so")
    doFirst {
        if (meNativeConfig != "Release") {
            throw GradleException(
                "meNativeConfig=$meNativeConfig is not supported yet: Debug/RelWithDebInfo name the SDK " +
                    "libraries with d/rd postfixes. Build Release with tools/android/build_native.sh.",
            )
        }
        if (!bloodframe.isFile) {
            logger.warn("No $bloodframe: frame generation (LSFG) will be unavailable. Build it with " +
                "tools/android/build_bloodframe.sh")
        }
        val missing = sources.filterNot { it.isFile } + listOf(libcxxShared.get().asFile).filterNot { it.isFile }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Missing native libraries:\n  " + missing.joinToString("\n  ") +
                    "\nBuild them first: EDITION=$meEdition tools/android/build_native.sh app $meNativeConfig",
            )
        }
    }
    from(sources)
    from(libcxxShared)
    from(bloodframe) {
        // Absent: nothing copied (a warning in doFirst).
    }
    into(stagedJniLibs.map { it.dir("arm64-v8a") })
}

tasks.named("preBuild") {
    dependsOn(collectNativeLibs)
}
