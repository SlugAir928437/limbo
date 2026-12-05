############### Limbo Configuration ##############
# if the  makefile doesn't recognize the project path you can override it here:
#LIMBO_JNI_ROOT := /home/dev/limbo/workspace_limbo/limbo-android-lib/src/main/jni

# Last version with gcc support is 14b 
#NDK_ROOT = /home/dev/tools/ndk/android-ndk-r14b
#USE_GCC?=true
# r28+ required: provides 16 KB page-size defaults and the clang linker
# flags (-Wl,-z,max-page-size=16384) that keep native libs 16 KB aligned.
NDK_ROOT ?= /home/huang/android-ndk-r28c
USE_GCC?=false

### the ndk api should be the same as the minSdkVersion in your AndroidManifest.xml
###
### Android API compatibility window (api24-37):
### The native build is compiled against the LOWEST API of the supported window
### (ANDROID_API=24, identical to the Gradle minSdk). A .so linked against
### android-N only pulls in symbols that already exist since API N, so the SAME
### .so runs on every device from api24 up to api$(NDK_MAX_API) (37 = Gradle
### targetSdk/compileSdk) WITHOUT requiring one build per API level.
### The compat layer (compat/limbo_compat.h) already guards per-API bionic
### features with __ANDROID_API__<NN (strchrnul, shm_open, getrandom,
### timespec_get, close_range), and the 16 KB page-size linker flags cover
### Android 15+ / API 35+ 16 KB-page devices.
### DO NOT raise ANDROID_API above 24 unless you knowingly accept dropping
### support for the lower devices inside this api24-37 window.
ANDROID_API ?= 24
NDK_PLATFORM_API=$(ANDROID_API)

# Lowest API in the supported compatibility window (= Gradle minSdk)
NDK_MIN_API ?= 24
# Highest API the JNI build supports (= Gradle targetSdk/compileSdk, here 37)
NDK_MAX_API ?= 37

# Guard: refuse an ANDROID_API outside the api24-37 window so we can never
# silently emit a .so that runs on none of the supported devices.
API_IN_RANGE := $(shell test $(NDK_PLATFORM_API) -ge $(NDK_MIN_API) -a $(NDK_PLATFORM_API) -le $(NDK_MAX_API) && echo 1 || echo 0)
ifeq ($(API_IN_RANGE),0)
$(error ANDROID_API=$(NDK_PLATFORM_API) is outside the supported api$(NDK_MIN_API)-$(NDK_MAX_API) window)
endif

$(info SUPPORTED API WINDOW = api$(NDK_MIN_API)-$(NDK_MAX_API) (building against android$(NDK_PLATFORM_API)))

# Platform feature macros below only tell the sources which bionic features are
# available in the *build* platform; they never require a newer device, so the
# api24-37 device window stays fully covered regardless of these toggles.

# Set to true if you use platform-21 or above
USE_NDK_PLATFORM21 ?= true

# Set to true if you use platform-26 or above
USE_NDK_PLATFORM26 ?= false

# Optimization, generally it is better set to false when debugging
USE_OPTIMIZATION ?= true

# Hardening: it produces slower runtimes but helps preventing buffer overflow attacks
USE_SECURITY ?= true

# Uncomment to enable debugging
# If you enable debugging you should turn off optimization as well
#NDK_DEBUG=1

# 主机工具链目录（NDK/toolchains/llvm/prebuilt/<NDK_ENV>）。
# 在 MSYS2/Windows 上 NDK 只提供 windows-x86_64，这里自动选中，省掉每个
# Windows 用户都 export 一次；其它平台维持原来的 linux-x86_64 默认值。
# 显式 export NDK_ENV=... 仍然优先（?= 不会覆盖已有值）。
ifeq ($(findstring Msys,$(shell uname -o 2>/dev/null)),Msys)
NDK_ENV ?= windows-x86_64
else
NDK_ENV ?= linux-x86_64
endif
#NDK_ENV ?= linux-x86
#NDK_ENV ?= darwin-x86

# Build threads (make -j ?) makes building faster
BUILD_THREADS ?= 3

############## QEMU Host and Guest

# Android device type (host arch)
# values: armeabi-v7a, arm64-v8a, x86, x86_64
BUILD_HOST?=arm64-v8a

