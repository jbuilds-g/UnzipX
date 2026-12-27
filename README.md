# UnzipX

A lightweight, offline-first Android archive utility. The initial development build uses Kotlin, Jetpack Compose Material 3 and a Rust ZIP engine linked through a small JNI bridge. No broad storage permission, internet permission, or tracking is used.

## Development build

Android CI tests the Rust core and Android unit tests, then builds R8-optimized, resource-shrunk signed release APKs for arm64-v8a, armeabi-v7a, x86_64 and universal on pushes and manual runs. Pull requests run tests without signing secrets. Configure KEYSTORE_BASE64, STORE_PASSWORD and KEY_PASSWORD in repository Actions secrets; the keystore alias is upload. Download APKs from Actions after a successful run.

Local prerequisites: JDK 17, Gradle 9.7.1, Android SDK 37.1, NDK 28.2.13676358, stable Rust and cargo-ndk 4.1.2. Set ANDROID_NDK_HOME to your NDK directory.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
cd native
cargo test
cargo ndk -P 24 -t arm64-v8a -t armeabi-v7a -t x86_64 -o ../app/src/main/jniLibs build --release
cd ..
gradle :app:testDebugUnitTest :app:assembleDebug
```

## Initial scope

ZIP (stored and deflate), seekable SAF input and direct descriptor output, central-directory inspection, hierarchical archive browsing with breadcrumbs and search, file and folder selection, bounded previews, fresh output folders and smart single-root flattening. The optional delete-original action requires successful full extraction. Extraction history is saved locally, including interrupted jobs. Unsafe paths, symlinks, duplicate entries, conflicting file/directory paths and excessive expansion are rejected. Extraction is sequential and currently runs while the app process is alive; failures can leave completed files in the new folder. The current limits are 100,000 entries, 16 MiB metadata paths, 32 GiB extraction output and 16 MiB preview input. Providers without seekable input are not yet supported. These are preliminary guardrails, not a security audit.

## Roadmap

- UniFFI, multi-format libarchive/7-Zip backend, 7z/RAR/TAR/XZ/Zstandard support.
- WorkManager foreground notifications, persistent jobs, bounded parallel extraction and available-space checks.
- Password support and biometric vault, batch extraction, PDF preview, DocumentsProvider, split archives and repair.
- Real-device performance measurements, fuzzing and release AAB distribution. The plan's size, memory and startup targets are not yet verified.
