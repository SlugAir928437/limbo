# Limbo Emulator (QEMU for Android)

Limbo 是一款运行在 Android 上的虚拟机模拟器，基于 [QEMU](https://www.qemu.org/) 深度定制，可模拟多种 CPU/系统架构，让手机也能运行完整的 x86、ARM 甚至 IA-64 操作系统（如 Windows IA-64、嵌入式系统等）。

本项目在此前的 Limbo（原作者 limboemu）基础上，扩展了 **IA-64** 架构模拟支持，并通过 GTK 4 图形栈在 Android 上提供接近原生的窗口化渲染体验。

<a target="_blank" href="https://qm.qq.com/cgi-bin/qm/qr?k=mTIyJOhPezkCC7iG3d1UMHbIFSUGaOoj&jump_from=webapi&authKey=7VDZdEA6nTlt0p9HkjiG+L7O0YWu+CCRb9UwQqhuZNeRS2HPjXiodjSViNZF2TW2"><img border="0" src="https://github.com/user-attachments/assets/b0f2c46f-a789-4e5a-b5ab-484c7059e77f" alt="QEMU交流1群" title="QEMU交流1群"></a>

## 1. 编译

### 1.1 准备材料

1. Linux / MacOS
2. 确保主机已安装 Android NDK r28c 且已将 NDK 根目录添加到 PATH

### 1.2 安装依赖

以 Ubuntu 为例：
```shell
apt-get install make autoconf automake git binutils python3 \
libtool-bin pkg-config flex bison gettext texinfo rsync patch \
gtk-doc-tools python3-pip ninja-build meson libglib2.0-dev \
nasm acpica-tools uuid-dev device-tree-compiler gcc-multilib \
xz-utils patchelf python3-mako glslang-tools
```

如果需要 EDK2 固件的编译，则需要额外安装：
```shell
apt-get install gcc-aarch64-linux-gnu gcc-arm-linux-gnueabi gcc-arm-linux-gnueabihf
```

> [!IMPORTANT]
>
> 项目要求 meson 版本 >= 1.4.0 ，如果本机 meson 版本过旧，您需要更新 meson 。
>
> 可尝试使用以下命令更新 meson ：
>
> `python3 -m pip install --upgrade 'meson>=1.4.0'`

### 1.3 根据自己的需求启用/禁用功能
```shell
cd limbo-app/src/main/jni
export BUILD_THREADS=$(nproc --all)
export BUILD_GUEST='x86_64-softmmu,x86-softmmu,aarch64-softmmu,arm-softmmu,ia64-softmmu'
export BUILD_HOST='arm64-v8a'
# 平台特性宏（仅告诉源码构建平台可用哪些 bionic 特性，不抬高设备 API 下限）
export USE_NDK_PLATFORM21=true
export USE_NDK_PLATFORM26=true
# 编译选项
export USE_OPTIMIZATION=true
export USE_SECURITY=true
# 功能开关
export USE_GTK=true
export USE_SDL=true
export USE_SDL_AUDIO=true
export USE_AAUDIO=true
export USE_KVM=true
export USE_SPICE=true

export USE_VIRGL=true
export USE_VIRGL_VENUS=true
export USE_VIRGL_ZINK=true
export USE_ANGLE=true

export USE_DXVK=true
export USE_TURNIP=true
# Mali GPU 的 Vulkan ICD（Adreno/Turnip 之外的设备）；构建期拉上游预编译包
export USE_PANVK=true
# 客户机固件
export USE_EDK2=false
```
### 1.4 编译 jni 库
```shell
make limbo
```

### 1.5 编译 Debug App
```shell
./gradlew assembleDebug
```

## 2. 特别感谢
### 2.1 引用组件
* [limboemu/limbo](https://github.com/limboemu/limbo)（原版）
* [GNOME/gtk](https://github.com/GNOME/gtk)（实现 GTK 显示）
* [syunnPC/qemu-system-ia64](https://github.com/syunnPC/qemu-system-ia64)（IA-64 架构模拟支持）
* [WJNKAC/qemu-acce-test](https://github.com/WJNKAC/qemu-acce-test)（henge 加速）
* [AnyLaySys/qemu-gunyah](https://github.com/AnyLaySys/qemu-gunyah)（gunyah 加速）
* [AnyLaySys/edk2-aarch64-gunyah](https://github.com/AnyLaySys/edk2-aarch64-gunyah)（gunyah 加速专有 edk2 固件）
* [AnyLaySys/qemu-gzvm](https://github.com/AnyLaySys/qemu-gzvm)（gzvm 加速）
* [AnyLaySys/edk2-aarch64-gzvm](https://github.com/AnyLaySys/edk2-aarch64-gzvm)（gzvm 加速专有 edk2 固件）
* [AnyLaySys/als](https://github.com/AnyLaySys/als)（AGL 显示通道接口设计）
* [ruvolof/nc-for-android](https://github.com/ruvolof/nc-for-android)（实现 QEMU Console）
* [rosuH/AndroidFilePicker](https://github.com/rosuH/AndroidFilePicker)（文件选取器）
* [getActivity/XXPermissions](https://github.com/getActivity/XXPermissions)（权限请求器）
* [mesa3d/mesa](https://gitlab.freedesktop.org/mesa/mesa)（Zink 渲染后端 libEGL_zink / libGLESv2_zink；以及 freedreno/Turnip Vulkan 驱动）
* [Llerey/panvk-kbase-android](https://github.com/Llerey/panvk-kbase-android)（zink 的 Android 表面 `VK_KHR_android_surface` 实现参考）
* [zenithblue-oss/panvk-kbase-android](https://github.com/zenithblue-oss/panvk-kbase-android)（Mali GPU 的 PanVK/mali_kbase Vulkan ICD，随包分发）
* [doitsujin/dxvk](https://github.com/doitsujin/dxvk)（D3D9/D3D11 → Vulkan 翻译层，qemu-vmvga 的 3D 后端）
* [KhronosGroup/Vulkan-Loader](https://github.com/KhronosGroup/Vulkan-Loader)（随包的 Vulkan loader，v1.3.261）

### 2.2 仓库维护者

[![SlugAir928437/limbo contributors](https://shieldcn.dev/contributors/SlugAir928437/limbo.svg?title=false&mode=light)](https://github.com/SlugAir928437/limbo/graphs/contributors)

## 3. Star History

<a href="https://www.star-history.com/?repos=slugair928437%2Flimbo&type=date&legend=top-left">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=slugair928437/limbo&type=date&theme=dark&legend=top-left" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=slugair928437/limbo&type=date&legend=top-left" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=slugair928437/limbo&type=date&legend=top-left" />
 </picture>
</a>

## 4. License

本项目沿用 Limbo/QEMU 的相关开源 License，见 [LICENSE](LICENSE) 与 [NOTICE](NOTICE)。

主许可证为 GPLv3（全文见 [LICENSE](LICENSE)）。随 APK 分发的第三方组件
（GTK、SDL2、Mesa/Turnip、DXVK、Vulkan-Loader 等）的归属与许可证见
[NOTICE](NOTICE)，各许可证全文在 [LICENSES/](LICENSES/) 目录：

* `LICENSES/zlib-dxvk.txt` —— DXVK（zlib/libpng）
* `LICENSES/Apache-2.0.txt` —— Khronos Vulkan-Loader（Apache-2.0）
* `LICENSES/Mesa.txt` —— Mesa / Turnip（MIT）
