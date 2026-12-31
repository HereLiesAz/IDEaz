# Lessons

- 2026-12-31: Pin Android `compileSdk` to the minimum API level required by the highest AAR metadata in the resolved graph. For API 37 minor releases, `compileSdk = 37` means 37.0; use the AGP `release(37) { minorApiLevel = 2 }` DSL for 37.2. Keep `targetSdk` and `minSdk` unchanged unless runtime behavior or device support is intentionally changing.

- 2026-12-31: After a dependency-metadata fix makes Gradle reach Kotlin compilation, inspect the first compiler diagnostic instead of treating the build as verified. Compose Material3 scope extensions such as `ExposedDropdownMenu` still need their explicit package import.

- 2026-12-31: When a UI implementation moves into a shared library, remove app tests that call private implementation helpers no longer exported by the library. Keep tests for the app's own policy and for public library contracts; geometry internals belong in the library's tests.

- 2026-12-31: JGit 8.0.0 raises its minimum runtime to Java 25. Keep JDK 21 workflows on JGit 7.8.1 or another verified Java-21-compatible release; a newer JGit major can break runtime tests even when project toolchains and CI are correctly set to 21.

- 2026-12-31: Wrangler pins Miniflare's transitive `ws` version. When Dependabot cannot patch `ws` independently, upgrade Wrangler and use a same-major `ws` override only after regenerating the lockfile and running the Worker tests/typecheck on a supported Node runtime.
