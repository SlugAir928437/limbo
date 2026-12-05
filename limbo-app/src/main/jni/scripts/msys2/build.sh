#!/bin/bash
# Windows + MSYS2 下的构建入口（在 MSYS2 的 bash 里运行，不是 cmd/PowerShell）。
#
# 前置条件（详见 scripts/msys2/README.md）：
#   * MSYS2 安装好 base-devel git python python-pip meson ninja pkgconf gcc
#     glib2 glib2-devel unzip zip gawk bison flex gettext texinfo wget rsync
#     bc cpio dos2unix patch
#   * NDK r28c（或 r23+）解压好，通过 NDK_ROOT 指过去，例如
#       export NDK_ROOT=/j/ndk/android-ndk-r28c
#
# 用法（在本目录下）：
#   bash scripts/msys2/build.sh                 # 等价于 make limbo（默认特性集）
#   bash scripts/msys2/build.sh fetch           # 只拉依赖
#   bash scripts/msys2/build.sh ndk             # 只编 NDK 模块
#   bash scripts/msys2/build.sh config-qemu qemu
# 任何目标都可以追加 make 变量覆盖，例如：
#   bash scripts/msys2/build.sh limbo BUILD_GUEST=aarch64-softmmu
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
jni_root="$(cd "$here/../.." && pwd)"

export NDK_ROOT="${NDK_ROOT:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK_ROOT" ] || [ ! -d "$NDK_ROOT/toolchains/llvm/prebuilt/windows-x86_64" ]; then
    echo "build.sh: 请先 export NDK_ROOT=<NDK 解压目录>（需要 windows-x86_64 工具链）" >&2
    exit 1
fi
export ANDROID_NDK_ROOT="$NDK_ROOT"
export NDK_ENV="${NDK_ENV:-windows-x86_64}"

export BUILD_HOST="${BUILD_HOST:-arm64-v8a}"
export BUILD_GUEST="${BUILD_GUEST:-x86_64-softmmu}"
export BUILD_THREADS="${BUILD_THREADS:-$(nproc)}"

# 最小特性集：只编 SDL2 显示 + QEMU 本体。
# GTK/SPICE/VirGL/ANGLE/Mesa zink/DXVK/EDK2 都需要额外的宿主工具链
# （epoxy/gtk4android 前缀、glslangValidator、patchelf 等），在 MSYS2 上还没打通，
# 需要时可以自己覆盖成 true 再试。
export USE_SDL="${USE_SDL:-true}"
export USE_GTK="${USE_GTK:-false}"
export USE_SPICE="${USE_SPICE:-false}"
export USE_VIRGL="${USE_VIRGL:-false}"
export USE_VIRGL_ZINK="${USE_VIRGL_ZINK:-false}"
export USE_ANGLE="${USE_ANGLE:-false}"
export USE_DXVK="${USE_DXVK:-false}"
export USE_EDK2="${USE_EDK2:-false}"

cd "$jni_root"
if [ "$#" -eq 0 ]; then
    set -- limbo
fi
exec make "$@"
