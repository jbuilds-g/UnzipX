# UnzipX

A lightweight, offline-first Android archive utility. The initial development build uses Kotlin, Jetpack Compose Material 3 and a Rust ZIP engine linked through a small JNI bridge. No broad storage permission, internet permission, tracking or release signing is used.

## Development build

Android CI tests the Rust core and Android unit tests, then builds debug APKs for arm64-v8a, armeabi-v7a, x86_64 and universal. Download from Actions after a successful run. No repository signing secrets are needed. Debug signing is automatic; debug builds from different runners may require uninstalling an earlier APK.

Local prerequisites: JDK 17, Gradle 9.7.1, Android SDK 36, NDK 28.2.13676358, stable Rust and cargo-ndk 4.1.2. Set ANDROID_NDK_HOME to your NDK directory.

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

ZIP (stored and deflate), seekable SAF input and direct descriptor output, central-directory inspection, archive browsing and search, bounded previews, fresh output folders and smart single-root flattening. Unsafe paths, symlinks, duplicate entries, conflicting file/directory paths and excessive expansion are rejected. Extraction is sequential and currently runs while the app process is alive; failures can leave completed files in the new folder. The current limits are 100,000 entries, 16 MiB metadata paths, 32 GiB extraction output and 16 MiB preview input. Providers without seekable input are not yet supported. These are preliminary guardrails, not a security audit.

## Roadmap

- UniFFI, multi-format libarchive/7-Zip backend, 7z/RAR/TAR/XZ/Zstandard support.
- WorkManager foreground notifications, persistent jobs, bounded parallel extraction and available-space checks.
- Password support and biometric vault, selective/batch extraction, PDF preview, DocumentsProvider, split archives and repair.
- Real-device performance measurements, fuzzing and release AAB/signing. The plan's size, memory and startup targets are not yet verified.
