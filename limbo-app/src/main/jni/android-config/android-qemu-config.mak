#### DO NOT CHANGE
QEMU_TARGET_LIST = $(BUILD_GUEST)
QEMU_CONFIG_DIR=$(LIMBO_JNI_ROOT)/android-config

include $(QEMU_CONFIG_DIR)/android-qemu-config-10.2.1.mak

# ---------------------------------------------------------------------------
# VirtIO devices
# ---------------------------------------------------------------------------
# virtio-blk-pci, virtio-net-pci, virtio-tablet-pci, virtio-keyboard-pci and
# virtio-sound-pci are Kconfig "default y" devices for every softmmu target
# (hw/block|net|input|audio/Kconfig), so they are part of libqemu-system-*.so
# without any configure switch - the app just asks for them at runtime with
# -device / -net nic,model=... .
#
# virtio-gpu-gl-pci is the exception: hw/display/meson.build compiles
# virtio-gpu-pci-gl.c only when meson found BOTH virglrenderer and epoxy/EGL.
# Those come from the jni virglrenderer + gtk4android prefixes (USE_VIRGL in
# android-limbo-config.mak) and are switched on with VIRGL_MESON_FLAGS, i.e.
# -Dopengl=enabled -Dvirglrenderer=enabled.  When USE_VIRGL=false the feature
# stays "auto" and QEMU silently builds without the VirGL GPU.
#
# NOTE: io_uring for the virtio-blk AIO backend ("aio=io_uring") would need
# liburing for the Android target, which this tree does not ship, so
# --enable-linux-io-uring is intentionally not passed (QEMU would fail the
# configure step on the missing liburing dependency).  The legacy Linux AIO
# path stays disabled as before (--disable-linux-aio below).

##### QEMU generic configuration
#Enable Internal profiler
#CONFIG_PROFILER = --enable-gprof
# Set SDL Software rendering (issue with pause/resume)
#SDL_RENDERING = -D__LIMBO_SDL_FORCE_SOFTWARE_RENDERING__
# Or SDL Hardware Acceleration (faster though needs whole screen redraw)

#Enable debugging for QEMU
DEBUG =
ifeq ($(NDK_DEBUG), 1)
    DEBUG = --enable-debug
else
    DEBUG = --disable-debug-tcg --disable-debug-info  --disable-sparse
endif

# gzvm / gunyah 加速器开启（由顶层 Makefile config-qemu 传入，默认启用两者）
ACCEL_MESON_FLAGS ?= -Dgunyah=enabled -Dgzvm=enabled

# QEMU 的 meson 除了交叉编译器，还需要一个"构建机"（build machine）编译器来生成
# native: true 的辅助工具（如 target/hexagon/gen_semantics，配置阶段会编译并运行）。
# Linux 上 NDK 的 clang 编出来的产物正好能在本机跑，所以直接用 $(CC) 没问题；
# 但 MSYS2/Windows 上的 NDK clang 没有 MSVC/Windows SDK 的链接环境，自检编不出
# 可运行的宿主程序，meson 会直接报
#   "No build machine compiler for 'target/hexagon/gen_semantics.c'"
# 所以 windows 版 NDK 环境下改用 MSYS2 自带的宿主 gcc。
ifeq ($(findstring windows,$(NDK_ENV)),windows)
QEMU_HOST_CC ?= $(shell command -v cc 2>/dev/null || command -v gcc 2>/dev/null)
else
QEMU_HOST_CC ?= $(CC)
endif

