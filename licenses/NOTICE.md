# Relay and third-party software

Relay's own source is licensed under GNU GPL version 3 only (GPL-3.0-only); see LICENSE at the repository root and GPL-3.0.txt here. Third-party components retain their own licenses and copyright notices. This directory also goes into the APK assets. The release's relay-source.zip identifies the exact Relay source commit; DEPENDENCIES.txt records Gradle's resolved release runtime dependency graph and native audio build metadata. Since v0.1.19, relay-source.zip also includes the complete pinned FFmpeg source archive under Relay-source/third-party/ffmpeg/.

| Component | Version / license | Source |
| --- | --- | --- |
| TDLib core, native library and Java bindings | Community AAR `io.github.tdlib-android:core:0.1.4`, declared TDLib 1.8.71, Boost Software License 1.0 | [AAR release and sources/build scripts](https://github.com/AkashPriyadarshii/tdlib-android/releases/tag/v0.1.4), [TDLib upstream](https://github.com/tdlib/td) |
| AndroidX Core | 1.13.1, Apache 2.0 | [AndroidX](https://github.com/androidx/androidx) |
| AndroidX WindowManager / Window Java adapter | 1.4.0, Apache 2.0 | [AndroidX WindowManager](https://developer.android.com/jetpack/androidx/releases/window) |
| Kotlin coroutines / other transitive AndroidX components | resolved versions in DEPENDENCIES.txt; review applicable Apache 2.0 notices | [Kotlin coroutines](https://github.com/Kotlin/kotlinx.coroutines) |
| AndroidX Media3 ExoPlayer and UI | 1.6.1, Apache 2.0 | [Media3 1.6.1](https://github.com/androidx/media/tree/1.6.1) |
| Relay Matroska extractor backport | Media3 1.6.1, Apache 2.0; modified and renamed source with bounded zlib subtitle decoding adapted from [PR #3595](https://github.com/androidx/media/pull/3595) | [Original extractor](https://github.com/androidx/media/blob/1.6.1/libraries/extractor/src/main/java/androidx/media3/extractor/mkv/MatroskaExtractor.java); retained AOSP copyright and modification notice in source; see Apache-2.0.txt |
| Media3 FFmpeg audio renderer and JNI bridge | 1.6.1, Apache 2.0; unmodified upstream Java/C++ with a local build definition | [Exact upstream commit](https://github.com/androidx/media/tree/839c4a90f2ab36e48be73e1b5e907f3283dce72e/libraries/decoder_ffmpeg) |
| FFmpeg native code | 6.1.7, source generally LGPL-2.1-or-later; compiled with GPLv3+ enabled | [Exact source commit](https://github.com/FFmpeg/FFmpeg/tree/64f08760e20e4b48b5278f1cc1f8829f3c198f5c) |
| XZ for Java (bounded 7z metadata only) | 1.10, 0BSD | [XZ for Java v1.10](https://github.com/tukaani-project/xz-java/tree/v1.10), see 0BSD-XZ.txt |
| ZXing Core | 3.5.4, Apache 2.0 | [ZXing 3.5.4](https://github.com/zxing/zxing/tree/zxing-3.5.4) |
| Kotlin runtime | resolved version in DEPENDENCIES.txt, Apache 2.0 | [Kotlin](https://github.com/JetBrains/kotlin) |
| OpenSSL (native TDLib build dependency) | community v0.1.4 Dockerfile declares OpenSSL 3.5.9, Apache 2.0 | [OpenSSL source](https://github.com/openssl/openssl/tree/openssl-3.5.9) |

The direct declared permissive licenses are compatible with GPLv3. This is not a complete audit of the native AAR or all transitive components. In particular, the v0.1.4 upstream Dockerfile falls back to the TDLib master branch if its requested version cannot be checked out, so the declared TDLib version alone does not establish the exact native revision. Verify the actual resolved AAR, its native dependency versions, copyright/NOTICE files and corresponding component source/build information before promoting a production stable release. Do not redistribute components without satisfying their individual notice and source obligations. This file is a provenance guide, not a claim that the prebuilt library is independently audited or reproducible.


## Native audio build

Relay compiles FFmpeg from the pinned 6.1.7 commit using NDK 27.2.12479018 and CMake 3.22.1. The source is not an opaque prebuilt dependency. The build enables GPL and version 3 for the statically linked JNI library; it does not enable nonfree components. Only AC-3, E-AC-3, DTS (dca), TrueHD, MLP and ALAC decoders are explicitly enabled; FFmpeg may select required internal helpers. Programs, networking, containers, filters and video decoding are not enabled. The exact complete FFmpeg source and build metadata accompany release APKs in the source ZIP; the tracked build script and CMake definition describe how to reproduce the native library. Original upstream copyright notices are retained in the vendored bridge and corresponding source. See GPL-3.0.txt, Apache-2.0.txt, LGPL-2.1.txt and LGPL-3.0.txt. GPL/LGPL copyright licenses do not confer patent or trademark rights; codec patent applicability varies by jurisdiction, and Relay does not claim Dolby or DTS certification or universal patent clearance.