# GUEST_ARCH is the Emulator type
# values: x86_64-softmmu,aarch64-softmmu
BUILD_GUEST?=x86_64-softmmu

# QEMU Version
# values: 2.9.1, 5.1.0, 6.2.0, 10.2.1
USE_QEMU_VERSION ?= 10.2.1

# GLib 2.66.x is new enough for QEMU 6.2.0 and uses Meson reliably.
GLIB_VERSION ?= 2.66.8

# SDL2 显示后端（false 时不下载/不编译 SDL2，QEMU 以 --disable-sdl 配置）
USE_SDL ?= true

# If you want to use SDL Audio with Android AudioTrack
USE_SDL_AUDIO ?= true

# If you want to use Android AAudio, it needs version platform API 26
USE_AAUDIO ?= true

# Enable KVM
# Note: KVM headers are available only for android-21 platform and above
USE_KVM ?= true

# Build the GTK4 (gtk4android) display stack for Android and link it into QEMU
# Set to false to skip the GTK4 build (faster builds, no GTK display support)
USE_GTK ?= true

# Android API level used for the GTK4 cross build (gtk4android)
# IMPORTANT: this MUST match the device minSdk (ANDROID_API, android-24).
# Building against a higher API level makes libgtk-4.so reference symbols
# that only exist on newer devices (e.g. the NDK native input API
# AMotionEvent_fromJava/AKeyEvent_fromJava/AInputEvent_release, which were
# introduced in API 31), so the library fails to dlopen on older devices.
# The gdk android backend reads input events via JNI and does not need them.
GTK_ANDROID_API ?= 24

# ---------------------------------------------------------------------------
# VirtIO device compilation
# ---------------------------------------------------------------------------
# Most of the VirtIO device families the app offers need NO switch at all:
# hw/block/Kconfig (VIRTIO_BLK), hw/net/Kconfig (VIRTIO_NET), hw/input/Kconfig
# (VIRTIO_INPUT) and hw/audio/Kconfig (VIRTIO_SND) are all "default y" for
# every softmmu target, so virtio-blk-pci, virtio-net-pci, virtio-tablet-pci,
# virtio-keyboard-pci and virtio-sound-pci are always compiled into
# libqemu-system-*.so.  The QEMU side is selected at runtime by the app
# through -device / -net nic,model=... (see VMExecutor).
#
# The only VirtIO device that is NOT compiled by default is the VirGL
# accelerated GPU, virtio-gpu-gl-pci: hw/display/meson.build builds
# virtio-gpu-pci-gl.c only `if virgl.found() and opengl.found()`.  Enabling it
# requires the whole chain below:
#   * virglrenderer cross built for Android (EGL platform, see
#     android-config/meson-virgl-android-cross.ini.in)
#   * QEMU configured with -Dopengl=enabled -Dvirglrenderer=enabled
#     (VIRGL_MESON_FLAGS in the top level Makefile), which also turns on the
#     GTK GL area (CONFIG_OPENGL) used by the GTK4 Android backend
# epoxy (needed for the OpenGL feature) comes from the gtk4android prefix, so
# USE_GTK must be true for the VirGL display path to be complete.
# Set to false to skip the VirGL stack: the build is smaller and
# virtio-gpu-gl-pci is simply not offered by the emulator.
USE_VIRGL ?= true