# ---------------------------------------------------------------------------
# MSYS2/Windows 专属处理（Linux/macOS 上下面两个变量都是 @true，不影响原流程）
#
# 1) zlib：NDK sysroot 里只有 libz.so、没有 .pc。Linux 上 QEMU 能通过 NDK 的
#    sysroot 搜索链找到目标侧 zlib；MSYS2 下 meson 会沿着宿主路径找到
#    C:/msys64/usr/lib/libz.a（x86_64 归档），链接阶段报 incompatible / 找不到。
#    这里在 obj 的 pkgconfig 目录里补一份指向 sysroot 的 shim（只写 -lz，
#    具体的 sysroot 由交叉 clang 自己带），pkg-config 搜索顺序里它排在宿主
#    目录之前，能优先命中。
#
# 2) ninja response file：链接命令太长时 ninja 会把参数写进 rsp 文件，而 MSYS2
#    只会给"命令行参数"做 POSIX→Windows 路径转换，rsp 文件内容原样传给原生
#    clang，于是 /j/... 这类路径被当成"当前盘符根目录下的 j/..."，链接直接
#    报 "no such file or directory: '/j/.../libglib-2.0.so'"。
#    这里只改写 build.ninja 里每个目标自己的 LINK_ARGS（链接期的库搜索路径和
#    绝对库路径都在里面），改成 J:/... 形式；命令行、build 行和 ARGS 都不动，
#    否则 ninja 的 `:` 语法和 meson/venv 的 shebang 脚本会出问题。
# ---------------------------------------------------------------------------
ifeq ($(findstring Msys,$(shell uname -o 2>/dev/null)),Msys)
QEMU_MSYS2_PRECONFIGURE = \
	mkdir -p "$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/pkgconfig" && \
	printf '%s\n' \
		'Name: zlib' \
		'Description: Android zlib (NDK sysroot)' \
		'Version: 1.3' \
		'Libs: -lz' \
		> "$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/pkgconfig/zlib.pc"
QEMU_MSYS2_POSTCONFIGURE = \
	sed -i -e '/^[[:space:]]*LINK_ARGS[[:space:]]*=/s|/j/limbo|J:/limbo|g' \
	       -e '/^[[:space:]]*LINK_ARGS[[:space:]]*=/s|/j/ndk|J:/ndk|g' ./qemu/build/build.ninja
else
QEMU_MSYS2_PRECONFIGURE = @true
QEMU_MSYS2_POSTCONFIGURE = @true
endif

# SPICE 提供 qxl-vga 显示卡（CONFIG_QXL）。IA-64 客户机跳过整个 spice 栈
# （见 jni/Makefile），其 QEMU 必须以 --disable-spice 配置，否则 configure
# 会因找不到 spice-server 直接失败。顶层 Makefile 会把 SPICE_CONFIGURE_FLAG
# 显式传进来，这里的默认值仅用于其它调用路径。
SPICE_CONFIGURE_FLAG ?= --enable-spice
# SDL2 / GTK4 backend switches (passed in by the top level Makefile)
SDL_CONFIGURE_FLAGS ?= --enable-sdl --audio-drv-list=sdl
GTK_CONFIGURE_FLAGS ?= --enable-gtk

ifeq ($(APP_ABI), armeabi)
    QEMU_HOST_CPU = arm
else ifeq ($(APP_ABI), armeabi-v7a)
    QEMU_HOST_CPU = arm
else ifeq ($(APP_ABI), armeabi-v7a-hard)
    QEMU_HOST_CPU = arm
else ifeq ($(APP_ABI), arm64-v8a)
    QEMU_HOST_CPU = aarch64
else ifeq ($(APP_ABI), x86)
    QEMU_HOST_CPU = i686
else ifeq ($(APP_ABI), x86_64)
    QEMU_HOST_CPU = x86_64
endif

# henge 加速器：同架构（ARM64 宿主执行 ARM64 客户机）的用户态直通翻译器，
# meson 只在 host_os=linux 且 host_arch=aarch64 时允许打开。
#
# 开关在 config 目标里按运行期条件决定，而不是解析期写死：
#   1. 客户机目标是 aarch64-softmmu —— QEMU_HOST_CPU 只反映设备 ABI，ia64 客户机
#      在 arm64 设备上同样是 aarch64，不能拿它判断；
#   2. 当前 QEMU 源码树真的带 henge —— 所有客户机已统一到同一棵 QEMU 源码树，
#      按 meson_options.txt 里的 henge 选项探测即可，避免对不带该选项的源码树
#      传 --enable-henge 导致 "unknown option" 失败。
# 用运行期检测还有另一个原因：解析本文件时 qemu/ 可能还没被 fetch-qemu 拉下来，
# 那时按目录探测会把官方树误判成“没有 henge”。

