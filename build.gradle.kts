plugins {
    // Declared here with `apply false` so every plugin's version is resolved once,
    // at the root, and subprojects can apply them by alias without a version. The
    // Kotlin Multiplatform plugin in particular must be declared this way: AGP
    // puts Kotlin on the build classpath itself, so a versioned request from a
    // subproject fails with "already on the classpath with an unknown version".
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.dynamic.feature) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Dependency resolution rules for EVERY module, not just :app.
//
// These lived in app/build.gradle.kts as `configurations.all { ... }`. That form
// is per-project: it covered :app's configurations and nothing else. :webruntime
// depends on :app, so it inherits the dependencies but resolves them under its
// own rules — which were none. Its releaseRuntimeClasspath therefore kept Jackson
// at the version google-genai requests (2.17.2) while :app's was forced to
// 2.18.10, and dependency-submission.yml submits both modules, so the SBOM
// reported a vulnerable Jackson that :app had already been patched against.
// Seven Dependabot alerts (#56, #57, #58, #59, #81, #83, #95) tracked exactly
// that copy.
//
// `subprojects` puts the rules where a new module inherits them by default,
// rather than by someone remembering to copy this block into it.
subprojects {
    configurations.all {
        resolutionStrategy {
            force("androidx.concurrent:concurrent-futures:1.3.0")
            force("androidx.concurrent:concurrent-futures-ktx:1.3.0")

            // Security: pin transitive libraries flagged by Dependabot to patched versions.
            // Jackson (via google-genai) and bcprov (GithubSecretBox) ship in the APK.
            // The remaining copies are limited to test / lint-tooling classpaths:
            // bcpkix/bcutil via Robolectric or AGP, commons-lang3 via AGP's lint tools,
            // and Netty via grpc-netty on the unit-test classpath. Pin every occurrence;
            // .github/workflows/dependency-submission.yml submits only the release
            // runtime graph (what can actually ship), while local/CI resolution stays
            // hardened on every configuration, in every module (see the `subprojects`
            // comment above this block).
            // The earlier foojay-resolver removal in settings.gradle.kts did not address
            // these dependencies because that plugin was never their source.
            force(
                "org.bouncycastle:bcprov-jdk18on:1.87",
                "org.bouncycastle:bcpkix-jdk18on:1.87",
                "org.bouncycastle:bcutil-jdk18on:1.87",
                "org.apache.commons:commons-lang3:3.22.0",
             
                "com.google.protobuf:protobuf-kotlin:4.37.1",
                "com.google.protobuf:protobuf-java:4.37.1",
               
            )
            dependencySubstitution {
                substitute(module("com.google.protobuf:protobuf-javalite"))
                    .using(module("com.google.protobuf:protobuf-java:4.36.2"))
                    .because("Android cannot have both javalite and full protobuf-java on the same classpath")
            }
            eachDependency {
                when {
                    // Jackson arrives as core/databind/annotations + datatype modules and a
                    // BOM; pin the whole family to one current release - currently 2.23.0
                    // (2026-11-30, the latest stable; moved off the 2.18.x line, whose last
                    // release 2.18.11 closed GHSA-p6pp-m3f8-5c89, GHSA-7hhh-6rmp-j9qf,
                    // GHSA-cxp5-3px4-pw24 and GHSA-wv8q-qhhj-9h54, Dependabot #99-#102;
                    // 2.18.10 was the last affected 2.18 release for all four).
                    // The 2.18.x -> 2.23 move is not yet compiled in CI; the history below
                    // is the reason to read any `:app:packageRelease` failure first. See docs/TODO.md's Production Readiness section for
                    // the alert history.
                    //
                    // Two early attempts (2026-08-16, 2026-08-17) reverted this same version
                    // bump - a simultaneous Netty bump hanging CI, then an opaque, stack-
                    // trace-free `:app:packageDebug` failure. Neither reproduced once this was
                    // pinned to 2.18.10 in isolation (2026-08-21): `packageDebug`,
                    // `checkDebugDuplicateClasses`, and a full `./gradlew build` all passed,
                    // confirmed by `:app:dependencies` that every Jackson module resolved to
                    // 2.18.10 with no conflicts.
                    //
                    // "Every Jackson module" turned out to mean :app's, only. This was
                    // `configurations.all` in app/build.gradle.kts, a per-project block, so it
                    // never reached :webruntime - which pulled Jackson 2.17.2 straight from
                    // google-genai's own requested version. dependency-submission.yml submits
                    // both modules' releaseRuntimeClasspath, so the SBOM carried both versions,
                    // and Dependabot kept flagging seven CVEs (#56, #57, #58, #59, #81, #83,
                    // #95) against a Jackson this repo had already patched in :app (2026-08-23).
                    // Moving this whole `resolutionStrategy` to `subprojects` (see file-level
                    // comment above) is what actually closes them.
                    // jackson-annotations is released at the minor version only ("2.23", never
                    // "2.23.0"; there is no 2.23.0 on Maven Central), so it needs its own case.
                    requested.group == "com.fasterxml.jackson.core" &&
                        requested.name == "jackson-annotations" ->
                        useVersion("2.23")
                    requested.group.startsWith("com.fasterxml.jackson") ->
                        useVersion("2.23.0")
                    // Netty arrives as ~11 modules via grpc-netty (unit-test only). Pin the
                    // io.netty group to the latest patched 4.1.x — staying off 4.2.x, which
                    // grpc-netty does not support. (netty-tcnative tracks a separate scheme.)
                    requested.group == "io.netty" &&
                        requested.name.startsWith("netty-") &&
                        !requested.name.startsWith("netty-tcnative") ->
                        useVersion("4.1.141.Final")
                }
            }
        }
    }
}

