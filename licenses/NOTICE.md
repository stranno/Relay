# Relay and third-party software

Relay's own source is licensed under GNU GPL version 3 only (GPL-3.0-only); see LICENSE at the repository root and GPL-3.0.txt here. Third-party components retain their own licenses and copyright notices. This directory also goes into the APK assets. The release's relay-source.zip identifies the exact Relay source commit; DEPENDENCIES.txt records Gradle's resolved release runtime dependency graph.

| Component | Version / license | Source |
| --- | --- | --- |
| TDLib core, native library and Java bindings | Community AAR `io.github.tdlib-android:core:0.1.4`, declared TDLib 1.8.71, Boost Software License 1.0 | [AAR release and sources/build scripts](https://github.com/AkashPriyadarshii/tdlib-android/releases/tag/v0.1.4), [TDLib upstream](https://github.com/tdlib/td) |
| AndroidX Core | 1.13.1, Apache 2.0 | [AndroidX](https://github.com/androidx/androidx) |
| AndroidX Media3 ExoPlayer and UI | 1.6.1, Apache 2.0 | [Media3 1.6.1](https://github.com/androidx/media/tree/1.6.1) |
| ZXing Core | 3.5.3, Apache 2.0 | [ZXing 3.5.3](https://github.com/zxing/zxing/tree/zxing-3.5.3) |
| Kotlin runtime | resolved version in DEPENDENCIES.txt, Apache 2.0 | [Kotlin](https://github.com/JetBrains/kotlin) |
| OpenSSL (native TDLib build dependency) | community v0.1.4 Dockerfile declares OpenSSL 3.5.9, Apache 2.0 | [OpenSSL source](https://github.com/openssl/openssl/tree/openssl-3.5.9) |

The direct declared permissive licenses are compatible with GPLv3. This is not a complete audit of the native AAR or all transitive components. In particular, the v0.1.4 upstream Dockerfile falls back to the TDLib master branch if its requested version cannot be checked out, so the declared TDLib version alone does not establish the exact native revision. Verify the actual resolved AAR, its native dependency versions, copyright/NOTICE files and corresponding component source/build information before promoting a production stable release. Do not redistribute components without satisfying their individual notice and source obligations. This file is a provenance guide, not a claim that the prebuilt library is independently audited or reproducible.
