#!/bin/bash
# 在 MSYS2 / Windows 上驱动 Android NDK 的构建系统（jni/Makefile 的 ndk 目标）。
#
# 这里要绕开两个 Windows 专属问题：
#  1) NDK 自带的 make.exe（ndk-build.cmd 内部调用的那个）解析本项目的
#     jni/Application.mk 时会 access violation（0xc0000005，进程直接退出）。
#     所以改用 MSYS2 的 make 直接 include build/core/build-local.mk。
#  2) build/core/definitions-host.mk 在 HOST_OS=windows 时把 host-mkdir /
#     host-rm / host-rmdir / host-cp / host-mv / host-install 展开成 cmd.exe
#     语法（md ... >NUL 2>NUL || rem、del、copy、move），在 bash 里会报
#     "/bin/bash: 行 1: rem: 未找到命令" 然后 127 失败。这里用命令行变量把它们
#     覆盖成 POSIX 命令（命令行变量优先级高于 makefile 内的赋值）。
#
# 用法：NDK_ROOT=/path/to/ndk bash ndk-build-msys.sh [-j N] [clean]
set -u

NDK_ROOT="${NDK_ROOT:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK_ROOT" ] || [ ! -f "$NDK_ROOT/build/core/build-local.mk" ]; then
    echo "ndk-build-msys.sh: NDK_ROOT 未设置或不是有效的 NDK 目录（当前：'${NDK_ROOT:-}'）" >&2
    exit 1
fi

exec make -f "$NDK_ROOT/build/core/build-local.mk" \
    'host-mkdir=mkdir -p $1' \
    'host-rm=rm -f $1' \
    'host-rmdir=rm -rf $1' \
    'host-cp=cp -f $1 $2' \
    'host-mv=mv -f $1 $2' \
    'host-install=install -p $1 $2' \
    "$@"