# Build virglrenderer with Venus (Vulkan over VirGL), so the guest can be given
# a Vulkan-capable GPU.  virtio-gpu-gl-pci is started as
# "virtio-gpu-gl-pci,venus=on" (see VMExecutor#addGraphicsOptions), which makes
# QEMU pass VIRGL_RENDERER_VENUS | VIRGL_RENDERER_RENDER_SERVER to
# virgl_renderer_init() and advertise VIRTIO_GPU_CAPSET_VENUS; a renderer built
# without venus rejects that and the device fails to realize.
#
# Enabling it needs five Android adaptations, all handled by the build:
#   * the Vulkan loader is looked up with dependency('vulkan'), satisfied by the
#     vulkan.pc shim over the NDK's libvulkan.so (CREATE_EGL_PC);
#   * venus makes meson require libdrm, which Android does not ship (and whose
#     xf86drm.h is missing from the NDK), so that requirement is relaxed for
#     android in patches/virglrenderer-android-egl.patch.  Nothing on this
#     configuration calls libdrm - its only real users are the DRM
#     native-context renderers, which stay disabled;
#   * the render server runs inside libvirglrenderer on a QEMU thread instead of
#     as the separate virgl_render_server executable, which cannot be executed
#     from an app sandbox (ENABLE_RENDER_SERVER_INPROCESS in the same patch);
#     the worker is forced to 'thread' so contexts also stay in-process;
#   * the guest blobs are backed by AHardwareBuffers instead of dma-buf
#     exports: Android's vendor Vulkan drivers cannot export dma-bufs, so the
#     same patch makes venus allocate an AHardwareBuffer, import it through
#     VK_ANDROID_external_memory_android_hardware_buffer and hand its dma-buf
#     fd to QEMU (without this the guest fails to create its ring shmem with
#     VK_ERROR_OUT_OF_HOST_MEMORY);
#   * mesa's util/anon_file.c is taught about __ANDROID__: the venus ring
#     shmem itself is a memfd (vkr_context_create_resource_from_shm), and
#     without the fix the code takes the XDG_RUNTIME_DIR fallback, which is
#     unset inside an Android app, so ring creation fails with ENOENT.
#
# Set to false to go back to a venus-less renderer (and drop ,venus=on from the
# virtio-gpu-gl-pci device).
USE_VIRGL_VENUS ?= true

# ---------------------------------------------------------------------------
# VirGL 的 Mesa zink 渲染后端（OpenGL / GLES over Vulkan）
# ---------------------------------------------------------------------------
# 编译 Mesa（只构建 zink 这一个 gallium 驱动 + Android EGL / GLESv2），产出
# libEGL_zink.so / libGLESv1_CM_zink.so / libGLESv2_zink.so / libgallium_dri.so
# 随 APK 分发。运行时在「显卡渲染后端」里选 Zink 后，native 侧让 libepoxy 与
# SDL2 改从这套库解析 EGL/GLES，并设置
# GALLIUM_DRIVER=zink / MESA_LOADER_DRIVER_OVERRIDE=zink
# （见 limbo/vm-executor-jni.c 的 limbo_apply_gl_backend）。
#
# 为什么需要它：厂商 GL 驱动常常只给 ES 2.0/3.0，或对 vrend 需要的扩展支持不全；
# ANGLE 只把 GLES 转译到 Vulkan，而 zink 是 Mesa 完整的 GL/GLES 实现架在设备
# Vulkan 驱动之上，能提供更完整的 GLES 3.x / GL 4.x 能力。
#
# 默认关闭：Mesa 体积大、编译久，且需要 Mesa 源码能在当前 NDK 上配置成功。
# 开启：export USE_VIRGL_ZINK=true && make limbo
# 前提：USE_VIRGL=true（zink 只是 virglrenderer 的渲染后端）。
USE_VIRGL_ZINK ?= false

# Mesa 源码。用官方 release 压缩包（比 git clone 小很多），版本号对应官方 tag
# mesa-<version>；下载失败时回退到 GitHub 的 tag 压缩包。可用 export 覆盖。
MESA_VERSION ?= 25.2.0
MESA_TGZ ?= https://archive.mesa3d.org/mesa-$(MESA_VERSION).tar.xz
MESA_TGZ_ALT ?= https://github.com/Mesa3D/mesa/archive/refs/tags/mesa-$(MESA_VERSION).tar.gz

# Mesa 的 EGL 平台。Android 上必须是 android：QEMU 的 SDL gl=on 会拿 Android
# 原生窗口建 EGLDisplay / EGLSurface，surfaceless 平台没有这部分入口。
MESA_PLATFORMS ?= android

# 传给 Mesa 的 -Dplatform-sdk-version（只影响 Mesa 内部按 API 版本裁剪代码）。
# 下限取 26：Mesa 25.2 的 meson 直接拒绝小于 25 的值，而 Android EGL 平台用到的
# AHardwareBuffer / libnativewindow（以及 src/util/libsync.h 里的 sync_*）都是
# API 26 起才有。交叉文件里的 clang target triple 用同一个值，二者必须一致。
# 注意：本地的 C 链接 API 仍是 ANDROID_API，Mesa 按更高 API 编出来的库要求
# 设备系统版本也相应提高。
MESA_PLATFORM_SDK ?= $(shell if [ $(NDK_PLATFORM_API) -lt 26 ]; then echo 26; else echo $(NDK_PLATFORM_API); fi)

