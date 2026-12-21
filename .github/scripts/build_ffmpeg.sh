#!/usr/bin/env bash
# Build the pinned FFmpeg audio-only decoder and the unmodified Media3 1.6.1
# JNI bridge for every ABI. No prebuilt third-party binaries or full FFmpeg CLI.
set -euo pipefail
export LC_ALL=C
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WORK="$ROOT/.relay-ffmpeg"
SOURCE="$WORK/source"
FFMPEG_COMMIT=64f08760e20e4b48b5278f1cc1f8829f3c198f5c # n6.1.7
NDK_VERSION=27.2.12479018
CMAKE_VERSION=3.22.1
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
: "${SDK:?Set ANDROID_HOME or ANDROID_SDK_ROOT}"
NDK="$SDK/ndk/$NDK_VERSION"
CMAKE="$SDK/cmake/$CMAKE_VERSION/bin/cmake"
[[ "$(uname -s)" == Linux ]] || { echo 'Build the native audio extension on Linux/WSL or GitHub Actions.' >&2; exit 1; }
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
[[ -x "$TOOLCHAIN/llvm-ar" && -x "$CMAKE" ]] || {
    echo "Install NDK $NDK_VERSION and CMake $CMAKE_VERSION using sdkmanager." >&2; exit 1;
}
mkdir -p "$WORK"
if [[ ! -d "$SOURCE/.git" ]]; then
    git init -q "$SOURCE"
    git -C "$SOURCE" remote add origin https://github.com/FFmpeg/FFmpeg.git
    git -C "$SOURCE" fetch --no-tags --depth=1 origin "$FFMPEG_COMMIT"
    git -C "$SOURCE" checkout --detach FETCH_HEAD
fi
[[ "$(git -C "$SOURCE" rev-parse HEAD)" == "$FFMPEG_COMMIT" && -z "$(git -C "$SOURCE" status --porcelain --untracked-files=all)" ]] || {
    echo 'FFmpeg source checkout is not the pinned clean revision. Remove .relay-ffmpeg/source and retry.' >&2; exit 1;
}
[[ "$(cat "$SOURCE/RELEASE")" == 6.1.7 ]]
# Safe to remove only generated build outputs, never user source.
rm -rf "$WORK/build" "$WORK/jniLibs"
mkdir -p "$WORK/build" "$WORK/jniLibs"
JOBS="$(nproc)"
(( JOBS <= 4 )) || JOBS=4
for ABI in armeabi-v7a arm64-v8a x86 x86_64; do
    case "$ABI" in
        armeabi-v7a) ARCH=arm; CPU=armv7-a; TRIPLE=armv7a-linux-androideabi; EXTRA=(--extra-cflags='-march=armv7-a -mfloat-abi=softfp' --extra-ldflags='-Wl,--fix-cortex-a8') ;;
        arm64-v8a) ARCH=aarch64; CPU=armv8-a; TRIPLE=aarch64-linux-android; EXTRA=() ;;
        x86) ARCH=x86; CPU=i686; TRIPLE=i686-linux-android; EXTRA=(--disable-asm) ;;
        x86_64) ARCH=x86_64; CPU=x86-64; TRIPLE=x86_64-linux-android; EXTRA=(--disable-asm) ;;
    esac
    BUILD="$WORK/build/$ABI"
    PREFIX="$BUILD/install"
    mkdir -p "$BUILD/ffmpeg"
    (
        cd "$BUILD/ffmpeg"
        "$SOURCE/configure" \
            --prefix="$PREFIX" --libdir="$PREFIX/lib" --target-os=android --enable-cross-compile \
            --arch="$ARCH" --cpu="$CPU" \
            --cc="$TOOLCHAIN/${TRIPLE}26-clang" --cxx="$TOOLCHAIN/${TRIPLE}26-clang++" \
            --ar="$TOOLCHAIN/llvm-ar" --nm="$TOOLCHAIN/llvm-nm" \
            --ranlib="$TOOLCHAIN/llvm-ranlib" --strip="$TOOLCHAIN/llvm-strip" \
            --enable-static --disable-shared --enable-pic \
            --disable-everything --disable-autodetect --disable-network \
            --disable-doc --disable-programs --disable-avdevice --disable-avformat \
            --disable-swscale --disable-postproc --disable-avfilter --disable-symver \
            --disable-hwaccels --enable-avcodec --enable-avutil --enable-swresample \
            --enable-gpl --enable-version3 \
            --enable-decoder=ac3,eac3,dca,truehd,mlp,alac \
            "${EXTRA[@]}"
        make -j"$JOBS"
        make install
    )
    "$CMAKE" -S "$ROOT/app/src/main/cpp" -B "$BUILD/jni" \
        -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-26 \
        -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
        -DFFMPEG_ROOT="$PREFIX"
    "$CMAKE" --build "$BUILD/jni" --parallel "$JOBS"
    mkdir -p "$WORK/jniLibs/$ABI"
    cp "$BUILD/jni/libffmpegJNI.so" "$WORK/jniLibs/$ABI/"
    "$TOOLCHAIN/llvm-strip" --strip-unneeded "$WORK/jniLibs/$ABI/libffmpegJNI.so"
    echo "Built FFmpeg audio decoder for $ABI"
done
# Corresponding source, including original license/copyright notices, for every
# shipped native binary. Included in the release's relay-source.zip.
git -C "$SOURCE" archive --format=tar.gz --prefix=ffmpeg-6.1.7/ \
    --output="$WORK/ffmpeg-source.tar.gz" "$FFMPEG_COMMIT"
printf 'FFmpeg 6.1.7 (%s); GPLv3+ build; NDK %s; CMake %s; audio decoders: ac3,eac3,dca,truehd,mlp,alac\n' \
    "$FFMPEG_COMMIT" "$NDK_VERSION" "$CMAKE_VERSION" > "$WORK/BUILD-INFO.txt"
