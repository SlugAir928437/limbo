# Windows + MSYS2 构建说明

这套脚本让 `limbo-app/src/main/jni` 的原生构建（NDK 模块 / glib / pixman / libslirp /
QEMU）能在 Windows 的 MSYS2 环境里跑通。Linux 上的构建流程不受影响。

## 1. 装 MSYS2 工具链

```bash
pacman -Syu
pacman -S --needed base-devel git python python-pip meson ninja pkgconf gcc \
    glib2 glib2-devel unzip zip gawk bison flex gettext texinfo wget rsync \
    bc cpio dos2unix patch
```

`glib2` / `glib2-devel` 里带 `glib-compile-resources`、`glib-mkenums`、
`glib-genmarshal`、`gdbus-codegen`，glib 的安装步骤要把这些宿主工具拷进交叉前缀。

## 2. 准备 NDK

只要 r23 以上（含 r28c），解压后把路径给 `NDK_ROOT`：

```bash
export NDK_ROOT=/j/ndk/android-ndk-r28c
```

MSYS2 下不需要手动指定 `NDK_ENV`：`android-limbo-config.mak` 检测到 `uname -o`
是 `Msys` 时会自动选 `windows-x86_64`。NDK 路径里不要有空格。

## 3. 构建

```bash
cd limbo-app/src/main/jni
bash scripts/msys2/build.sh            # = make limbo（默认最小特性集）
bash scripts/msys2/build.sh fetch      # 只拉依赖
bash scripts/msys2/build.sh ndk        # 只编 NDK 模块
```

默认关掉 GTK / SPICE / VirGL / ANGLE / Mesa zink / DXVK / EDK2，只编
SDL2 显示 + QEMU 本体，产物落在 `limbo-app/src/main/obj/local/<abi>/`。
需要更多特性时覆盖环境变量，例如 `USE_DXVK=true bash scripts/msys2/build.sh`。

单个 ABI：`BUILD_HOST=armeabi-v7a BUILD_GUEST=aarch64-softmmu bash scripts/msys2/build.sh`。

## 4. Windows 上额外做的四处兼容（都已进仓库）

| 问题 | 处理 |
| --- | --- |
| NDK 自带的 `ndk-build.cmd`（内部 make.exe）解析 `jni/Application.mk` 时 access violation | `Makefile` 在检测到 MSYS2 时改用 `scripts/msys2/ndk-build-msys.sh`，用 MSYS2 的 make 驱动 `build/core/build-local.mk` |
| NDK 的 `definitions-host.mk` 在 `HOST_OS=windows` 时用 `md/del/copy/move`（cmd.exe 语法），bash 下报 `rem: 未找到命令` | 同上脚本，用命令行变量把 `host-mkdir/host-rm/host-rmdir/host-cp/host-mv/host-install` 覆盖成 POSIX 命令 |
| QEMU `configure` 用 `pwd -W` 生成 `J:/...` 形式的 meson 路径，MSYS2 的 python 当成相对路径 → `can't open file '.../build/J:/.../pyvenv/bin/meson'` | `patches/qemu-msys2-host-tools.patch`（`get_pwd` 改回 POSIX 路径） |
| QEMU 的安装树脚本要建符号链接，普通用户没权限；链接目标（如 `libfdt.a`）在配置阶段还没生成 | 同一个补丁：`scripts/symlink-install-tree.py` 改为"目标已存在就复制、否则跳过" |
| 链接命令太长时 ninja 用 response file，rsp 里的 `/j/...` 路径不会被 MSYS 转换，原生 clang 找不到库 | `android-qemu-config.mak` 在配置完成后删掉 `build.ninja` 里的 `rspfile` 规则，让命令行直接展开 |
| meson 找 zlib 时可能命中宿主 `C:/msys64/usr/lib/libz.a`（x86_64 归档） | 同上，配置前在 `obj/local/<abi>/pkgconfig` 写一份指向 NDK sysroot 的 `zlib.pc` |
| AGL 显示后端硬开时需要 epoxy/EGL（`AGL display backend requires epoxy/EGL (opengl)`） | `Makefile` 里 `USE_AGL` 跟随 `USE_VIRGL`，最小构建自动 `-Dagl=disabled` |
| `gclient sync` 报 `Failed to bootstrap depot_tools. Git was not found in PATH.` | depot_tools 的 `bootstrap/bootstrap.py` 只认 Windows 原生 git（`<root>/cmd/git.exe`）或 MSYS2 的 `ucrt64/clang64/clangarm64` 子系统 git，MSYS2 自带的 `/usr/bin/git` 它不认。`Makefile` 用 `scripts/msys2/detect-depot-git.sh` 找出来并追加到 depot_tools 的 PATH 前面；也可用 `ANGLE_DEPOT_GIT_DIR=/j/Git/cmd` 手动指定 |

### ANGLE / depot_tools 特别注意

- Windows 上必须有一个 **depot_tools 认得的 git**：装 Git for Windows（`<root>\cmd\git.exe`）
  或 `pacman -S mingw-w64-ucrt-x86_64-git`，并让它出现在 `PATH` 里。
  只装 MSYS2 默认的 `/usr/bin/git` 不够。
- 本机做法：`J:\Git\cmd` 已追加进 MSYS2 的 `PATH`（`/etc/profile.d/git-for-windows.sh`），
  所以 `where git` 能看到 `J:\Git\cmd\git.exe`。
- `gclient` 只需要 git + python3；`gn gen` 之后的 `ninja` 还要 **MSVC**：
  ANGLE 的 `angle_shader_translator` 等宿主工具要用 Visual Studio 编，
  没装 VS Build Tools 时会在 `gn gen`/`ninja` 阶段报找不到 Visual Studio。
- 想跳过整条 ANGLE 链路就用 `USE_ANGLE=false`（`build.sh` 的默认值）。

## 5. 目前还没在 Windows 上打通的部分

- **GTK4Android / epoxy**：VirGL（`virtio-gpu-gl-pci`）和 AGL 显示都依赖 gtk4android
  前缀里的 epoxy，需要先把 gtk4android 那套 meson wrap 在 MSYS2 上编出来。
- **SPICE**：需要 openssl / libjpeg-turbo / spice-protocol / spice-server 交叉编译。
- **DXVK 多版本**：需要 `meson`、`ninja`、`glslangValidator`、`patchelf`；
  MSYS2 的 `glslang`（AUR/msys 仓库里叫 `glslang`）和 `patchelf` 装上之后再开
  `USE_DXVK=true` 才可能通过。
- **APK 打包**：需要 JDK 17+ 与 Android SDK（`gradlew.bat assembleDebug`），
  和 native 构建是两条独立链路。

也就是说：本目录的脚本目前能产出 **native `.so`（QEMU + SDL2 + glib + pixman + slirp）**，
要出完整 APK 还得补 JDK/SDK 与上面这些可选组件。