# ---------------------------------------------------------------------------
# ANGLE 渲染后端（Translator layer: OpenGL ES -> Vulkan / D3D / Metal）
# 编译 google/angle 产出 libEGL_angle.so / libGLESv2_angle.so，随 APK 分发
# 让 virglrenderer 的 GL 后端在不支持 GLES 的设备上通过 ANGLE 转到 Vulkan。
#
# 构建走 ANGLE 官方的 GN 流程（doc/DevSetupAndroid.md）：fetch-angle 用
# depot_tools 的 gclient 同步 DEPS，config-angle 用 gn gen，angle 用 ninja。
# 注意 Android 目标只能在 Linux 上构建，且首次 gclient sync 约 1~2GB。
# 默认关闭（本地不想拉 depot_tools/ANGLE 依赖时保持 false）；CI 里由
# build.yml / release.yml 的 USE_ANGLE 打开。
# 开启：export USE_ANGLE=true && make limbo
USE_ANGLE ?= false

# ANGLE git 仓库。google/angle 官方仓库（GitHub 镜像），浅克隆指定分支。
ANGLE_URL ?= https://github.com/google/angle.git
# 固定一个稳定的 chromium/XXXX 分支，避免 HEAD 上的 API 变动导致编译脚本失配。
# 可用 export ANGLE_TAG=<tag|branch> 覆盖。
ANGLE_TAG ?= chromium/6721

# ---------------------------------------------------------------------------
# DXVK Native（vmvga 虚拟显卡的 D3D9/D3D11 -> Vulkan 渲染后端）
# 编译 doitsujin/dxvk（native 模式，仅 SDL2 WSI），产出 libdxvk_d3d9.so /
# libdxvk_d3d11.so / libdxvk_dxgi.so 并随 APK 分发，供 QEMU 的 vmvga 设备在
# 客户机安装 VMware SVGA 驱动后启用 3D 加速。
# 依赖：meson / ninja / glslangValidator / patchelf（CI 已安装）；
#       USE_SDL=false（缺少 SDL2 头文件）或 IA64 客户机时自动关闭。
# 开启：export USE_DXVK=true && make config-dxvk dxvk（或直接 make limbo）
USE_DXVK ?= true

# SPICE 显示栈（false 时不下载/不编译 spice-server 栈，QEMU 以 --disable-spice 配置）
USE_SPICE ?= true

# ---------------------------------------------------------------------------
# EDK2 客户机 UEFI 固件
# ---------------------------------------------------------------------------
# 是否构建 EDK2（TianoCore）UEFI 固件并部署到 assets/roms/（见 jni/Makefile 的
# edk2 目标与 jni/edk2/make_edk2.sh）。固件与 BUILD_HOST 无关，只为当前
# BUILD_GUEST 对应的客户机架构构建：
#   x86(IA32)/x86_64(X64)/Arm(ARM)/Aarch64(AARCH64) -> edk2-stable202508
#   ia64(IPF)                                       -> 不构建（上游无 IA64 平台）
#
# 默认【不启用】：EDK2 固件体积大、编译耗时，且并非所有构建都需要。默认的
# `make limbo` / `make fetch` 不再编译 EDK2，固件下拉框里也就没有对应的 EDK2
# 固件项（仍可用 QEMU 自带固件）。
# 需要时显式打开：     export USE_EDK2=true && make limbo
# 单独构建固件：       make edk2 USE_EDK2=true
# 想一次构建全部架构： export EDK2_ARCHS="IA32 X64 ARM AARCH64"
# 想换标签：           export EDK2_TAG=edk2-stable202505
# 想换工具链：         export EDK2_TOOLCHAIN=GCC5
#                      （默认 GCCNOLTO 非 LTO：新版 binutils 下 GCC5 的 -flto 会失败）
USE_EDK2 ?= false