config:
	echo TOOLCHAIN DIR: $(TOOLCHAIN_DIR)
	echo NDK ROOT: $(NDK_ROOT)
	echo NDK PLATFORM: $(NDK_PLATFORM)
	echo USR INCLUDE: $(NDK_INCLUDE)
	echo PKG CONFIG: $(PKG_CONFIG)
	mkdir -p "$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/pkgconfig" && printf '%s\n' \
		'prefix=$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)' \
		'exec_prefix=$${prefix}' \
		'libdir=$${prefix}' \
		'includedir=$(LIMBO_JNI_ROOT)/SDL2/include' \
		'' \
		'Name: sdl2' \
		'Description: Simple DirectMedia Layer' \
		'Version: 2.0.8' \
		'Libs: -L$${libdir} -lSDL2' \
		'Cflags: -I$${includedir}' \
		> "$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/pkgconfig/sdl2.pc"
	$(QEMU_MSYS2_PRECONFIGURE)
	cd ./qemu ; chmod +x ./configure ; \
	HENGE_FLAG=$$( if [ "$(QEMU_HOST_CPU)" = "aarch64" ] && \
		echo ",$(QEMU_TARGET_LIST)," | grep -q ",aarch64-softmmu," && \
		grep -q "option('henge'" ./meson_options.txt 2>/dev/null; then \
		echo --enable-henge; fi ) ; \
PKG_CONFIG="$(PKG_CONFIG)" PKG_CONFIG_PATH="$(PKG_CONFIG_PATH)" PKG_CONFIG_LIBDIR="$(PKG_CONFIG_PATH)" ./configure \
	--cc=$(CC) \
	--cxx=$(CXX) \
	--host-cc=$(QEMU_HOST_CC) \
	--cross-prefix=$(TARGET_PREFIX) \
	--target-list=$(QEMU_TARGET_LIST) \
	--cpu=$(QEMU_HOST_CPU) \
	$$HENGE_FLAG \
	$(PIXMAN) \
	--enable-fdt \
	--enable-vnc --disable-vnc-jpeg --disable-vnc-sasl \
	--disable-smartcard \
	--enable-kvm \
	$(SPICE_CONFIGURE_FLAG) \
	--disable-xen --disable-xen-pci-passthrough \
	--disable-numa \
	--disable-linux-aio \
	--disable-virtfs \
	--disable-vhost-net \
	--disable-vhost-user --disable-vhost-vdpa --disable-vhost-kernel \
	--disable-libvduse \
	--disable-curses --disable-cocoa $(GTK_CONFIGURE_FLAGS) \
	-Dgettext=enabled \
	--disable-usb-redir \
	--disable-libusb \
	--disable-xkbcommon \
	$(SDL_CONFIGURE_FLAGS) \
	--enable-coroutine-pool \
	--disable-tools --disable-libnfs --disable-tpm --disable-libiscsi --disable-docs --disable-rdma --disable-brlapi --disable-curl --disable-vde --disable-netmap --disable-cap-ng --disable-attr --disable-guest-agent --disable-pie --disable-rbd  --disable-lzo  --disable-snappy --disable-seccomp --disable-zstd --disable-bzip2 --disable-glusterfs --disable-libssh --disable-blkio --disable-install-blobs --disable-werror --disable-gnutls --disable-nettle --disable-user \
	--extra-ldflags=" \
	-L$(LIMBO_JNI_ROOT)/../obj/local/$(APP_ABI) \
	-lcompat-limbo \
	-lglib-2.0 \
	-lpixman-1 \
	-lc -lm -llog \
	-landroid \
	$(INCLUDE_SYMS) \
	-shared \
	" \
	--extra-cflags=" \
	$(SYSTEM_INCLUDE) \
	-I$(LIMBO_JNI_ROOT)/compat \
	-I$(LIMBO_JNI_ROOT)/compat/musl \
	-I$(LIMBO_JNI_ROOT)/qemu/dtc/libfdt \
	-D__LIMBO_SDL_FORCE_HARDWARE_RENDERING__ \
	-DCONFIG_IOVEC=1 \
	$(ENV_EXTRA) \
	-Wno-redundant-decls -Wno-unused-variable \
	-Wno-unused-function \
	-Wno-unknown-warning-option \
	$(ARCH_CFLAGS) \
	" \
	--with-coroutine=sigaltstack \
	$(ACCEL_MESON_FLAGS) \
	$(AGL_MESON_FLAGS) \
	$(VIRGL_MESON_FLAGS) \
	$(DEBUG)
	$(QEMU_MSYS2_POSTCONFIGURE)
# $(CONFIG_PROFILER)
