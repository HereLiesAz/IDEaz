pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
// foojay-resolver-convention was removed. (An earlier changelog claimed this cleared
// the Netty/BouncyCastle/Jackson/Commons-Lang/HttpClient dependency CVEs — that was a
// misdiagnosis. Those libraries are NOT transitive deps of this settings-classpath
// plugin; they come from real app dependencies — google-genai (Jackson at runtime;
// Netty via grpc-netty on the unit-test classpath), Robolectric (BouncyCastle), and
// AGP's androidLintTool (commons-lang3 + BouncyCastle) — and are now pinned to patched
// versions via the root-level `subprojects { configurations.all { resolutionStrategy { ... } } }`
// block in this repo's root build.gradle.kts, so every module inherits the same pins.)
//
// Gradle still resolves the jvmToolchain(21) request in app/build.gradle.kts,
// just from locally-installed JDKs (CI installs one via actions/setup-java).
// If a fresh dev machine doesn't have JDK 21, the build now fails fast
// instead of auto-downloading via Foojay — install Temurin 21 once.
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository { maven { url = uri("https://raw.githubusercontent.com/HereLiesAz/AzNavRail/update-maven/") } }
            filter { includeModule("com.github.HereLiesAz.AzNavRail", "aznavrail-updates-compat"); includeModule("com.github.HereLiesAz.AzNavRail", "aznavrail-updates-play-compat") }
        }
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }

        // Toolchains for the wasmJs target (Node.js, Yarn, Binaryen). The Kotlin
        // Gradle plugin normally adds these download repositories to the project
        // itself, which FAIL_ON_PROJECT_REPOS refuses; the root build script turns
        // that off (downloadBaseUrl = null) and they are declared here instead.
        ivy("https://nodejs.org/dist") {
            name = "Node.js distributions"
            patternLayout { artifact("v[revision]/[artifact](-v[revision]-[classifier]).[ext]") }
            metadataSources { artifact() }
            content { includeModule("org.nodejs", "node") }
        }
        ivy("https://github.com/yarnpkg/yarn/releases/download") {
            name = "Yarn distributions"
            patternLayout { artifact("v[revision]/[artifact](-v[revision]).[ext]") }
            metadataSources { artifact() }
            content { includeModule("com.yarnpkg", "yarn") }
        }
        ivy("https://github.com/WebAssembly/binaryen/releases/download") {
            name = "Binaryen distributions"
            patternLayout { artifact("version_[revision]/[artifact]-version_[revision]-[classifier].[ext]") }
            metadataSources { artifact() }
            content { includeModule("com.github.webassembly", "binaryen") }
        }
    }
}

rootProject.name = "IDEaz"
include(":app")

// Install-time dynamic feature module holding the ~4.5 MB bundled web runtime
// (Babel, React UMD/shims, ideaz-loader) served by WebProjectPathHandler. Split
// out of the base so Play can manage it as its own module; see docs/build_pipeline.md
// ("Modular delivery") for the install-time vs on-demand trade-off.
include(":webruntime")

