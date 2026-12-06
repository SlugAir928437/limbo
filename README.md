# Limbo Emulator (QEMU for Android)

Limbo 是一款运行在 Android 上的虚拟机模拟器，基于 [QEMU](https://www.qemu.org/) 深度定制，可模拟多种 CPU/系统架构，让手机也能运行完整的 x86、ARM 甚至 IA-64 操作系统（如 Windows IA-64、嵌入式系统等）。

本项目在此前的 Limbo（原作者 limboemu）基础上，扩展了 **IA-64** 架构模拟支持，并通过 GTK 4 图形栈在 Android 上提供接近原生的窗口化渲染体验。

## 显示与 3D 加速（qemu-vmvga + DXVK）

客户机（例如 Windows 7）使用 VMware SVGA 驱动时，3D 呈现由宿主侧的
`qemu-vmvga` 接管：QEMU 收集客户机的 SVGA3D 命令流，交给
[DXVK](https://github.com/doitsujin/dxvk) 的 D3D9 后端翻译成 Vulkan，
渲染结果再贴回虚拟机画面。相关代码在
`limbo-app/src/main/jni/qemu/hw/display/vmware_vga_dxvk.c` 与
`vmware_vga_dxvk_wsi.c`（并入 `vmware_vga.c` 编译单元）。

三个与之相关的构建目标（都在 `limbo-app/src/main/jni` 下执行）：

| 目标 | 作用 | 产物（`jniLibs/arm64-v8a/`） |
| --- | --- | --- |
| `make dxvk` | DXVK 2.7.1（D3D9 / D3D11 / DXGI） | `libdxvk_d3d9.so` 等 |
| `make vulkan-loader` | Khronos Vulkan-Loader v1.3.261 | `libvulkan_limbo.so` |
| `make turnip` | Mesa 25.2 的 freedreno Vulkan 驱动（Turnip，kmd=kgsl） | `libvulkan_turnip.so` |

为什么要自带 loader 和 Turnip：DXVK 2.x 要求 Vulkan 1.3 加上
`VK_KHR_maintenance5`、`VK_EXT_pipeline_library`，而多数手机厂商的 Vulkan
驱动仍停在 1.1/1.2（例如 Adreno 650 的 `vulkan.adreno.so` 只报 1.1.128，
这两个扩展也没有），DXVK 会直接拒绝初始化。自带 loader + Turnip 可以把
设备上的 Vulkan 能力抬到 1.3，走通 3D 路径。

运行时不需要 Java 侧传参：QEMU 先读 `LIMBO_VULKAN_LIBRARY`（loader）与
`LIMBO_VULKAN_ICD`（ICD），没有则退回与 `qemu-system-*` 同目录的
`libvulkan_limbo.so`、`libvulkan_turnip.so`；命中后把 loader 路径同步给
DXVK 的 `DXVK_VULKAN_LIBRARY`，把 Turnip 挂到 `VK_ICD_FILENAMES`，然后才做
Vulkan 能力探测。在厂商 Vulkan 只报 1.1/1.2 的机器上，三者缺任意一个都会
退回「无 3D」路径（客户机侧表现为 2D 显示，装 VMware Tools 之后的 3D 桌面
会黑屏）。

已知限制：

* Turnip 只覆盖高通 Adreno（a6xx 及更新，走 kgsl）；其他 GPU 没有可用的
  Vulkan 1.3 驱动，仍受厂商 blob 限制。
* 3D 路径需要能创建 `VK_KHR_android_surface`；没有窗口表面时由
  `DXVK_HEADLESS_SWAPCHAIN` 走直读回像素的兜底路径。
* Vulkan-Loader 固定在 v1.3.261 —— 上游自 v1.3.266 起在 CMake 里直接
  `FATAL_ERROR("Android build not supported!")`。
* 交叉编译要求 MSYS2 的 `mingw-w64-x86_64-cmake/ninja/python`，其中 Mesa 的
  代码生成还需要 `python-mako`、`python-packaging`、`python-yaml`（msys 的
  python 装不上 mako，详见 Makefile 注释）。

<a target="_blank" href="https://qm.qq.com/cgi-bin/qm/qr?k=mTIyJOhPezkCC7iG3d1UMHbIFSUGaOoj&jump_from=webapi&authKey=7VDZdEA6nTlt0p9HkjiG+L7O0YWu+CCRb9UwQqhuZNeRS2HPjXiodjSViNZF2TW2"><img border="0" src="https://github.com/user-attachments/assets/b0f2c46f-a789-4e5a-b5ab-484c7059e77f" alt="QEMU交流1群" title="QEMU交流1群"></a>

## 特别感谢
引用组件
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
 * [doitsujin/dxvk](https://github.com/doitsujin/dxvk)（D3D9/D3D11 → Vulkan 翻译层，qemu-vmvga 的 3D 后端）
 * [KhronosGroup/Vulkan-Loader](https://github.com/KhronosGroup/Vulkan-Loader)（随包的 Vulkan loader，v1.3.261）

仓库维护者

[![SlugAir928437/limbo contributors](https://shieldcn.dev/contributors/SlugAir928437/limbo.svg?title=false&mode=light)](https://github.com/SlugAir928437/limbo/graphs/contributors)

## Star History

<a href="https://www.star-history.com/?repos=slugair928437%2Flimbo&type=date&legend=top-left">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=slugair928437/limbo&type=date&theme=dark&legend=top-left" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=slugair928437/limbo&type=date&legend=top-left" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=slugair928437/limbo&type=date&legend=top-left" />
 </picture>
</a>

## License

本项目沿用 Limbo/QEMU 的相关开源 License，见 [LICENSE](LICENSE) 与 [NOTICE](NOTICE)。

主许可证为 GPLv3（全文见 [LICENSE](LICENSE)）。随 APK 分发的第三方组件
（GTK、SDL2、Mesa/Turnip、DXVK、Vulkan-Loader 等）的归属与许可证见
[NOTICE](NOTICE)，各许可证全文在 [LICENSES/](LICENSES/) 目录：

* `LICENSES/zlib-dxvk.txt` —— DXVK（zlib/libpng）
* `LICENSES/Apache-2.0.txt` —— Khronos Vulkan-Loader（Apache-2.0）
* `LICENSES/Mesa.txt` —— Mesa / Turnip（MIT）