// Distribution split.
//
// `release` remains the GitHub distribution so the existing GitHub-release
// pipeline, artifact names, and update path do not change. `play` is cloned from
// the fully configured release build only after :app's own DSL has finished, then
// compile-time disables the external-app automation/overlay surface. GitHub-only
// permissions/services live in src/debug + src/release manifests, so the Play AAB
// does not declare them at all.
project(":app") {
    plugins.withId("com.android.application") {
        extensions.getByType<com.android.build.api.variant.ApplicationAndroidComponentsExtension>()
            .finalizeDsl { android ->
                android.buildTypes.getByName("debug").apply {
                    buildConfigField("String", "DISTRIBUTION", "\"github\"")
                    buildConfigField("boolean", "EXTERNAL_AI_AUTOMATION", "true")
                    buildConfigField("boolean", "EXTERNAL_AI_OVERLAY", "true")
                }
                val release = android.buildTypes.getByName("release").apply {
                    buildConfigField("String", "DISTRIBUTION", "\"github\"")
                    buildConfigField("boolean", "EXTERNAL_AI_AUTOMATION", "true")
                    buildConfigField("boolean", "EXTERNAL_AI_OVERLAY", "true")
                }
                android.buildTypes.create("play").apply {
                    initWith(release)
                    matchingFallbacks += listOf("release")
                    buildConfigField("String", "DISTRIBUTION", "\"play\"")
                    buildConfigField("boolean", "EXTERNAL_AI_AUTOMATION", "false")
                    buildConfigField("boolean", "EXTERNAL_AI_OVERLAY", "false")
                }
            }
    }
}

// Dynamic features must expose the same named build type as the base app. The
// Play variant contains exactly the same bundled web runtime assets; only the
// base app's privileged manifest surface differs.
project(":webruntime") {
    plugins.withId("com.android.dynamic-feature") {
        extensions.getByType<com.android.build.api.variant.DynamicFeatureAndroidComponentsExtension>()
            .finalizeDsl { android ->
                val release = android.buildTypes.getByName("release")
                android.buildTypes.create("play").apply {
                    initWith(release)
                    matchingFallbacks += listOf("release")
                }
            }
    }
}

// wasmJs toolchains resolve from the repositories declared in settings.gradle.kts
// (see the comment there); stop the Kotlin plugin adding its own.
allprojects {
    plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.nodejs.WasmNodeJsPlugin> {
        extensions.getByType<org.jetbrains.kotlin.gradle.targets.wasm.nodejs.WasmNodeJsEnvSpec>().downloadBaseUrl.set(null as String?)
    }
    plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.nodejs.WasmNodeJsRootPlugin> {
        extensions.getByType<org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnRootEnvSpec>().downloadBaseUrl.set(null as String?)
    }
    plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenPlugin> {
        extensions.getByType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec>().downloadBaseUrl.set(null as String?)
    }
}
