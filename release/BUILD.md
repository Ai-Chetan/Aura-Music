# Build the matching unsigned Aura APK

Start in a fresh directory extracted from `Aura-source.zip`. `BUILD-REVISION.txt` identifies the Aura commit and version name for this particular build. Inside the APK the same notices are available under **Settings → About → Open-source notices** and `assets/notices/`.

Use JDK 17 (or Android Studio JBR 21), Android SDK Platform 35 and Build Tools 34.0.0. Set `JAVA_HOME` and `ANDROID_HOME` to those installations. Do not set a conflicting `ANDROID_SDK_ROOT`. The wrapper selects Gradle 8.13. For a first build, allow downloads from the configured Gradle/plugin, Google Maven, Maven Central and JitPack repositories; in a provisioned cache you can pass `--offline`. The ZIP includes library source inputs, **not** an offline mirror of every tool and compiled dependency. No signing configuration or keystore is needed.

```sh
# Use gradlew.bat on Windows; restore the executable bit on Unix if needed.
chmod +x gradlew
./gradlew --no-build-cache -I release/verify-runtime.init.gradle :app:verifyNoticeInputs :app:testDebugUnitTest :app:lintDebug :app:assembleRelease -PauraReleaseVersionName=1.0-dev
python3 release/materials.py verify-apk app/build/outputs/apk/release/app-release-unsigned.apk
```

Substitute the version name in `BUILD-REVISION.txt` if different. Use Python 3.11+ for `release/materials.py`. The APK is built from Aura source against the published dependencies, with the bytes of **all 130 resolved runtime artifacts** checked against `runtime.tsv`. The command doesn't compile each third-party library. The unsigned APK is for inspection; Android normally requires signing for installation. A production update must preserve the installed application's signing identity.

## What comes with the source

- Aura source, resources, regression tests, wrapper, project/build scripts, release scripts and dependency manifests for the specified commit.
- `third-party-sources/`: the actual archives or files listed in `sources.tsv` (file, SHA-256 of download, upstream URL). `runtime.tsv` links each runtime input to source, or records the two metadata-only artifacts. Source JARs are ZIP archives; extract them to read or edit the source. For the six Gitiles `?format=TEXT` files, the manifest hashes the base64 transport and the bundle contains the **decoded** build scripts, schema, and generated Java. Their original paths are in the manifest URLs.
- Full pinned NewPipeExtractor and nanojson fork trees; Rhino/engine and their build scripts; protobuf definitions and generation inputs; OkHttp's Public Suffix List source and generator; Media3 including its OkHttp adapter and Roboto numeric font. For these full trees use the build scripts and wrapper in each archive. If rebuilding a modified dependency, substitute the resulting module in Aura's Gradle build and regenerate the dependency checksums, source manifest and notices before distribution.
- For NewPipeExtractor, unpack `NewPipeExtractor-f9e6bb808f82.tar.gz` and run `./gradlew :extractor:jar` in its root with a JDK 11 compilation toolchain available to the wrapper. Its upstream build queries Git for a snapshot publication label even for an ordinary JAR. In a source-only extraction, run `git init` and `git -c user.name=Builder -c user.email=builder@example.invalid commit --allow-empty --no-gpg-sign -m snapshot` there first. That local label is not the upstream source identity; use the pinned archive and digest in `sources.tsv`. No publication task is needed. The bundle also supplies the Roboto 2.137 sources and build files matching the version recorded in the Media3 font.
- Native sources and CMake inputs for graphics-path and DataStore, plus LLVM runtime sources at the compiler revision recorded in their ELF binaries; emoji2 relocation/build inputs, FlatBuffers 1.12.0 and generated schema sources. `third-party-resources/` preserves Android manifests, resource XML/artwork, assets and consumer rules from the exact hash-checked Android archives. Those inputs are often missing from source JARs.

## Recreate the bundle (distributor)

For the seven Gitiles tar archives, `release/gitiles/` in Git holds the reviewed bytes matching `sources.tsv`: the server can regenerate different archive bytes for an unchanged revision. Each is checked against its original digest and included once under `third-party-sources/` in the ZIP.

From the clean, exact Git commit, prepare a working directory **outside the source tree** and set `OUT` to its absolute path. The first command copies the verified AARs there. The second uses a local source cache, downloading and verifying missing source inputs. A changed download or release binary fails verification and needs a new review. Retain the reviewed source inputs; upstream archives are not guaranteed to remain available or to be recompressed identically.

```sh
./gradlew -I release/verify-runtime.init.gradle :app:verifyNoticeInputs -PnoticeAarDir="$OUT/aars"
python3 release/materials.py bundle --aar-dir "$OUT/aars" --cache "$OUT/sources" --output "$OUT/Aura-source.zip" --version-name 1.0-dev
```

Use the intended version name in both commands that take it. Unpack the resulting ZIP, run the clean build above, compare runtime hashes and inspect the notices. As part of owner review, confirm the combined distribution terms, rights to bundled assets, corresponding-source scope, and any applicable installation-information duties. Convey source access and checksums alongside the exact approved APK; preserve access for recipients of that version. The repository's MIT license continues to identify Aura-authored code.
