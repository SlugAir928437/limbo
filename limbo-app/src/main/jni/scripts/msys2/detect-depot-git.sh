#!/bin/sh
# 打印一个 depot_tools bootstrap 认得的 git 目录（POSIX 形式），找不到就什么都不输出。
#
# 背景：depot_tools 的 bootstrap/bootstrap.py -> search_win_git_directory() 只接受
# 两种 git 安装：
#   1) Git for Windows：<root>/cmd/git.exe（它靠 cmd\git.exe 这个布局往上找 root，
#      再检查 root/bin/bash.exe、root/usr/bin/ssh.exe 才认）；
#   2) MSYS2 现代子系统：<root>/ucrt64/bin/git.exe 或 clang64 / clangarm64。
# MSYS2 默认的 /usr/bin/git.exe（msys 子系统）两种都不是，于是 bootstrap 直接
# 报 "Git was not found in PATH"，gclient 连参数都没解析就退出。
#
# 输出示例：/j/Git/cmd 或 /ucrt64/bin
# 找不到时以 0 退出且无输出（调用方据此保持原 PATH 不变），Linux/macOS 上同理。

command -v where >/dev/null 2>&1 || exit 0
command -v cygpath >/dev/null 2>&1 || exit 0

emit_if_ok() {
    u="$1"
    [ -n "$u" ] || return 1
    case "$u" in
        */ucrt64/bin | */clang64/bin | */clangarm64/bin)
            [ -x "$u/git.exe" ] && { printf '%s\n' "$u"; exit 0; }
            return 1
            ;;
    esac
    # Git for Windows：<root>/cmd/git.exe + <root>/git-bash.exe
    [ -x "$u/git.exe" ] && [ -x "$u/../git-bash.exe" ] && { printf '%s\n' "$u"; exit 0; }
    return 1
}

# 1) PATH 里的（where 走 Windows 侧 PATH）
for p in $(where git 2>/dev/null | tr -d '\r'); do
    [ -n "$p" ] || continue
    emit_if_ok "$(cygpath -u "$(dirname "$p")" 2>/dev/null)"
done

# 2) 常见安装位置兜底：git 装了但没进 PATH 的情况
for d in \
    "/c/Program Files/Git/cmd" \
    "/c/Program Files (x86)/Git/cmd" \
    "$HOME/AppData/Local/Programs/Git/cmd"; do
    emit_if_ok "$d"
done

exit 0
