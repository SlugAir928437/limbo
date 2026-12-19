include android-limbo-build.mak

ifeq ($(NDK_ENV), windows)
	NDK_BUILD = ndk-build.cmd
else ifeq ($(NDK_ENV), windows-x86_64)
	NDK_BUILD = ndk-build.cmd
else
	NDK_BUILD = ndk-build
endif

# ---------------------------------------------------------------------------
# 客户机（BUILD_GUEST=ia64-softmmu 等）统一使用同一棵 QEMU 源码树，跳过
# VirGL/VirtIO-GPU、Mesa、ANGLE 与 SPICE 几套显示栈：
#   * VirGL/VirtIO-GPU：virglrenderer + QEMU 的 -Dopengl=enabled
#     -Dvirglrenderer=enabled（即 virtio-gpu-gl-pci）。IA-64 机型用不到，关掉
#     USE_VIRGL 后 fetch/config/build/link 各环节都自动跳过。
#   * Mesa（zink）：仅是 virgl 的渲染后端，随 USE_VIRGL_ZINK 一起关闭。
#   * SPICE：spice-server 栈（openssl/libjpeg-turbo/spice-protocol）+ QEMU 的
#     --enable-spice（即 qxl-vga 显示卡）。IA-64 的 QEMU 改为 --disable-spice，
#     spice 相关的 fetch/config/build 目标也不再执行。
#   * ANGLE：virtio-gpu-gl-pci 的运行时 GL 后端，IA-64 机型用不到。
# Java 侧同步隐藏这些显示卡（见 ArchDefinitions#getVGAValues）。
# ---------------------------------------------------------------------------
ifeq ($(strip $(BUILD_GUEST)),ia64-softmmu)
IA64_GUEST := yes
else
IA64_GUEST := no
endif

ifeq ($(IA64_GUEST),yes)
USE_VIRGL := false
USE_VIRGL_ZINK := false
USE_SPICE := false
# ANGLE 是 virtio-gpu-gl-pci 的运行时 GL 后端，IA-64 机型用不到；
# 关掉后 fetch/config/build 都不会拉 depot_tools 与 ANGLE DEPS。
USE_ANGLE := false
# DXVK 只服务 x86 客户机的 vmvga 3D 加速，IA-64 机型用不到。
USE_DXVK := false
endif

ifeq ($(strip $(USE_SPICE)),true)
SPICE_CONFIGURE_FLAG := --enable-spice
SPICE_CONFIG_TARGET := config-spice
SPICE_DEPS_TARGET := spice
SPICE_FETCH_TARGETS := fetch-openssl fetch-libjpeg fetch-spice-protocol fetch-spice
else
SPICE_CONFIGURE_FLAG := --disable-spice
SPICE_CONFIG_TARGET :=
SPICE_DEPS_TARGET :=
SPICE_FETCH_TARGETS :=
endif

# SDL / GTK 的 QEMU configure 开关，交给 android-qemu-config.mak
ifeq ($(strip $(USE_SDL)),true)
SDL_CONFIGURE_FLAGS := --enable-sdl --audio-drv-list=sdl
else
SDL_CONFIGURE_FLAGS := --disable-sdl --audio-drv-list=default
endif

ifeq ($(strip $(USE_GTK)),true)
GTK_CONFIGURE_FLAGS := --enable-gtk
else
GTK_CONFIGURE_FLAGS := --disable-gtk
endif

# DXVK 的 SDL2 WSI 在编译期只依赖 SDL2 头文件（函数符号运行时由 QEMU 的 shim
# 提供），因此没有 SDL2 源码时无法编译，跟随 USE_SDL 一起关闭。
ifeq ($(strip $(USE_DXVK))$(strip $(USE_SDL)),truetrue)
DXVK_ENABLED := true
else
DXVK_ENABLED := false
endif

ndkbuild=cd $(NDK_PROJECT_PATH) && GTK_INSTALL_DIR="$(GTK_INSTALL_DIR)" $(NDK_BUILD) -j $(BUILD_THREADS)
ndkclean=cd $(NDK_PROJECT_PATH) && $(NDK_BUILD) clean
ndkcleanobj=rm -rf $(NDK_PROJECT_PATH)/obj/

ifeq ($(NDK_ENV), windows)
	ndkgdb=cd $(NDK_PROJECT_PATH) && ndk-gdb.cmd
else ifeq ($(NDK_ENV), windows-x86_64)
	ndkgdb=cd $(NDK_PROJECT_PATH) && ndk-gdb.cmd
else
	ndkgdb=cd $(NDK_PROJECT_PATH) && ndk-gdb
endif

CREATE_OBJDIR=mkdir -p $(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/
CREATE_LIBSDIR=mkdir -p $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/
DEL_LIBSDIR=rm -rf $(NDK_PROJECT_PATH)/jniLibs/* \
	$(LIMBO_APP_LIBS)/jniLibs/* \


INSTALL_GLIB_LIBS=cp -Lf glib/android-install/$(APP_ABI)/lib/libglib-2.0.so* \
    glib/android-install/$(APP_ABI)/lib/libgthread-2.0.so* \
    glib/android-install/$(APP_ABI)/lib/libgio-2.0.so* \
    glib/android-install/$(APP_ABI)/lib/libgobject-2.0.so* \
    glib/android-install/$(APP_ABI)/lib/libgmodule-2.0.so* \
    $(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/

INSTALL_FFI_LIBS=cp -f libffi/.libs/*.a \
    $(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/

INSTALL_PIXMAN_LIBS=cp -Lf pixman/build-android-$(APP_ABI)/pixman/libpixman-1.so* \
    $(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/ ; \
    if ls pixman/build-android-$(APP_ABI)/pixman/libpixman-1.a >/dev/null 2>&1; then \
        cp -f pixman/build-android-$(APP_ABI)/pixman/libpixman-1.a \
        $(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/ ; \
    fi

QEMU_TARGETS := x86_64 i386 arm aarch64 ia64

INSTALL_QEMU_LIBS=for target in $(QEMU_TARGETS); do \
    if echo ",$(BUILD_GUEST)," | grep -q ",$$target-softmmu,"; then \
		if [ -f "$(LIMBO_JNI_ROOT)/qemu/build/qemu-system-$$target" ]; then \
			cp -f "$(LIMBO_JNI_ROOT)/qemu/build/qemu-system-$$target" \
				"$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/libqemu-system-$$target.so"; \
		fi; \
	fi; \
done

MOD_QEMU_LIBS=$(OBJCOPY) --redefine-sym open=android_open  \
    qemu/x86_64-softmmu/qemu-system-x86_64

INSTALL_LIBS=mkdir -p ../jniLibs/$(APP_ABI_DIR)/ && cp -Lf $(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/*.so* \
	../jniLibs/$(APP_ABI_DIR)/

REMOVE_GDBSETUP=rm -f ../jniLibs/$(APP_ABI_DIR)/gdb.setup
REMOVE_GDBSERVER=rm -f ../jniLibs/$(APP_ABI_DIR)/gdbserver

SYNC_LIBS=rsync -av --exclude libqemu-system-* ../libs/* ../jniLibs/

LIMBO_PRJ_ROOT=../../../..
LIMBO_APP_LIBS=$(LIMBO_PRJ_ROOT)/limbo-app/src/main

# ncat (Nmap's netcat) - cross-compiled per BUILD_HOST ABI into jniLibs so
# Android bundles it as libncat.so.  It is loaded with System.loadLibrary()
# and run in-process (native fork) instead of being executed as a standalone
# binary, so jniLibs can be packaged with useLegacyPackaging=false
# (no install-time extraction).  See ncat/ncat_jni.c and ncat/make_ncat.sh.
NCAT_BUILD_DIR=$(LIMBO_JNI_ROOT)/ncat
NCAT_OUT_DIR=$(NDK_PROJECT_PATH)/jniLibs

SYNC_LIBS_X86=rsync -av --include='libqemu-system-x86*.so' \
    --include='libqemu-system-i386*.so' \
    --include='gdbserver' --include='gdb.setup' \
    --include='*/' --exclude='*' \
    ../jniLibs/ $(LIMBO_APP_LIBS)/jniLibs/
SYNC_LIBS_ARM=rsync -av --include='libqemu-system-arm*.so' \
    --include='libqemu-system-aarch64*.so' \
    --include='gdbserver' --include='gdb.setup' \
    --include='*/' --exclude='*' \
    ../jniLibs/ $(LIMBO_APP_LIBS)/jniLibs/
SYNC_LIBS_IA64=rsync -av --include='libqemu-system-ia64*.so' \
    --include='gdbserver' --include='gdb.setup' \
    --include='*/' --exclude='*' \
    ../jniLibs/ $(LIMBO_APP_LIBS)/jniLibs/

# 注意：ncat 由 make ncat 直接产出到 $(NCAT_OUT_DIR)，而 NCAT_OUT_DIR 就是 app 的
# src/main/jniLibs，因此不需要额外的同步规则（STRIP_LIBS/COLLECT_SYMBOLS 也会覆盖到它）。

COPY_ROMS=-mkdir -p ../assets/roms && cp -rf ./qemu/pc-bios/*.rom \
./qemu/pc-bios/*.bin \
./qemu/pc-bios/*.img \
./qemu/pc-bios/*.bmp \
./qemu/pc-bios/*.ico \
./qemu/pc-bios/*.svg \
./qemu/pc-bios/*.rsrc \
./qemu/pc-bios/openbios-* \
./qemu/pc-bios/README \
../assets/roms/

COPY_KEYMAPS=cp -rf ./qemu/pc-bios/keymaps ../assets/roms/

# gettext 翻译文件：QEMU 在 gettext 启用后由 meson 的 i18n.gettext() 生成，
# 形式是 qemu/build/po/<lang>/LC_MESSAGES/qemu.mo（configure 默认在 ./build
# 子目录构建）。这里复制成 assets/roms/locale/<lang>/LC_MESSAGES/qemu.mo，
# 运行时 FileInstaller 随 roms 安装到基础目录，native 层再用
# LIMBO_LOCALE_DIR 绑定给 gettext。
COPY_QEMU_LOCALES=for f in ./qemu/build/po/*/LC_MESSAGES/qemu.mo \
                         ./qemu/po/*/LC_MESSAGES/qemu.mo; do \
    [ -f "$$f" ] || continue; \
    lang=$$(basename "$$(dirname "$$(dirname "$$f")")"); \
    mkdir -p "../assets/roms/locale/$$lang/LC_MESSAGES"; \
    cp -f "$$f" "../assets/roms/locale/$$lang/LC_MESSAGES/qemu.mo"; \
    echo ">> qemu locale: $$lang"; \
done
COPY_QEMU_VERSION=cp -f ./qemu/VERSION ../assets/QEMU_VERSION
COPY_RESOLV_CONF=mkdir -p ../assets/roms/etc/ && printf "nameserver 8.8.8.8\n\n" > ../assets/roms/etc/resolv.conf

# 构建功能开关，随 APK 打包，Java 侧（BuildFeatures）据此隐藏不可用的选项
BUILD_FEATURES_FILE=$(LIMBO_APP_LIBS)/assets/build-features.properties
FEATURE_BOOL=$(if $(filter true,$(strip $(1))),true,false)
GENERATE_BUILD_FEATURES=mkdir -p $(dir $(BUILD_FEATURES_FILE)) && printf '%s\n' \
	"sdl=$(call FEATURE_BOOL,$(USE_SDL))" \
	"sdl_audio=$(call FEATURE_BOOL,$(USE_SDL_AUDIO))" \
	"gtk=$(call FEATURE_BOOL,$(USE_GTK))" \
	"virgl=$(call FEATURE_BOOL,$(USE_VIRGL))" \
	"virgl_venus=$(call FEATURE_BOOL,$(USE_VIRGL_VENUS))" \
	"spice=$(call FEATURE_BOOL,$(USE_SPICE))" \
	"edk2=$(if $(and $(filter true,$(strip $(USE_EDK2))),$(strip $(EDK2_ARCHS))),true,false)" \
	> $(BUILD_FEATURES_FILE)

#RENAME_TUNCTL=mv -f $(NDK_PROJECT_PATH)/libs/$(APP_ABI)/tunctl \
	$(NDK_PROJECT_PATH)/libs/$(APP_ABI)/libtunctl.so
#RENAME_PARPROUTED=mv -f $(NDK_PROJECT_PATH)/libs/$(APP_ABI)/parprouted \
	$(NDK_PROJECT_PATH)/libs/$(APP_ABI)/libparprouted.so
	
#GDB needs the gdb.setup under ./jniLibs
COPY_GDB_SETUP_LIBS=-cp -f $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI)/gdb.setup \
	$(NDK_PROJECT_PATH)/jniLibs/gdb.setup
	
ifneq ($(NDK_DEBUG),1)
	STRIP_LIBS=$(STRIP) $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/*.so*
endif

# ---------------------------------------------------------------------------
# 符号表收集：把所有 .so 构建产物的符号表输出到 obj（崩溃符号化用：
# ndk-stack / llvm-symbolizer / addr2line）。
#   obj/symbols/$(APP_ABI)/<name>.so         未 strip 的副本（完整符号+调试信息）
#   obj/symbols/$(APP_ABI)/<name>.so.sym     完整符号表（llvm-nm，含局部/静态符号）
#   obj/symbols/$(APP_ABI)/<name>.so.dynsym  动态符号表（运行时可见的符号）
# 采集源只用未 strip 的构建产物：ndk-build 的 obj/local/$(APP_ABI)（各 ndk 模块、
# glib/pixman、libqemu-system-*.so）与各 meson 安装前缀（GTK4 及其自带依赖、
# virglrenderer）。jniLibs 下的是 strip 过的部署副本（符号表为空），故不作为源。
# SYMBOLS_KEEP_UNSTRIPPED=false 时只导出符号表文本、不复制 .so（省磁盘）。
# obj/ 整体会被 ndk-build clean / make clean-ndk 清掉，属于临时构建输出。
# ---------------------------------------------------------------------------
SYMBOLS_DIR := $(NDK_PROJECT_PATH)/obj/symbols/$(APP_ABI)
SYMBOLS_KEEP_UNSTRIPPED ?= true
SYMBOLS_SRC_DIRS := $(NDK_PROJECT_PATH)/obj/local/$(APP_ABI) \
	$(GLIB_INSTALL_DIR)/lib \
	$(PIXMAN_INSTALL_DIR)/lib \
	$(GTK_INSTALL_DIR)/lib \
	$(VIRGL_INSTALL_DIR)/lib \
	$(if $(filter true,$(USE_VIRGL_ZINK)),$(MESA_INSTALL_DIR)/lib) \
	$(if $(filter true,$(USE_ANGLE)),$(ANGLE_INSTALL_DIR)/lib)

COLLECT_SYMBOLS= \
	mkdir -p "$(SYMBOLS_DIR)" && \
	count=0; \
	emit() { \
		base=$$1; src=$$2; \
		if [ "$(SYMBOLS_KEEP_UNSTRIPPED)" = "true" ]; then \
			cp -Lf "$$src" "$(SYMBOLS_DIR)/$$base"; \
		fi; \
		$(NM) -C -D --defined-only "$$src" > "$(SYMBOLS_DIR)/$$base.dynsym" 2>/dev/null || true; \
		$(NM) -C --defined-only "$$src" > "$(SYMBOLS_DIR)/$$base.sym" 2>/dev/null || true; \
		count=$$((count + 1)); \
	}; \
	for d in $(SYMBOLS_SRC_DIRS); do \
		[ -d "$$d" ] || continue; \
		for so in "$$d"/*.so; do \
			[ -f "$$so" ] || continue; \
			emit "$$(basename "$$so")" "$$so"; \
		done; \
	done; \
	for ncat in $(NCAT_BUILD_DIR)/nmap-*/ncat/libncat.so; do \
		[ -f "$$ncat" ] || continue; \
		emit libncat.so "$$ncat"; \
	done; \
	echo ">> 符号表已输出到 $(SYMBOLS_DIR)（共 $$count 个 .so）"

# we disable for now some options so armv7 host can compile with gcc
PIXMAN_DISABLE_OPTIONS=--disable-mmx --disable-arm-iwmmxt --disable-arm-iwmmxt2  \
	--disable-openmp  --disable-loongson-mmi  --disable-mmx    --disable-sse2   --disable-ssse3 \
	--disable-vmx --disable-arm-simd   --disable-arm-neon   --disable-arm-iwmmxt   \
	--disable-arm-iwmmxt2  --disable-mips-dspr2  --disable-gcc-inline-asm

DEBUG =
ifeq ($(NDK_DEBUG), 1)
	LIBFFI_DEBUG = --enable-debug
	LIBGLIB_BUILDTYPE = debug
	LIBPIXMAN_DEBUG =
	GTK_BUILDTYPE = debug
	VIRGL_BUILDTYPE = debug
else
	LIBFFI_DEBUG = --disable-debug
    LIBGLIB_BUILDTYPE = release
    LIBPIXMAN_DEBUG =
    GTK_BUILDTYPE = release
    VIRGL_BUILDTYPE = release
endif

export

.PHONY: limbo symbols clean-symbols clean distclean clean-ndk createdirs pkg-config-link clean-ffi clean-glib clean-qemu clean-pixman clean-slirp clean-spice clean-gtk clean-virgl clean-mesa ncat clean-ncat fetch fetch-glib fetch-libffi fetch-pixman fetch-sdl2 fetch-slirp fetch-openssl fetch-libjpeg fetch-spice-protocol fetch-spice fetch-qemu fetch-gtk4android fetch-virgl fetch-mesa fetch-dxvk config-virgl config-mesa virgl mesa config-dxvk dxvk clean-dxvk edk2 fetch-edk2 clean-edk2 fetch-angle config-angle angle clean-angle fetch-panvk panvk clean-panvk

default: limbo
	
createdirs:
	$(CREATE_OBJDIR)
	$(DEL_LIBSDIR)
	$(CREATE_LIBSDIR)

pkg-config-link:
	$(CREATE_PKG_CONFIG_LINK)

ndk:
	$(ndkbuild)

clean-ndk:
	$(ndkclean)
	$(ndkcleanobj)

clean-ffi:
	-cd $(LIMBO_JNI_ROOT)/libffi && $(MAKE) distclean
	-cd $(LIMBO_JNI_ROOT)/libffi && $(MAKE) clean

config-ffi: pkg-config-link
	cd $(LIMBO_JNI_ROOT)/libffi && ./configure --host=$(GNU_HOST) $(LIBFFI_DEBUG) --disable-builddir --enable-static --disable-shared \
	CFLAGS="$(ARCH_CFLAGS) $(SYS_ROOT) " \
	LDFLAGS="$(ARCH_LD_FLAGS) $(SYS_ROOT) -nostdlib -fno-unwind-tables "

ffi:
	cd $(LIMBO_JNI_ROOT)/libffi && $(MAKE) -j $(BUILD_THREADS) \
	CFLAGS="$(ARCH_CFLAGS) $(SYS_ROOT) " \
	LDFLAGS="$(ARCH_LD_FLAGS) $(SYS_ROOT) -nostdlib -fno-unwind-tables "
	$(INSTALL_FFI_LIBS)
	$(CREATE_LIBFFI_PC)

config-glib: ndk ffi pkg-config-link
	$(CREATE_INTL_PC)
	$(CREATE_GLIB_MESON_CROSS_FILE)
	cd $(LIMBO_JNI_ROOT)/glib && rm -rf "$(GLIB_BUILD_DIR)" "$(GLIB_INSTALL_DIR)"
	# pkg-config sees only the jni libs (glib itself + libffi): GTK's install dir
	# is intentionally NOT included, so pcre2/zlib resolve through the wrap files
	# and no stale GTK-built .pc files can leak into this build.
	cd $(LIMBO_JNI_ROOT)/glib && PKG_CONFIG_PATH="$(GLIB_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" PKG_CONFIG_LIBDIR="$(GLIB_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" meson setup "$(GLIB_BUILD_DIR)" . \
	--cross-file "$(GLIB_CROSS_FILE)"

glib: ndk ffi
	ninja -C "$(GLIB_BUILD_DIR)" -j $(BUILD_THREADS)
	DESTDIR= ninja -C "$(GLIB_BUILD_DIR)" install
	# the installed glib tools are Android ELFs and cannot run on the build
	# machine; point the pkg-config tool variables at the host tools (GTK
	# resolves glib-compile-resources/glib-mkenums/glib-genmarshal via these)
	sed -i -e 's|^glib_compile_resources=.*|glib_compile_resources=/usr/bin/glib-compile-resources|' \
		-e 's|^glib_compile_schemas=.*|glib_compile_schemas=/usr/bin/glib-compile-schemas|' \
		-e 's|^glib_mkenums=.*|glib_mkenums=/usr/bin/glib-mkenums|' \
		"$(GLIB_PKG_CONFIG_DIR)/gio-2.0.pc"
	sed -i -e 's|^glib_compile_schemas=.*|glib_compile_schemas=/usr/bin/glib-compile-schemas|' \
		-e 's|^glib_mkenums=.*|glib_mkenums=/usr/bin/glib-mkenums|' \
		"$(GLIB_PKG_CONFIG_DIR)/glib-2.0.pc"
	# Limbo: glib 通过 pkg-config 找到 libintl 后，meson 只会把它写进
	# Requires.private，`pkg-config --libs glib-2.0` 不会带 -lintl；而
	# gdk-pixbuf/GTK 自己调用 bindtextdomain 并不会单独链接 intl（以前
	# proxy-libintl 作为 internal 依赖会公开输出 -lintl）。这里显式补上，
	# 静态库已经随 glib 前缀的 lib/ 安装。
	sed -i -e '/^Libs:/ s|$$| -lintl|' "$(GLIB_PKG_CONFIG_DIR)/glib-2.0.pc"
	# replace the Android-ELF glib tools with the host ones: meson's
	# glib_compile_schemas module resolves them via the installed bindir even
	# in cross builds, and the Android ELFs cannot run on the build machine
	cp -f /usr/bin/glib-compile-resources /usr/bin/glib-compile-schemas \
		/usr/bin/glib-genmarshal /usr/bin/glib-mkenums /usr/bin/gdbus-codegen \
		$(GLIB_INSTALL_DIR)/bin/
	$(INSTALL_GLIB_LIBS)
	# Limbo: 下游工程（gdk-pixbuf/GTK/QEMU）的 gi18n-lib.h 会无条件
	# #include <libintl.h>。这个头以前由 proxy-libintl 安装进 glib 前缀，
	# 改用 compat/intl 的真实实现后不再构建 proxy-libintl，需要按同样的
	# 位置（<prefix>/include、<prefix>/lib）补上，glib-2.0.pc 的
	# -lintl 才能找到对应的静态库。
	mkdir -p "$(GLIB_INSTALL_DIR)/include" "$(GLIB_INSTALL_DIR)/lib"
	cp -f "$(LIMBO_JNI_ROOT)/compat/musl/libintl.h" "$(GLIB_INSTALL_DIR)/include/"
	cp -f "$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/libintl.a" "$(GLIB_INSTALL_DIR)/lib/"

clean-glib:
	-rm -rf "$(GLIB_BUILD_DIR)" "$(GLIB_INSTALL_DIR)" "$(GLIB_CROSS_FILE)"
	-rm -rf $(LIMBO_JNI_ROOT)/glib/android.cache
	# wrap download cache inside the glib tree (the global ~/.cache/meson wrap
	# cache and the vendored subproject sources are intentionally kept)
	-rm -rf $(LIMBO_JNI_ROOT)/glib/subprojects/packagecache


config-pixman: ndk pkg-config-link
	$(CREATE_PIXMAN_MESON_CROSS_FILE)
	cd $(LIMBO_JNI_ROOT)/pixman && rm -rf "$(PIXMAN_BUILD_DIR)"
	cd $(LIMBO_JNI_ROOT)/pixman && \
	PKG_CONFIG_PATH="$(GLIB_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" PKG_CONFIG_LIBDIR="$(GLIB_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" \
	meson setup "$(PIXMAN_BUILD_DIR)" . \
	--cross-file "$(PIXMAN_CROSS_FILE)"

pixman: ndk
	ninja -C "$(PIXMAN_BUILD_DIR)" -j $(BUILD_THREADS)
	DESTDIR= ninja -C "$(PIXMAN_BUILD_DIR)" install
	$(INSTALL_PIXMAN_LIBS)
	mkdir -p "$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/pkgconfig" && printf '%s\n' \
		'prefix=$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)' \
		'exec_prefix=$${prefix}' \
		'libdir=$${prefix}' \
		'includedir=$(LIMBO_JNI_ROOT)/pixman/pixman' \
		'' \
		'Name: Pixman' \
		'Description: The pixman library' \
		'Version: 0.43.4' \
		'Libs: -L$${libdir} -lpixman-1' \
		'Cflags: -I$${includedir} -I$(PIXMAN_BUILD_DIR)/pixman' \
		> "$(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/pkgconfig/pixman-1.pc"

clean-pixman:
	-rm -rf "$(PIXMAN_BUILD_DIR)" "$(PIXMAN_INSTALL_DIR)" "$(PIXMAN_CROSS_FILE)"

# libslirp: the QEMU "user" network backend. Built as a static lib against the
# cross glib so QEMU's `-net user,model=e1000` works on Android.
# config-slirp must run after glib so slirp's pkg-config finds glib-2.0.
config-slirp: ndk pkg-config-link ffi glib
	$(CREATE_SLIRP_MESON_CROSS_FILE)
	cd $(LIMBO_JNI_ROOT)/slirp && rm -rf "$(SLIRP_BUILD_DIR)"
	# .tarball-version pins the version so build-aux/git-version-gen does not
	# abort on a version that mismatches meson.project_version().
	cd $(LIMBO_JNI_ROOT)/slirp && test -f .tarball-version || echo "4.7.0" > .tarball-version
	cd $(LIMBO_JNI_ROOT)/slirp && \
	PKG_CONFIG_PATH="$(GLIB_PKG_CONFIG_DIR)" \
	meson setup "$(SLIRP_BUILD_DIR)" . \
	--cross-file "$(SLIRP_CROSS_FILE)"

slirp: ndk
	ninja -C "$(SLIRP_BUILD_DIR)" -j $(BUILD_THREADS) libslirp.a
	DESTDIR= ninja -C "$(SLIRP_BUILD_DIR)" install
	# android-qemu-build.mak expects libslirp.a at qemu/slirp/libslirp.a for the
	# relinked libqemu-system-*.so, so mirror it there.
	mkdir -p "$(LIMBO_JNI_ROOT)/qemu/slirp"
	cp -f "$(SLIRP_INSTALL_DIR)/lib/libslirp.a" "$(LIMBO_JNI_ROOT)/qemu/slirp/libslirp.a"

clean-slirp:
	-rm -rf "$(SLIRP_BUILD_DIR)" "$(SLIRP_INSTALL_DIR)" "$(SLIRP_CROSS_FILE)"

# spice stack for the qxl-vga device (QEMU CONFIG_QXL).  All static:
#   spice-protocol (headers) -> openssl/libjpeg (spice-server deps) -> spice-server
# config-spice must run after glib/pixman so spice's pkg-config finds them.
#
# The OpenSSL Configure target name is NOT just a label: Configurations/
# 15-android.conf derives $arch from it (line ~56: `m|[^-]+-([^-]+)$|`), maps
# that to a compiler triplet (arm => armv7a-linux-androideabi, arm64 =>
# aarch64-linux-android, ...) and then selects $triarch$api-clang as CC.  So a
# hardcoded "android-arm64" silently builds AArch64 objects even into the
# armeabi-v7a prefix, and the stale libssl.a/libcrypto.a then fail to link into
# the 32-bit ARM binaries ("is incompatible with armelf_linux_eabi").  Mirror
# APP_ABI here the same way libjpeg does with -DANDROID_ABI=$(APP_ABI).
ifeq ($(APP_ABI),armeabi-v7a)
    OPENSSL_TARGET = android-arm
    # Pin the float ABI as well.  armeabi-v7a means the "softfp" ABI (base
    # AAPCS, no VFP register arguments); this NDK already defaults to softfp for
    # the armv7a-linux-androideabi triple (verified: e_flags 0x05000000, no
    # EF_ARM_ABI_FLOAT_HARD), and this build passes -mfloat-abi=softfp
    # explicitly everywhere else (ARCH_CFLAGS).  State it here too so the ABI
    # cannot drift with a compiler default change: a hard-float libssl.a cannot
    # be linked into the soft-float objects.  Bare -flags are appended to
    # CFLAGS/CXXFLAGS by Configure (see its argument parsing).
    OPENSSL_EXTRA_CFLAGS = -mfloat-abi=softfp
else ifeq ($(APP_ABI),arm64-v8a)
    OPENSSL_TARGET = android-arm64
else ifeq ($(APP_ABI),x86)
    OPENSSL_TARGET = android-x86
else ifeq ($(APP_ABI),x86_64)
    OPENSSL_TARGET = android-x86_64
endif

config-spice: ndk pkg-config-link ffi glib pixman
	# openssl 3.0.16 (static libcrypto/libssl)
	cd $(LIMBO_JNI_ROOT)/openssl && make clean >/dev/null 2>&1 || true
	cd $(LIMBO_JNI_ROOT)/openssl && \
	ANDROID_NDK_ROOT="$(NDK_ROOT)" ANDROID_NDK_HOME="$(NDK_ROOT)" \
	./Configure $(OPENSSL_TARGET) -D__ANDROID_API__=$(NDK_PLATFORM_API) \
		$(OPENSSL_EXTRA_CFLAGS) \
		--prefix="$(OPENSSL_INSTALL_DIR)" --openssldir="$(OPENSSL_INSTALL_DIR)/ssl" \
		no-shared no-tests no-legacy no-unit-test \
		no-async no-dso no-engine no-ui-console
	# libjpeg-turbo 3.0.4 (static libjpeg)
	cd $(LIMBO_JNI_ROOT)/libjpeg && rm -rf "$(JPEG_BUILD_DIR)" "$(JPEG_INSTALL_DIR)" && \
	cmake -S . -B "$(JPEG_BUILD_DIR)" -G Ninja \
		-DCMAKE_TOOLCHAIN_FILE=$(NDK_ROOT)/build/cmake/android.toolchain.cmake \
		-DANDROID_ABI=$(APP_ABI) -DANDROID_PLATFORM=android-$(NDK_PLATFORM_API) \
		-DANDROID_ARM_NEON=ON \
		-DCMAKE_INSTALL_PREFIX="$(JPEG_INSTALL_DIR)" \
		-DENABLE_SHARED=OFF -DENABLE_STATIC=ON \
		-DWITH_SIMD=ON -DWITH_TURBOJPEG=OFF \
		-DWITH_JAVA=OFF -DWITH_12BIT=OFF -DWITH_16BIT=OFF \
		-DCMAKE_BUILD_TYPE=Release
	# spice-protocol (headers only)
	$(CREATE_SPICE_PROTO_MESON_CROSS_FILE)
	cd $(LIMBO_JNI_ROOT)/spice-protocol && rm -rf "$(SPICE_PROTO_BUILD_DIR)" "$(SPICE_PROTO_INSTALL_DIR)" && \
	meson setup "$(SPICE_PROTO_BUILD_DIR)" . \
		--cross-file "$(SPICE_PROTO_CROSS_FILE)" \
		--prefix "$(SPICE_PROTO_INSTALL_DIR)" --libdir lib --buildtype release
	# build+install the spice deps first so spice-server's meson setup can find their .pc
	cd $(LIMBO_JNI_ROOT)/openssl && make -j $(BUILD_THREADS) && make install_sw
	ninja -C "$(JPEG_BUILD_DIR)" -j $(BUILD_THREADS) && cmake --install "$(JPEG_BUILD_DIR)"
	ninja -C "$(SPICE_PROTO_BUILD_DIR)" -j $(BUILD_THREADS)
	DESTDIR= ninja -C "$(SPICE_PROTO_BUILD_DIR)" install
	# spice-server 0.16.0 (static libspice-server.a, incl. spice-common subproject)
	$(CREATE_SPICE_MESON_CROSS_FILE)
	cd $(LIMBO_JNI_ROOT)/spice && rm -rf "$(SPICE_BUILD_DIR)" "$(SPICE_INSTALL_DIR)" && \
	PKG_CONFIG_PATH="$(SPICE_PROTO_PKG_CONFIG_DIR):$(OPENSSL_PKG_CONFIG_DIR):$(JPEG_PKG_CONFIG_DIR):$(GLIB_PKG_CONFIG_DIR):$(PIXMAN_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" \
	PKG_CONFIG_LIBDIR="$(SPICE_PROTO_PKG_CONFIG_DIR):$(OPENSSL_PKG_CONFIG_DIR):$(JPEG_PKG_CONFIG_DIR):$(GLIB_PKG_CONFIG_DIR):$(PIXMAN_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" \
	meson setup "$(SPICE_BUILD_DIR)" . \
		--cross-file "$(SPICE_CROSS_FILE)" \
		--prefix "$(SPICE_INSTALL_DIR)" --libdir lib --buildtype release \
		-Dgstreamer=no -Dlz4=false -Dsasl=false -Dopus=disabled \
		-Dsmartcard=disabled -Dtests=false -Dmanual=false \
		-Dstatistics=false -Dalignment-checks=false -Dextra-checks=false \
		-Ddefault_library=static

spice: ndk
	ninja -C "$(JPEG_BUILD_DIR)" -j $(BUILD_THREADS)
	cmake --install "$(JPEG_BUILD_DIR)"
	cd $(LIMBO_JNI_ROOT)/openssl && make -j $(BUILD_THREADS) && make install_sw
	ninja -C "$(SPICE_PROTO_BUILD_DIR)" -j $(BUILD_THREADS)
	DESTDIR= ninja -C "$(SPICE_PROTO_BUILD_DIR)" install
	ninja -C "$(SPICE_BUILD_DIR)" -j $(BUILD_THREADS)
	DESTDIR= ninja -C "$(SPICE_BUILD_DIR)" install

clean-spice:
	-rm -rf "$(SPICE_BUILD_DIR)" "$(SPICE_INSTALL_DIR)" "$(SPICE_CROSS_FILE)"
	-rm -rf "$(SPICE_PROTO_BUILD_DIR)" "$(SPICE_PROTO_INSTALL_DIR)" "$(SPICE_PROTO_CROSS_FILE)"
	-rm -rf "$(JPEG_BUILD_DIR)" "$(JPEG_INSTALL_DIR)"
	-rm -rf "$(OPENSSL_INSTALL_DIR)"
	-cd $(LIMBO_JNI_ROOT)/openssl && make clean >/dev/null 2>&1 || true

# GTK4 (gtk4android) display stack, only built when USE_GTK=true
# gtk builds against the jni shared libs (glib/pixman/libffi), so they must
# be built (and their .pc files generated) before we can configure GTK.
#
# libepoxy 是 gtk4android 的 meson wrap（anholt/libepoxy）：wrap 源码只有在
# `meson setup` 时才会下载/解压到 gtk4android/subprojects/libepoxy。渲染后端
# 补丁（epoxy_set_library_path / epoxy_set_library_names，见
# patches/epoxy-android-*.patch）因此必须排在 setup 之后、首次 ninja 之前；
# 放在 setup 之前时目录还不存在，补丁会被静默跳过，最终产出没有这两个符号的
# libepoxy.so（ANGLE / zink 渲染后端运行时直接不可用）。打不上直接失败，不再
# 只警告。
EPOXY_WRAP_SRC := $(LIMBO_JNI_ROOT)/gtk4android/subprojects/libepoxy
EPOXY_DISPATCH_C := $(EPOXY_WRAP_SRC)/src/dispatch_common.c
# 两个补丁按顺序应用：
#   1) ANGLE 基础改造：库名从宏常量改成 static char[]，额外导出
#      epoxy_set_library_path()（固定按 *_angle.so 命名）；
#   2) 通用库名：在 1) 之上再导出 epoxy_set_library_names()，让 zink 等任意一套
#      EGL/GLES 库都能在运行时接进来。
# 各自用引入的符号做幂等判断，所以已经打过旧版 ANGLE 补丁的源码树也能平滑升级。
PATCH_EPOXY = \
	if [ ! -f "$(EPOXY_DISPATCH_C)" ]; then \
		echo 'ERROR: libepoxy wrap 源码不存在，无法应用渲染后端补丁'; \
		exit 1; \
	fi; \
	if grep -q epoxy_set_library_path "$(EPOXY_DISPATCH_C)"; then \
		echo ">> libepoxy: ANGLE 后端补丁已应用"; \
	else \
		echo ">> libepoxy: 应用 ANGLE 后端补丁"; \
		patch -p1 -d "$(EPOXY_WRAP_SRC)" --forward < "$(EPOXY_ANGLE_PATCH)" \
			|| { echo 'ERROR: libepoxy ANGLE 补丁没打上'; exit 1; }; \
	fi; \
	if grep -q epoxy_set_library_names "$(EPOXY_DISPATCH_C)"; then \
		echo ">> libepoxy: 通用库名补丁已应用"; \
	else \
		echo ">> libepoxy: 应用通用库名补丁（zink 等后端）"; \
		patch -p1 -d "$(EPOXY_WRAP_SRC)" --forward < "$(EPOXY_NAMES_PATCH)" \
			|| { echo 'ERROR: libepoxy 通用库名补丁没打上'; exit 1; }; \
	fi

# pango 也是 gtk4android 的 meson wrap（GNOME/pango，revision = main，同样在
# `meson setup` 时才 clone 到 gtk4android/subprojects/pango），跟着上游 main 走。
#
# 上游给新枚举值加的标注宏在“版本不够”那一支写成了
#   # define PANGO_AVAILABLE_ENUMERATOR_IN_1_60  PANGO_UNAVAILABLE (1, 60)
# 而 PANGO_UNAVAILABLE() 展开成 `G_UNAVAILABLE(...) _PANGO_EXTERN`，也就是
# `__attribute__((deprecated)) extern`：用在函数声明上没问题，放进枚举体里
# clang 直接报
#   pango-glyph.h:245: error: expected '= constant-expression' or end of
#   enumerator definition
# GTK 4.23 只声明支持到 pango 1.59（编译命令里是
# -DPANGO_VERSION_MAX_ALLOWED=G_ENCODE_VERSION(1,59)），所以必然会走到这一支，
# `make gtk` 编不过。枚举值本来就没有“不可用”的语义（宏在可用分支下就是空的），
# 这里把所有 PANGO_AVAILABLE_ENUMERATOR_IN_* 的不可用分支同样清空，对上游之后
# 新增的 1.6x 版本一样生效。pango 源码树不存在时跳过（非 fallback 构建）。
PANGO_WRAP_SRC := $(LIMBO_JNI_ROOT)/gtk4android/subprojects/pango
PATCH_PANGO = \
	if [ -f "$(PANGO_WRAP_SRC)/pango/pango-version-macros.h" ]; then \
		if grep -qE 'PANGO_AVAILABLE_ENUMERATOR_IN_[0-9_]+[[:space:]]+PANGO_UNAVAILABLE' \
			"$(PANGO_WRAP_SRC)/pango/pango-version-macros.h"; then \
			echo ">> pango: 清空 PANGO_AVAILABLE_ENUMERATOR_IN_* 的不可用分支"; \
			sed -i -E \
				's@(PANGO_AVAILABLE_ENUMERATOR_IN_[0-9_]+)[[:space:]]+PANGO_UNAVAILABLE[[:space:]]*\([0-9]+,[[:space:]]*[0-9]+\)[[:space:]]*$$@\1@' \
				"$(PANGO_WRAP_SRC)/pango/pango-version-macros.h" \
				|| { echo 'ERROR: pango 枚举标注宏修补失败'; exit 1; }; \
		fi; \
	fi

config-gtk: ndk pkg-config-link ffi glib pixman
	$(CREATE_GTK_MESON_CROSS_FILE)
	# apply the required glib hack patch (meson skips diff_files for pre-existing
	# dirs); only when a glib source tree exists inside gtk4android (the wrap
	# dirs are not shipped with the submodule, so CI simply skips this)
	@if [ -f $(LIMBO_JNI_ROOT)/gtk4android/subprojects/glib/glib/gutilsprivate.h ] && \
		! grep -q 'GLIB_AVAILABLE_IN_ALL' \
		$(LIMBO_JNI_ROOT)/gtk4android/subprojects/glib/glib/gutilsprivate.h; then \
		cd $(LIMBO_JNI_ROOT)/gtk4android/subprojects/glib && \
		git apply ../packagefiles/glib/hack.patch || { echo 'ERROR: failed to apply glib hack.patch'; exit 1; }; \
	fi
	# keep the downloaded subproject sources across reconfigures
	@if [ -d "$(GTK_BUILD_DIR).subprojects-save" ]; then \
		rm -rf "$(GTK_BUILD_DIR).subprojects-save"; \
	fi; \
	if [ -d "$(GTK_BUILD_DIR)/subprojects" ]; then \
		mv "$(GTK_BUILD_DIR)/subprojects" "$(GTK_BUILD_DIR).subprojects-save"; \
	fi
	cd $(LIMBO_JNI_ROOT)/gtk4android && rm -rf "$(GTK_BUILD_DIR)" "$(GTK_INSTALL_DIR)"
	@if [ -d "$(GTK_BUILD_DIR).subprojects-save" ]; then \
		mkdir -p "$(GTK_BUILD_DIR)"; \
		cp -a "$(GTK_BUILD_DIR).subprojects-save" "$(GTK_BUILD_DIR)/subprojects"; \
		rm -rf "$(GTK_BUILD_DIR).subprojects-save"; \
	fi
	# mirror the jni shared-lib trees under the NDK sysroot: pkg-config prefixes
	# -I/-L with the sysroot when a cross config carries sys_root, and these
	# symlinks keep those prefixed paths resolvable (needs passwordless sudo)
	mkdir -p "$(dir $(SYSROOT_JNI_LINK))" "$(dir $(SYSROOT_OBJ_LINK))"; \
	ln -sfn "$(LIMBO_JNI_ROOT)" "$(SYSROOT_JNI_LINK)"; \
	ln -sfn "$(NDK_PROJECT_PATH)/obj" "$(SYSROOT_OBJ_LINK)"
	# NOTE: as the top-level project, [gtk:project options] in the cross file does NOT apply,
	# so the key options must be passed explicitly (see gtk4android README)
	# glib/pixman/libffi come from the jni builds (shared with QEMU) via pkg-config;
	# setting PKG_CONFIG_LIBDIR also keeps the host's pcre2/zlib/... out of the picture.
	cd $(LIMBO_JNI_ROOT)/gtk4android && \
	PKG_CONFIG_LIBDIR="$(GLIB_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" \
	PKG_CONFIG_PATH="$(GLIB_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" \
	meson setup "$(GTK_BUILD_DIR)" . \
		--cross-file "$(GTK_CROSS_FILE)" \
		-Dandroid-backend=true \
		-Dx11-backend=false \
		-Dwayland-backend=false \
		-Dbroadway-backend=false \
		-Dwin32-backend=false \
		-Dmacos-backend=false \
		-Dmedia-gstreamer=disabled \
		-Dprint-cups=disabled \
		-Dprint-cpdb=disabled \
		-Dcloudproviders=disabled \
		-Dcolord=disabled \
		-Dtracker=disabled \
		-Daccesskit=disabled \
		-Dsysprof=disabled \
		-Dintrospection=disabled \
		-Dbuild-demos=false \
		-Dbuild-examples=false \
		-Dbuild-tests=false \
		-Dbuild-testsuite=false \
		-Dvulkan=disabled
	# 补丁必须在 meson setup 之后应用（wrap 源码是 setup 时才下载的）
	$(PATCH_EPOXY)
	$(PATCH_PANGO)

gtk: ffi glib pixman
	# 再确认一次：config-gtk 之后源码树可能被重新解压/覆盖，补丁是幂等的
	$(PATCH_EPOXY)
	$(PATCH_PANGO)
	ninja -C "$(GTK_BUILD_DIR)" -j $(BUILD_THREADS)
	ninja -C "$(GTK_BUILD_DIR)" install
	# deploy the GTK4 shared libraries into the APK jniLibs so the app can load them
	$(CREATE_LIBSDIR)
	cp -Lf $(GTK_INSTALL_DIR)/lib/*.so $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/

clean-gtk:
	-rm -rf "$(GTK_BUILD_DIR)" "$(GTK_INSTALL_DIR)" "$(GTK_CROSS_FILE)" "$(GTK_BUILD_DIR).subprojects-save"
	# remove the sysroot-prefixed jni symlinks created by config-gtk
	rm -f "$(SYSROOT_JNI_LINK)" "$(SYSROOT_OBJ_LINK)" || true; \
	rmdir "$(dir $(SYSROOT_JNI_LINK))" "$(dir $(SYSROOT_OBJ_LINK))" 2>/dev/null || true

# virglrenderer: host side renderer behind QEMU's virtio-gpu-gl-pci device
# (CONFIG_VIRGL / USE_VIRGL in android-limbo-config.mak).  Built like the other
# meson deps against the cross glib/libffi/pixman, plus the libepoxy that
# gtk4android installs - epoxy is what QEMU's CONFIG_OPENGL and virglrenderer's
# EGL platform both link against.  EGL platform only: Android has no GLX/gbm.
#
# 依赖是 gtk（构建+安装）而不是 config-gtk：virglrenderer 通过 pkg-config 找
# epoxy.pc、运行时链接 libepoxy.so，两者都只在 GTK4 完成 install 后才出现在
# $(GTK_INSTALL_DIR) 里；而 config-gtk 还会 rm -rf $(GTK_INSTALL_DIR)，所以在
# config-virgl 里重复它会把刚装好的 GTK4 又清掉。因此 config-virgl 只能排在
# GTK4 构建之后（make limbo 里排在 make deps 之后）。
config-virgl: ndk pkg-config-link ffi glib pixman $(if $(filter true,$(USE_GTK)),gtk)
	$(CREATE_VIRGL_MESON_CROSS_FILE)
	cd $(LIMBO_JNI_ROOT)/virglrenderer && rm -rf "$(VIRGL_BUILD_DIR)" "$(VIRGL_INSTALL_DIR)"
	# The pkg-config shims must be written *after* the wipe above: they live in
	# $(VIRGL_PKG_CONFIG_DIR), i.e. inside the very install dir rm -rf removes.
	# Written first they would be gone by the time meson runs, and
	# dependency('vulkan') would then resolve against the *host* vulkan.pc and
	# link a desktop libvulkan into the Android library.
	$(CREATE_EGL_PC)
	# meson option names/types differ between virglrenderer releases (venus vs
	# venus-experimental, drm as boolean or feature, ...), so the flags are
	# derived from what the checked out tree declares - an unknown -D option is
	# only a warning in meson, but a wrong *value* is a hard error.
	# Venus is the one option that follows USE_VIRGL_VENUS instead of being
	# forced off: QEMU asks virglrenderer for VIRGL_RENDERER_VENUS when the GL
	# device is started with ,venus=on (see VMExecutor#addGraphicsOptions).
	# Everything else found stays OFF - Android has no libdrm/gbm, and the venus
	# validation layer / DRM native contexts are desktop-only.  With venus the
	# render server is required: the app sandbox cannot exec the separate
	# virgl_render_server helper, so the server sources are compiled into
	# libvirglrenderer and proxy_server_create() runs the server loop on a
	# thread of the QEMU process (ENABLE_RENDER_SERVER_INPROCESS, see
	# patches/virglrenderer-android-egl.patch).  render-server-worker=thread
	# makes each context run as a thread of that same process as well; 'process'
	# would fork+exec virgl_render_server and fail.
	cd $(LIMBO_JNI_ROOT)/virglrenderer && \
	virgl_opts="-Dplatforms=egl"; \
	if [ "$(USE_VIRGL_VENUS)" = "true" ]; then venus_on=1; else venus_on=0; fi; \
	for opt in venus venus-experimental venus-validate drm drm-msm drm-msm-experimental minigbm_allocation tests; do \
		opt_found=$$(grep -cE "option\('$$opt'|^[[:space:]]*'$$opt'[[:space:]]*," meson_options.txt 2>/dev/null || true); \
		if [ "$$opt_found" != "0" ]; then \
			opt_type=$$(grep -A4 -E "option\('$$opt'|^[[:space:]]*'$$opt'[[:space:]]*," meson_options.txt 2>/dev/null | \
				sed -n "s/.*type *: *'\([a-z]*\)'.*/\1/p" | head -n1); \
			opt_on=0; \
			if [ "$$venus_on" = "1" ]; then \
				case "$$opt" in venus|venus-experimental) opt_on=1 ;; esac; \
			fi; \
			case "$$opt_type" in \
				feature) if [ "$$opt_on" = "1" ]; then virgl_opts="$$virgl_opts -D$$opt=enabled"; else virgl_opts="$$virgl_opts -D$$opt=disabled"; fi ;; \
				boolean) if [ "$$opt_on" = "1" ]; then virgl_opts="$$virgl_opts -D$$opt=true"; else virgl_opts="$$virgl_opts -D$$opt=false"; fi ;; \
			esac; \
		fi; \
	done; \
	rs_worker=$$(grep -cE "option\('render-server-worker'|^[[:space:]]*'render-server-worker'[[:space:]]*," meson_options.txt 2>/dev/null || true); \
	if [ "$$venus_on" = "1" ] && [ "$$rs_worker" != "0" ]; then \
		virgl_opts="$$virgl_opts -Drender-server-worker=thread"; \
	fi; \
	echo ">> virglrenderer meson options:$$virgl_opts"; \
	PKG_CONFIG_PATH="$(VIRGL_PKG_CONFIG_DIR):$(GTK_PKG_CONFIG_DIR):$(GLIB_PKG_CONFIG_DIR):$(PIXMAN_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" \
	PKG_CONFIG_LIBDIR="$(VIRGL_PKG_CONFIG_DIR):$(GTK_PKG_CONFIG_DIR):$(GLIB_PKG_CONFIG_DIR):$(PIXMAN_PKG_CONFIG_DIR):$(LIBFFI_PKG_CONFIG_DIR)" \
	meson setup "$(VIRGL_BUILD_DIR)" . \
		--cross-file "$(VIRGL_CROSS_FILE)" \
		$$virgl_opts

virgl: ndk config-virgl
	ninja -C "$(VIRGL_BUILD_DIR)" -j $(BUILD_THREADS)
	DESTDIR= ninja -C "$(VIRGL_BUILD_DIR)" install
	# deploy the renderer next to the GTK libs so the app can load it
	$(CREATE_LIBSDIR)
	cp -Lf $(VIRGL_INSTALL_DIR)/lib/libvirglrenderer.so* $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/

clean-virgl:
	-rm -rf "$(VIRGL_BUILD_DIR)" "$(VIRGL_INSTALL_DIR)" "$(VIRGL_CROSS_FILE)"

# ---------------------------------------------------------------------------
# Mesa（zink）：virglrenderer 的另一种 GL/GLES 实现（USE_VIRGL_ZINK）
#
# 只编 Mesa 的 GL/GLES 前端 + zink 这一个 gallium 驱动：zink 把 GL 调用翻译成
# 设备 Vulkan 驱动（系统 libvulkan.so）的调用，比厂商 GL 驱动更容易满足 vrend
# 对 GLES 3.x/GL 4.x 的要求。产物：
#   libEGL_zink.so / libGLESv1_CM_zink.so / libGLESv2_zink.so
#   libgallium_dri.so / libglapi.so
# 与 ANGLE 一样不参与 QEMU 编译，运行时由 libepoxy + SDL2 指向它们
# （见 limbo/vm-executor-jni.c 的 limbo_apply_gl_backend）。
#
# 注意：
#   * 这里没有把 Mesa 的 .pc 加进全局 PKG_CONFIG_PATH——Mesa 只是运行时替换，
#     编译期不能影响 QEMU/virglrenderer 对系统 EGL/GLES 的解析；
#   * Mesa 的 meson 选项在各版本之间有增删，和 virglrenderer 一样先探测
#     meson_options.txt 再传：未知 -D 只是警告，但值类型不符会直接失败；
#   * 需要 host 的 python3 + mako（Mesa 代码生成），缺失时 config-mesa 直接报错。
# ---------------------------------------------------------------------------
fetch-mesa:
	@if [ "$(USE_VIRGL_ZINK)" != "true" ] && [ "$(USE_TURNIP)" != "true" ]; then \
		echo ">> USE_VIRGL_ZINK=$(USE_VIRGL_ZINK) USE_TURNIP=$(USE_TURNIP)，跳过 Mesa"; \
	elif [ -f "$(MESA_SRC_DIR)/meson.build" ]; then \
		echo ">> Mesa 已存在，跳过"; \
	else \
		echo ">> GET Mesa $(MESA_VERSION)"; \
		rm -rf "$(MESA_SRC_DIR)" /tmp/mesa-$(MESA_VERSION) /tmp/mesa-mesa-$(MESA_VERSION); \
		ok=0; \
		for url in $(MESA_TGZ) $(MESA_TGZ_ALT); do \
			rm -f /tmp/mesa-$(MESA_VERSION).tar.xz /tmp/mesa-$(MESA_VERSION).tar.gz; \
			echo ">> Mesa 下载 $$url"; \
			case "$$url" in \
				*.tar.xz) \
					if wget --quiet --tries=1 --timeout=180 -O /tmp/mesa-$(MESA_VERSION).tar.xz "$$url" && \
					   xz -t /tmp/mesa-$(MESA_VERSION).tar.xz 2>/dev/null && \
					   tar -xJf /tmp/mesa-$(MESA_VERSION).tar.xz -C /tmp; then ok=1; fi ;; \
				*) \
					if wget --quiet --tries=1 --timeout=180 -O /tmp/mesa-$(MESA_VERSION).tar.gz "$$url" && \
					   gzip -t /tmp/mesa-$(MESA_VERSION).tar.gz 2>/dev/null && \
					   tar -xzf /tmp/mesa-$(MESA_VERSION).tar.gz -C /tmp; then ok=1; fi ;; \
			esac; \
			[ $$ok -eq 1 ] && break; \
			echo ">> Mesa 下载失败或压缩包不完整，换下一个源"; \
		done; \
		if [ $$ok -ne 1 ]; then \
			echo "ERROR: Mesa $(MESA_VERSION) 下载失败或压缩包损坏"; \
			rm -f /tmp/mesa-$(MESA_VERSION).tar.xz /tmp/mesa-$(MESA_VERSION).tar.gz; \
			exit 1; \
		fi; \
		src=$$(ls -d /tmp/mesa-$(MESA_VERSION) /tmp/mesa-mesa-$(MESA_VERSION) 2>/dev/null | head -n1); \
		if [ -z "$$src" ]; then echo "ERROR: Mesa 解压目录不存在"; exit 1; fi; \
		mv -f "$$src" "$(MESA_SRC_DIR)"; \
		rm -f /tmp/mesa-$(MESA_VERSION).tar.xz /tmp/mesa-$(MESA_VERSION).tar.gz; \
	fi

# 注意 -D 选项的取法：Mesa 25 起 meson_options.txt 改名为 meson.options，选项
# 名字也变过（tests -> build-tests），所以下面用 add_opt 先探测再传，只传源码树
# 里真实存在的选项（传不存在的选项 meson 会直接报错）。
# libdrm：Mesa 25 把 android 也算进 system_has_kms_drm，只要编 gallium(zink) +
# egl 就会 with_dri=true 并要求 libdrm，而 NDK 不带 libdrm。这里打开依赖回退，
# 让 meson 用 Mesa 自带的 subprojects/libdrm.wrap 现场编译，并让 libdrm 静态
# 链进 Mesa 的 .so —— 否则多出来的 libdrm.so.2 还得一起打进 APK（SONAME 带
# 版本号，Android 的 dlopen 路径解析反而更麻烦）。
config-mesa: ndk
	@if [ "$(USE_VIRGL_ZINK)" != "true" ]; then \
		echo ">> USE_VIRGL_ZINK=$(USE_VIRGL_ZINK)，跳过 Mesa 配置"; \
	elif [ "$(USE_VIRGL)" != "true" ]; then \
		echo "ERROR: USE_VIRGL_ZINK=true 需要 USE_VIRGL=true（zink 是 virgl 的渲染后端）"; \
		exit 1; \
	elif [ ! -f "$(MESA_SRC_DIR)/meson.build" ]; then \
		echo "ERROR: Mesa 源码不存在（$(MESA_SRC_DIR)），先执行 make fetch-mesa"; \
		exit 1; \
	elif ! python3 -c 'import mako' >/dev/null 2>&1; then \
		echo "ERROR: Mesa 的构建需要 python3 的 mako 模块（pip3 install mako）"; \
		exit 1; \
	else \
		echo ">> Mesa 配置（$(MESA_BUILDTYPE), $(APP_ABI), platforms=$(MESA_PLATFORMS)）"; \
		if [ -f "$(MESA_SW_DRI_WINSYS)" ] && \
		   ! grep -q '#undef HAVE_SYS_SHM_H' "$(MESA_SW_DRI_WINSYS)"; then \
			echo ">> Mesa: 应用 Android 无 SysV shm 补丁"; \
			patch -p1 -d "$(MESA_SRC_DIR)" --forward < "$(MESA_PATCH)" \
				|| { echo 'ERROR: Mesa 的 shm 补丁没打上'; exit 1; }; \
		fi; \
		if [ -f "$(MESA_DRI_SYM)" ] && \
		   ! grep -q '__emutls_v._mesa_glapi_tls_Context' "$(MESA_DRI_SYM)"; then \
			echo ">> Mesa: 应用 emutls glapi 导出补丁"; \
			patch -p1 -d "$(MESA_SRC_DIR)" --forward < "$(MESA_EMUTLS_PATCH)" \
				|| { echo 'ERROR: Mesa 的 emutls 导出补丁没打上'; exit 1; }; \
		fi; \
		if [ -f "$(MESA_STUB_MESON)" ] && \
		   ! grep -q 'stub_libs += static_library(' "$(MESA_STUB_MESON)"; then \
			echo ">> Mesa: 应用 android-stub 静态链接补丁"; \
			patch -p1 -d "$(MESA_SRC_DIR)" --forward < "$(MESA_STUB_PATCH)" \
				|| { echo 'ERROR: Mesa 的 android-stub 补丁没打上'; exit 1; }; \
		fi; \
		if [ -f "$(MESA_STUB_MESON)" ] && \
		   ! grep -q 'static_stub_libs' "$(MESA_STUB_MESON)"; then \
			echo ">> Mesa: 应用 android-stub public 库回退为动态加载补丁"; \
			patch -p1 -d "$(MESA_SRC_DIR)" --forward < "$(MESA_STUB_PUBLIC_PATCH)" \
				|| { echo 'ERROR: Mesa 的 android-stub public 库补丁没打上'; exit 1; }; \
		fi; \
		if [ -f "$(MESA_HW_STUB)" ] && \
		   ! grep -q 'return -ENOENT' "$(MESA_HW_STUB)"; then \
			echo ">> Mesa: 应用 hw_get_module() 如实失败补丁"; \
			patch -p1 -d "$(MESA_SRC_DIR)" --forward < "$(MESA_HW_STUB_PATCH)" \
				|| { echo 'ERROR: Mesa 的 hw_get_module() 补丁没打上'; exit 1; }; \
		fi; \
		if [ -f "$(MESA_ANDROID_EGL_PLATFORM)" ] && \
		   ! grep -q 'droid_kopper_display_vtbl' "$(MESA_ANDROID_EGL_PLATFORM)"; then \
			echo ">> Mesa: 应用 zink 的 Android 表面(kopper)补丁"; \
			patch -p1 -d "$(MESA_SRC_DIR)" --forward < "$(MESA_ZINK_ANDROID_PATCH)" \
				|| { echo 'ERROR: Mesa 的 zink Android 表面补丁没打上'; exit 1; }; \
		fi; \
		$(CREATE_MESA_MESON_CROSS_FILE); \
		rm -rf "$(MESA_BUILD_DIR)" "$(MESA_INSTALL_DIR)"; \
		$(CREATE_MESA_PC); \
		cd $(MESA_SRC_DIR) && \
		mesa_opts=""; \
		opts_file=meson_options.txt; \
		[ -f "$$opts_file" ] || opts_file=meson.options; \
		if [ ! -f "$$opts_file" ]; then \
			echo "ERROR: Mesa 源码里既没有 meson_options.txt 也没有 meson.options"; exit 1; \
		fi; \
		has_opt() { \
			grep -qE "option\('$$1'" "$$opts_file" 2>/dev/null || \
			grep -qE "^[[:space:]]*'$$1'[[:space:]]*," "$$opts_file" 2>/dev/null; \
		}; \
		add_opt() { \
			if has_opt "$$1"; then mesa_opts="$$mesa_opts -D$$1=$$2"; fi; \
		}; \
		add_opt platforms "$(MESA_PLATFORMS)"; \
		add_opt platform-sdk-version "$(MESA_PLATFORM_SDK)"; \
		add_opt android-stub true; \
		add_opt android-libbacktrace disabled; \
		add_opt gallium-drivers zink; \
		add_opt vulkan-drivers ""; \
		add_opt egl enabled; \
		add_opt gbm disabled; \
		add_opt glx disabled; \
		add_opt glvnd disabled; \
		add_opt opengl false; \
		add_opt gles1 enabled; \
		add_opt gles2 enabled; \
		add_opt llvm disabled; \
		add_opt lmsensors disabled; \
		add_opt valgrind disabled; \
		add_opt zlib enabled; \
		add_opt shared-glapi enabled; \
		add_opt build-tests false; \
		add_opt tests disabled; \
		add_opt tools ""; \
		add_opt allow-fallback-for libdrm; \
		mesa_opts="$$mesa_opts -Dlibdrm:default_library=static"; \
		echo ">> Mesa meson options:$$mesa_opts"; \
		PKG_CONFIG_PATH="$(MESA_PKG_CONFIG_DIR)" \
		PKG_CONFIG_LIBDIR="$(MESA_PKG_CONFIG_DIR)" \
		meson setup "$(MESA_BUILD_DIR)" . \
			--cross-file "$(MESA_CROSS_FILE)" \
			--prefix "$(MESA_INSTALL_DIR)" \
			$$mesa_opts; \
	fi

mesa: ndk config-mesa
	@if [ "$(USE_VIRGL_ZINK)" = "true" ]; then \
		echo ">> Mesa 构建（ninja -C $(MESA_BUILD_DIR)）"; \
		ninja -C "$(MESA_BUILD_DIR)" -j $(BUILD_THREADS) && \
		echo ">> Mesa 安装到 $(MESA_INSTALL_DIR)" && \
		DESTDIR= ninja -C "$(MESA_BUILD_DIR)" install || exit 1; \
		$(CREATE_LIBSDIR); \
		libdir="$(MESA_INSTALL_DIR)/lib"; \
		if [ ! -d "$$libdir" ]; then libdir="$(MESA_INSTALL_DIR)/lib64"; fi; \
		deploy() { \
			src="$$1"; dst="$$2"; \
			if [ ! -f "$$src" ]; then echo ">> WARNING: 缺少 $$src"; return 0; fi; \
			cp -Lf "$$src" "$(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/$$dst"; \
			if command -v patchelf >/dev/null 2>&1; then \
				patchelf --set-soname "$$dst" "$(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/$$dst"; \
			else \
				echo ">> WARNING: 没找到 patchelf，$$dst 的 SONAME 仍是 $$(basename "$$src")"; \
			fi; \
		}; \
		deploy "$$libdir/libEGL.so" libEGL_zink.so; \
		deploy "$$libdir/libGLESv1_CM.so" libGLESv1_CM_zink.so; \
		deploy "$$libdir/libGLESv2.so" libGLESv2_zink.so; \
		for extra in libgallium_dri.so libglapi.so; do \
			if [ -f "$$libdir/$$extra" ]; then \
				cp -Lf "$$libdir/$$extra" "$(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/"; \
			fi; \
		done; \
		echo ">> Mesa 完成"; \
	else \
		echo ">> USE_VIRGL_ZINK=$(USE_VIRGL_ZINK)，跳过 Mesa 构建"; \
	fi


# ---------------------------------------------------------------------------
# Turnip（Mesa freedreno Vulkan 驱动）——vmvga 3D 的实际渲染后端
#
# 设备厂商的 Vulkan blob 只报 1.1.128 且缺 maintenance5/pipeline_library，
# DXVK 2.x 起不来；Turnip 在 a6xx 上直接报 Vulkan 1.3 且这些扩展全开，是唯一
# 现实路径。产物 libvulkan_turnip.so 由随包的 Khronos loader 通过
# VK_ICD_FILENAMES 加载（见 make vulkan-loader 与 vmware_vga_dxvk.c）。
#
# 与 zink 那次 Mesa 构建的区别：只要 Vulkan ICD，不要 EGL/GLES/gallium；
# kmd 用 kgsl（Android 的 /dev/kgsl-3d0 后端，不需要 libdrm）。
# Mesa 25 起选项由 freedreno-kgsl(布尔) 改成 freedreno-kmds(数组)。
#
# 用法：
#   make fetch-mesa USE_TURNIP=true
#   make turnip
# ---------------------------------------------------------------------------
USE_TURNIP            ?= false
# 随包 Vulkan loader：DXVK 要一个认 VK_ICD_FILENAMES 的 loader 才能加载
# 自定义 ICD（Turnip），所以默认跟随 DXVK 一起构建。
VULKAN_LOADER_ENABLED ?= $(DXVK_ENABLED)
TURNIP_BUILD_DIR      := $(MESA_SRC_DIR)/build-turnip-$(APP_ABI)
TURNIP_INSTALL_DIR    := $(MESA_SRC_DIR)/turnip-install/$(APP_ABI)
TURNIP_CROSS_FILE     := $(LIMBO_JNI_ROOT)/android-config/meson-turnip-android-cross.ini
# Turnip 自己的 pkg-config 沙箱：不隔离的话 mesa 的 libarchive 子项目会通过宿主
# /usr/lib/x86_64-linux-gnu/pkgconfig 找到宿主 libattr/libz/liblzma 和 -lbz2，
# 把 x86_64 的库塞进 aarch64 的链接命令（ld.lld: unable to find library -lbz2）。
TURNIP_PKG_CONFIG_DIR := $(MESA_SRC_DIR)/turnip-pkgconfig/$(APP_ABI)
TURNIP_SO             := $(TURNIP_INSTALL_DIR)/lib/libvulkan_freedreno.so
TURNIP_OUT            := $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/libvulkan_turnip.so
# Turnip 在 android 形态下只导出 HMI（hwvulkan HAL 用），而我们的 Khronos
# loader 需要标准 ICD 入口；vk_instance.c 里早就实现了，只是被导出表藏掉。
MESA_TURNIP_ICD_PATCH := $(LIMBO_JNI_ROOT)/patches/mesa-turnip-android-icd-symbols.patch
MESA_TURNIP_ICD_SYM   := $(MESA_SRC_DIR)/src/vulkan/vulkan-android.sym

config-turnip:
	@if [ "$(USE_TURNIP)" != "true" ]; then \
		echo ">> USE_TURNIP=$(USE_TURNIP)，跳过 Turnip 配置"; exit 0; \
	fi; \
	if [ ! -f "$(MESA_SRC_DIR)/meson.build" ]; then \
		echo "ERROR: Mesa 源码不存在，先执行 make fetch-mesa USE_TURNIP=true"; exit 1; \
	fi; \
	echo ">> Turnip 配置（$(APP_ABI), kmd=kgsl, sdk=$(MESA_PLATFORM_SDK)）"; \
	if [ -f "$(MESA_TURNIP_ICD_SYM)" ] && \
	   ! grep -q 'vk_icdGetInstanceProcAddr' "$(MESA_TURNIP_ICD_SYM)"; then \
		echo ">> Mesa: 给 Turnip 补标准 ICD 导出符号"; \
		patch -p1 -d "$(MESA_SRC_DIR)" --forward < "$(MESA_TURNIP_ICD_PATCH)" \
			|| { echo 'ERROR: Turnip 的 ICD 符号补丁没打上'; exit 1; }; \
	fi; \
	sed \
		-e 's|@TOOLCHAIN_CLANG_PREFIX@|$(TOOLCHAIN_CLANG_PREFIX)|g' \
		-e 's|@TARGET_PREFIX@|$(TARGET_PREFIX)|g' \
		-e 's|@MESA_PLATFORM_SDK@|$(MESA_PLATFORM_SDK)|g' \
		-e 's|@MESA_INSTALL_DIR@|$(TURNIP_INSTALL_DIR)|g' \
		-e 's|@MESA_BUILDTYPE@|$(MESA_BUILDTYPE)|g' \
		-e 's|@MESON_CPU_FAMILY@|$(MESON_CPU_FAMILY)|g' \
		-e 's|@MESON_CPU@|$(MESON_CPU)|g' \
		"$(MESA_CROSS_FILE_TEMPLATE)" > "$(TURNIP_CROSS_FILE)"; \
	rm -rf "$(TURNIP_BUILD_DIR)" "$(TURNIP_INSTALL_DIR)" "$(TURNIP_PKG_CONFIG_DIR)"; \
	mkdir -p "$(TURNIP_PKG_CONFIG_DIR)"; \
	printf '%s\n' \
		'Name: zlib' \
		'Description: Android zlib (NDK sysroot stub)' \
		'Version: 1.3' \
		'Cflags: -I$(SYSROOT)/usr/include' \
		'Libs: -L$(SYSROOT)/usr/lib/$(HOST_PREFIX)/$(NDK_PLATFORM_API) -lz' \
		'' \
		> "$(TURNIP_PKG_CONFIG_DIR)/zlib.pc"; \
	cd "$(MESA_SRC_DIR)" && \
	PKG_CONFIG_PATH="$(TURNIP_PKG_CONFIG_DIR)" \
	PKG_CONFIG_LIBDIR="$(TURNIP_PKG_CONFIG_DIR)" \
		meson setup "$(TURNIP_BUILD_DIR)" . \
			--cross-file "$(TURNIP_CROSS_FILE)" \
			--prefix "$(TURNIP_INSTALL_DIR)" \
			-Dplatforms=android \
			-Dplatform-sdk-version=$(MESA_PLATFORM_SDK) \
			-Dandroid-stub=true \
			-Dandroid-strict=false \
			-Dgallium-drivers= \
			-Dvulkan-drivers=freedreno \
			-Dfreedreno-kmds=kgsl \
			-Dglx=disabled -Degl=disabled -Dgles1=disabled -Dgles2=disabled \
			-Dopengl=false -Dgbm=disabled \
			-Dllvm=disabled -Dlmsensors=disabled -Dvalgrind=disabled \
			-Dbuild-tests=false -Dtools= || exit 1

turnip: config-turnip
	@if [ "$(USE_TURNIP)" != "true" ]; then echo ">> USE_TURNIP=$(USE_TURNIP)，跳过 Turnip 构建"; exit 0; fi; \
	echo ">> Turnip 构建"; \
	ninja -C "$(TURNIP_BUILD_DIR)" -j $(BUILD_THREADS) || exit 1; \
	ninja -C "$(TURNIP_BUILD_DIR)" install || exit 1; \
	if [ ! -f "$(TURNIP_SO)" ]; then echo "ERROR: 没有生成 $(TURNIP_SO)"; exit 1; fi; \
	mkdir -p "$(dir $(TURNIP_OUT))"; \
	cp -Lf "$(TURNIP_SO)" "$(TURNIP_OUT)" || exit 1; \
	$(STRIP) "$(TURNIP_OUT)"; \
	ls -la "$(TURNIP_OUT)"

clean-turnip:
	-@rm -rf "$(TURNIP_BUILD_DIR)" "$(TURNIP_INSTALL_DIR)" "$(TURNIP_CROSS_FILE)" "$(TURNIP_PKG_CONFIG_DIR)"

# ---------------------------------------------------------------------------
# PanVK（Mesa panfrost Vulkan 驱动）——Mali GPU 上的 vmvga 3D 后端
#
# Turnip 只认 kgsl（Adreno），Mali 设备上拿不到任何物理设备，DXVK 初始化失败
# 后整屏黑。Winlator 一类方案在 Mali 上用的就是 PanVK：直接对厂商的
# mali_kbase（/dev/mali0）说话，不需要 root / 自定义内核。
#
# 与 Turnip 不同，这里不在本仓库编 Mesa——PanVK 的 kbase 后端是一整套针对
# 特定 Mesa 版本维护的补丁栈（GPU 代数、CSF/JM 前端、per-arch profile），自己
# 维护一份不现实。改为在构建期拉取上游发布的“通用” Android aarch64 ICD，
# 和 Winlator 从驱动仓库取预编译驱动的做法一致；版本与 sha256 都钉死。
#
# 产物 libvulkan_panvk.so 与 Turnip 并列，QEMU 把两者同时挂进
# VK_ICD_FILENAMES（Turnip:PanVK），由 loader 各自枚举，拿不到设备的一方被跳过
# （见 hw/display/vmware_vga_dxvk.c）。
#
# 下载或校验失败会直接终止构建，避免打出“看着有 PanVK、实际没打进去”的 APK。
# 用法：
#   make fetch-panvk && make panvk
# ---------------------------------------------------------------------------
USE_PANVK             ?= false
ifeq ($(DXVK_ENABLED)$(USE_PANVK),truetrue)
PANVK_ENABLED         := true
else
PANVK_ENABLED         := false
endif
PANVK_TAG             ?= panvk-kbase-v26.3.1
PANVK_ASSET           ?= libvulkan_panfrost-android-aarch64.so
# 上游 release 资产自带的 digest（sha256），防止半截下载或资产被替换。
PANVK_SHA256          ?= 62c2b3f98ca987d5ab50b6f01e2d2c1c5b3ee995fe93666aa5da9415f65c3348
PANVK_URL             ?= https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/$(PANVK_TAG)/$(PANVK_ASSET)
PANVK_DOWNLOAD_DIR    := $(LIMBO_JNI_ROOT)/panvk
PANVK_DOWNLOAD        := $(PANVK_DOWNLOAD_DIR)/$(PANVK_ASSET)
PANVK_OUT             := $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/libvulkan_panvk.so

fetch-panvk:
	@if [ "$(PANVK_ENABLED)" != "true" ]; then \
		echo ">> USE_PANVK=$(USE_PANVK) DXVK_ENABLED=$(DXVK_ENABLED)，跳过 PanVK"; exit 0; \
	fi; \
	if [ "$(APP_ABI)" != "arm64-v8a" ]; then \
		echo ">> PanVK 预编译包只有 arm64-v8a，$(APP_ABI) 跳过"; exit 0; \
	fi; \
	sha() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$$1" | awk '{print $$1}'; else shasum -a 256 "$$1" | awk '{print $$1}'; fi; }; \
	if [ -f "$(PANVK_DOWNLOAD)" ] && [ "$$(sha "$(PANVK_DOWNLOAD)")" = "$(PANVK_SHA256)" ]; then \
		echo ">> PanVK 已下载且校验通过，跳过"; exit 0; \
	fi; \
	mkdir -p "$(PANVK_DOWNLOAD_DIR)"; \
	rm -f "$(PANVK_DOWNLOAD)" "$(PANVK_DOWNLOAD).part"; \
	echo ">> GET $(PANVK_URL)"; \
	curl -fL --retry 3 --retry-delay 2 -o "$(PANVK_DOWNLOAD).part" "$(PANVK_URL)" \
		|| { rm -f "$(PANVK_DOWNLOAD).part"; echo 'ERROR: PanVK 下载失败'; exit 1; }; \
	got=$$(sha "$(PANVK_DOWNLOAD).part"); \
	if [ "$$got" != "$(PANVK_SHA256)" ]; then \
		rm -f "$(PANVK_DOWNLOAD).part"; \
		echo "ERROR: PanVK 校验失败（期望 $(PANVK_SHA256)，实际 $$got）"; exit 1; \
	fi; \
	mv -f "$(PANVK_DOWNLOAD).part" "$(PANVK_DOWNLOAD)"; \
	echo ">> PanVK $(PANVK_TAG) 就绪"

panvk: fetch-panvk
	@if [ "$(PANVK_ENABLED)" != "true" ]; then \
		echo ">> USE_PANVK=$(USE_PANVK) DXVK_ENABLED=$(DXVK_ENABLED)，跳过 PanVK 部署"; exit 0; \
	fi; \
	if [ "$(APP_ABI)" != "arm64-v8a" ]; then exit 0; fi; \
	mkdir -p "$(dir $(PANVK_OUT))"; \
	cp -Lf "$(PANVK_DOWNLOAD)" "$(PANVK_OUT)" || exit 1; \
	$(STRIP) "$(PANVK_OUT)"; \
	ls -la "$(PANVK_OUT)"

clean-panvk:
	-@rm -rf "$(PANVK_DOWNLOAD_DIR)" "$(PANVK_OUT)"

clean-mesa:
	-rm -rf "$(MESA_BUILD_DIR)" "$(MESA_INSTALL_DIR)" "$(MESA_CROSS_FILE)"

# ---------------------------------------------------------------------------
# ANGLE (google/angle): OpenGL ES -> Vulkan Translator layer for Android.
# 作用：在不支持硬件 GLES 的设备上，让 virglrenderer 的 GL 后端通过 ANGLE
# 转译到 Vulkan，实现 virtio-gpu-gl-pci 的软件渲染兜底。与运行时切换配合
# 见 limbo/vm-executor-jni.c（epoxy_set_library_path + set_library_path）。
#
# 构建：ANGLE 官方只支持 GN + depot_tools（仓库内无 CMakeLists.txt，见其
# doc/DevSetupAndroid.md，且 Android 目标只能在 Linux 上构建），所以走：
#   fetch-angle  -> 浅克隆 google/angle@$(ANGLE_TAG) 与 depot_tools，写 .gclient
#                   （target_os = ["android"]）后 gclient sync 拉 DEPS 里的
#                   vulkan-deps / SwiftShader / NDK 等第三方源码
#   config-angle -> gn gen 出 $(ANGLE_BUILD_DIR)
#   angle        -> ninja 编出 libEGL_angle.so / libGLESv2_angle.so /
#                   libGLESv1_CM_angle.so（Android 上 ANGLE 默认带 _angle 后缀，
#                   见 gni/angle.gni 的 angle_libs_suffix），再部署到 jniLibs
# 与其它依赖一样保持在 Makefile 里，CI 只需 USE_ANGLE=true（见 build.yml）。
#
# ANGLE 与 virglrenderer 无编译期依赖：ANGLE 只是 virgl 的运行时备选后端，
# libepoxy 在运行时 dlopen 它。因此顺序上 ANGLE 可排在任何位置。
# ---------------------------------------------------------------------------
# GN 参数（--args）说明：
#   * target_os/target_cpu：Android 交叉编译目标，target_cpu 见 ANGLE_TARGET_CPU；
#   * is_component_build=false：编成自包含 .so（libc++ 静态链入），APK 里只带
#     这三个库即可，和运行时 dlopen 的方式一致；
#   * use_remoteexec=false：ANGLE 上游 CI 用 RBE，本地/开源 runner 没有；
#   * angle_enable_vulkan=true：Android 上唯一可用的后端（GLES -> Vulkan）；
#   * angle_enable_swiftshader=false：不打包 SwiftShader Vulkan ICD（体积大，
#     运行时直接用设备自带的 Vulkan 驱动）；
#   * treat_warnings_as_errors=false：NDK/编译器版本与 ANGLE 上游 CI 不同，
#     避免新增告警直接中断构建。
ANGLE_GN_ARGS = is_debug=false target_os="android" target_cpu="$(ANGLE_TARGET_CPU)" is_component_build=false use_remoteexec=false angle_enable_vulkan=true angle_enable_swiftshader=false treat_warnings_as_errors=false

config-angle: ndk
	@if [ "$(USE_ANGLE)" != "true" ]; then \
		echo ">> USE_ANGLE=$(USE_ANGLE)，跳过 ANGLE 配置"; \
	elif [ ! -f "$(ANGLE_SRC_DIR)/BUILD.gn" ]; then \
		echo "ERROR: ANGLE 源码不存在（$(ANGLE_SRC_DIR)），先执行 make fetch-angle"; exit 1; \
	elif [ ! -x "$(ANGLE_DEPOT_TOOLS)/gn" ]; then \
		echo "ERROR: depot_tools 不存在（$(ANGLE_DEPOT_TOOLS)），先执行 make fetch-angle"; exit 1; \
	else \
		echo ">> ANGLE GN 配置（target_cpu=$(ANGLE_TARGET_CPU), $(APP_ABI)）"; \
		rm -rf "$(ANGLE_BUILD_DIR)" "$(ANGLE_INSTALL_DIR)"; \
		mkdir -p "$(ANGLE_INSTALL_DIR)/lib"; \
		cd "$(ANGLE_SRC_DIR)" && PATH="$(ANGLE_DEPOT_TOOLS):$$PATH" \
			"$(ANGLE_DEPOT_TOOLS)/gn" gen "$(ANGLE_BUILD_DIR)" \
			--args='$(ANGLE_GN_ARGS)' || { \
				echo 'ERROR: gn gen 失败（检查上面的 GN 参数/DEPS 是否完整）'; exit 1; }; \
	fi

angle: ndk config-angle
	@if [ "$(USE_ANGLE)" = "true" ]; then \
		echo ">> ANGLE 构建（ninja -C $(ANGLE_BUILD_DIR) $(ANGLE_LIBS)）"; \
		ninja -C "$(ANGLE_BUILD_DIR)" -j $(BUILD_THREADS) $(ANGLE_LIBS); \
		echo ">> ANGLE 部署 .so 到 jniLibs"; \
		$(CREATE_LIBSDIR); \
		for lib in $(ANGLE_LIBS); do \
			cp -f "$(ANGLE_BUILD_DIR)/$$lib" "$(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/"; \
			cp -f "$(ANGLE_BUILD_DIR)/$$lib" "$(ANGLE_INSTALL_DIR)/lib/"; \
		done; \
		echo ">> ANGLE 完成"; \
	else \
		echo ">> USE_ANGLE=$(USE_ANGLE)，跳过 ANGLE 构建"; \
	fi

clean-angle:
	-rm -rf "$(ANGLE_BUILD_DIR)" "$(ANGLE_INSTALL_DIR)"

# ANGLE 源码获取：google/angle（GitHub 镜像，$(ANGLE_TAG) 是 chromium/XXXX 分支
# 或 tag）+ depot_tools（提供 gclient/gn）。
# ANGLE 的第三方依赖全靠 DEPS，顶层浅克隆本身是不完整的，必须再 gclient sync：
# .gclient 放在 jni 根目录（solutions 指向 angle/，managed=False 表示不要
# gclient 去更新我们这个固定 tag 的 clone，只同步 DEPS），target_os 声明
# android 才会把 NDK / Android 相关依赖拉下来。首次同步约 1~2GB。
fetch-angle:
	@if [ "$(USE_ANGLE)" != "true" ]; then \
		echo ">> USE_ANGLE=$(USE_ANGLE)，跳过 ANGLE 源码获取"; \
	else \
		if [ ! -x "$(ANGLE_DEPOT_TOOLS)/gclient" ]; then \
			echo ">> GET depot_tools"; \
			rm -rf "$(ANGLE_DEPOT_TOOLS)"; \
			git clone --depth 1 https://chromium.googlesource.com/chromium/tools/depot_tools.git \
				"$(ANGLE_DEPOT_TOOLS)"; \
		fi; \
		if [ ! -f "$(ANGLE_SRC_DIR)/BUILD.gn" ]; then \
			echo ">> GET ANGLE @ $(ANGLE_TAG) from $(ANGLE_URL)"; \
			rm -rf "$(ANGLE_SRC_DIR)"; \
			git clone --depth 1 --branch "$(ANGLE_TAG)" --single-branch "$(ANGLE_URL)" \
				"$(ANGLE_SRC_DIR)" || { echo 'ERROR: ANGLE 克隆失败（检查 ANGLE_TAG）'; exit 1; }; \
		fi; \
		echo ">> gclient sync（$(ANGLE_GCLIENT_FILE)）"; \
		printf '%s\n' \
			'solutions = [' \
			'  {' \
			'    "name": "angle",' \
			'    "url": "$(ANGLE_URL)",' \
			'    "managed": False,' \
			'    "custom_deps": {},' \
			'  },' \
			']' \
			'target_os = ["android"]' \
			> "$(ANGLE_GCLIENT_FILE)"; \
		cd "$(LIMBO_JNI_ROOT)" && PATH="$(ANGLE_DEPOT_TOOLS):$$PATH" \
			"$(ANGLE_DEPOT_TOOLS)/gclient" sync --no-history -j $(BUILD_THREADS) \
			|| { echo 'ERROR: gclient sync 失败（ANGLE DEPS 没拉全）'; exit 1; }; \
	fi

_qemu: ndk
	cd $(LIMBO_JNI_ROOT)/qemu && $(MAKE) all -j $(BUILD_THREADS) BUILD_GUEST=$(BUILD_GUEST)

config-qemu: ndk pkg-config-link fetch-qemu
	@if [ "$(USE_VIRGL)" = "true" ] && [ "$(USE_GTK)" != "true" ]; then \
		echo ">> WARNING: USE_VIRGL=true needs the libepoxy provided by the gtk4android"; \
		echo ">>          prefix (USE_GTK=true) - QEMU's -Dopengl=enabled fails without it"; \
	fi
	@if [ "$(USE_VIRGL)" = "true" ] && [ -z "$(VIRGL_MESON_FLAGS)" ]; then \
		echo ">> NOTE: this QEMU tree declares no virglrenderer/opengl meson option:"; \
		echo ">>       virtio-gpu-gl-pci will NOT be part of the build (set USE_VIRGL=false to silence)"; \
	fi
	$(MAKE) -f $(LIMBO_JNI_ROOT)/android-config/android-qemu-config.mak ACCEL_MESON_FLAGS="$(ACCEL_MESON_FLAGS)" AGL_MESON_FLAGS="$(AGL_MESON_FLAGS)" VIRGL_MESON_FLAGS="$(VIRGL_MESON_FLAGS)" SPICE_CONFIGURE_FLAG="$(SPICE_CONFIGURE_FLAG)" SDL_CONFIGURE_FLAGS="$(SDL_CONFIGURE_FLAGS)" GTK_CONFIGURE_FLAGS="$(GTK_CONFIGURE_FLAGS)"

clean-qemu:
	-cd $(LIMBO_JNI_ROOT)/qemu && $(MAKE) distclean
	-cd $(LIMBO_JNI_ROOT)/qemu && $(MAKE) clean
	-rm $(NDK_PROJECT_PATH)/obj/local/$(APP_ABI)/libqemu-system-x86_64.a
	-rm -rf ../assets/roms/* 
	-rm -rf $(LIMBO_APP_LIBS)/assets/roms/*

# virglrenderer 不在这里配置/构建：它依赖 GTK4 安装出来的 epoxy（见 config-virgl
# 注释），必须排在 deps（构建+安装 GTK4）之后，因此由 limbo 目标显式执行。
config-deps: ndk config-ffi config-glib config-pixman config-slirp $(SPICE_CONFIG_TARGET) $(if $(filter true,$(USE_GTK)),config-gtk)

# virglrenderer 同上：由 limbo 在 GTK4 安装完成后显式构建
deps: ndk glib pixman slirp $(SPICE_DEPS_TARGET) $(if $(filter true,$(USE_GTK)),gtk)

_build-qemu: ndk 
	make _qemu
	$(INSTALL_QEMU_LIBS)
	$(INSTALL_LIBS)
	$(RENAME_TUNCTL)
	$(RENAME_PARPROUTED)
	$(COPY_ROMS)
	$(COPY_QEMU_LOCALES)
	$(COPY_KEYMAPS)
	$(COPY_QEMU_VERSION)
	$(COPY_RESOLV_CONF)
	$(GENERATE_BUILD_FEATURES)

qemu: ndk
	make _build-qemu
	make install

ncat: ndk
	cd $(NCAT_BUILD_DIR) && ANDROID_NDK_ROOT="$(NDK_ROOT)" NCAT_OUT_DIR="$(NCAT_OUT_DIR)" bash make_ncat.sh "$(APP_ABI)"

clean-ncat:
	-rm -rf "$(NCAT_BUILD_DIR)/lib" $(NCAT_BUILD_DIR)/openssl-* $(NCAT_BUILD_DIR)/nmap-*.tgz $(NCAT_BUILD_DIR)/nmap-*
	-rm -f $(NCAT_OUT_DIR)/$(APP_ABI_DIR)/libncat.so

# EDK2 客户机固件（详见上方 EDK2 段与 edk2/make_edk2.sh）。
# 与 QEMU/ncat 不同，固件不依赖 NDK，也不需要先 make ndk。
# 【默认不编译】：USE_EDK2 默认 false，`make limbo` / `make fetch` 都不会碰它；
# 单独启用用 `make edk2`（或 export USE_EDK2=true 后走 `make limbo`）。
#
# 这里必须用【执行期】的 $(if ...) 而不是解析期 ifeq：EDK2_ARCHS 在文件下方才按
# BUILD_GUEST 推导，解析到这里时它还没赋值，ifeq 会把它误判为空而永远跳过。
# EDK2_ARCHS 为空（例如只选了 ia64-softmmu 客户机：上游无 IA64 平台）时只打印提示。
EDK2_SKIP_MSG = >> EDK2_ARCHS 为空（BUILD_GUEST=$(BUILD_GUEST)）：没有对应的 EDK2 客户机固件，跳过

fetch-edk2:
	$(if $(EDK2_ARCHS),$(EDK2_ENV) fetch $(EDK2_ARCHS),@echo "$(EDK2_SKIP_MSG)")

edk2:
	$(if $(EDK2_ARCHS),$(EDK2_ENV) build $(EDK2_ARCHS),@echo "$(EDK2_SKIP_MSG)")
	$(GENERATE_BUILD_FEATURES)

# clean 不需要提示：EDK2_ARCHS 为空（ia64）时本来就没有产物可清，展开为空行即空操作
clean-edk2:
	$(if $(EDK2_ARCHS),$(EDK2_ENV) clean $(EDK2_ARCHS))

symbols:
	$(COLLECT_SYMBOLS)

# 单独重新生成 assets/build-features.properties
features:
	$(GENERATE_BUILD_FEATURES)

clean-symbols:
	-rm -rf "$(SYMBOLS_DIR)"

install-common:
	$(CREATE_LIBSDIR)
	$(INSTALL_LIBS)
	$(STRIP_LIBS)
	$(COLLECT_SYMBOLS)

install:
	make install-common
	$(SYNC_LIBS_X86)
	$(SYNC_LIBS_ARM)
	$(SYNC_LIBS_IA64)

limbo:
	make fetch
	make ndk
	make config-deps
	make deps
# virglrenderer 显式排在 config-qemu 之前：QEMU 只有拿到 virglrenderer.pc 才能
# 用 -Dopengl=enabled -Dvirglrenderer=enabled 配出 virtio-gpu-gl-pci。
# config-virgl/virgl 本身也会被 config-deps/deps 条件带上，
# 这里显式列出是为了让依赖顺序一目了然、且 USE_VIRGL 被覆盖时也不会漏。
ifeq ($(USE_VIRGL),true)
	make config-virgl
	make virgl
endif
# ANGLE 渲染后端：运行时动态替换 libepoxy 的 EGL/GLES 入口（见 vm-executor-jni.c），
# 不参与 QEMU 编译，因此排在 virglrenderer 之后独立构建即可。
ifeq ($(USE_ANGLE),true)
	make config-angle
	make angle
endif
# Mesa zink 渲染后端：同样只在运行时替换 EGL/GLES（外加 GALLIUM_DRIVER=zink），
# 与 QEMU/virglrenderer 无编译期依赖。
ifeq ($(USE_VIRGL_ZINK),true)
	make config-mesa
	make mesa
endif
# DXVK Native：vmvga 的 D3D9/D3D11 渲染后端，产物直接落到 jniLibs，
# 与 QEMU/virglrenderer 无编译期依赖，但在 install 之前构建即可。
ifeq ($(DXVK_ENABLED),true)
	make config-dxvk
	make dxvk
endif
# 随包 Vulkan-Loader 与 Turnip ICD 都不参与 QEMU 编译，运行时由 QEMU 按
# 同目录名自动发现（见 vmware_vga_dxvk.c），所以在 install 之前构建即可。
# 缺了它们时 vmvga 会退回系统 loader + 厂商 ICD，3D 直接不可用。
ifeq ($(VULKAN_LOADER_ENABLED),true)
	make config-vulkan-loader
	make vulkan-loader
endif
ifeq ($(USE_TURNIP),true)
	make config-turnip
	make turnip
endif
# PanVK 只服务 Mali 设备；和 Turnip 并列随包，运行时由 QEMU 一起挂给
# Vulkan loader（见 vmware_vga_dxvk.c）。没开 USE_PANVK 时什么都不做。
ifeq ($(PANVK_ENABLED),true)
	make panvk
endif
	make config-qemu
	make qemu
	make bufferiszero-rust
	make ncat
	make install
# 3D 随包件自检。DXVK 开着但 jniLibs 里没有 loader/ICD 时，APK 装到 Adreno
# 机器上会静默退回系统 loader（厂商驱动多为 1.1/1.2）→ DXVK 拒绝初始化 →
# vmvga 黑屏，而构建阶段一句提示都没有。这里把它变成显式告警。
ifeq ($(DXVK_ENABLED),true)
	@libs="$(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)"; \
	miss=""; \
	[ -f "$$libs/libvulkan_limbo.so" ] || miss="$$miss libvulkan_limbo.so"; \
	[ -f "$$libs/libvulkan_turnip.so" ] || miss="$$miss libvulkan_turnip.so"; \
	if [ -n "$$miss" ]; then \
		echo "WARNING: 3D 随包件缺失:$$miss"; \
		echo "         vmvga 会退回系统 loader + 厂商 ICD；厂商 Vulkan 只有 1.1/1.2 时"; \
		echo "         DXVK 初始化失败，Win7 装 VMware Tools 后黑屏。"; \
		[ "$(USE_TURNIP)" = "true" ] || echo "         本次 USE_TURNIP=$(USE_TURNIP)，没有编 Turnip。"; \
	else \
		echo ">> 3D 随包件齐全（libvulkan_limbo.so + libvulkan_turnip.so）"; \
		if [ -f "$$libs/libvulkan_panvk.so" ]; then \
			echo ">> 另含 PanVK（Mali）: libvulkan_panvk.so"; \
		elif [ "$(USE_PANVK)" = "true" ]; then \
			echo "WARNING: USE_PANVK=true 但 jniLibs 里没有 libvulkan_panvk.so（Mali 设备仍会黑屏）"; \
		fi; \
	fi
endif
# EDK2 客户机固件：与 BUILD_HOST 无关，只为当前 BUILD_GUEST 对应的客户机架构
# 构建一份 UEFI 固件并部署到 assets/roms/。【默认不编译】：USE_EDK2 在
# android-limbo-config.mak 里默认为 false，需要时 export USE_EDK2=true。
ifeq ($(USE_EDK2),true)
	make edk2
endif

# ---------------------------------------------------------------------------
# 源码获取（把 build workflow 里的“下载代码”收进 Makefile）
# 幂等：目标目录已就绪则跳过。qemu 统一使用 SlugAir928437/QEMU：
# 官方 QEMU v11.0.0 + Limbo 全部补丁 + IA-64 模拟【已经包含】的源码仓库。
# x86/arm/ia64 所有客户机都从这棵树构建，构建时只做一次浅克隆。
# gtk4android 亦由此处克隆（不再以 git submodule 形式存在于仓库）。
# ---------------------------------------------------------------------------
# 可用环境变量覆盖（CI 手动触发时传入自定义 QEMU 仓库/分支）
QEMU_OFFICIAL_URL      ?= https://github.com/SlugAir928437/QEMU.git
QEMU_OFFICIAL_BRANCH   ?= main
# GTK/SPICE 的 Android gl=on 适配（GtkGLArea + 无 GBM 的 spice GL 扫描输出）。
# 官方 QEMU 树克隆后按需应用；补丁已合入源码树时 --check 失败即跳过。
QEMU_GL_PATCH       := $(LIMBO_JNI_ROOT)/patches/qemu-v11.0.0-gtk-spice-gl.patch

# AGL 显示后端（Android Surface + EGL）必须先有 opengl：它直接用 epoxy/EGL 的
# 上下文，而 epoxy 由 gtk4android 前缀提供、virglrenderer 也依赖它。关掉
# USE_VIRGL / USE_GTK 的最小构建里没有 epoxy，此时硬开 AGL 会被 meson 直接
# 挡住（"AGL display backend requires epoxy/EGL (opengl)"），所以让它跟随
# USE_VIRGL：默认（true）行为不变，最小构建自动关闭。需要强制时可覆盖
# USE_AGL=true。
USE_AGL             ?= $(USE_VIRGL)
AGL_MESON_FLAGS     := $(if $(filter true,$(USE_AGL)),-Dagl=enabled,-Dagl=disabled)

# 是否构建并启用 gzvm / gunyah 加速器（默认开启；可通过 export BUILD_ACCEL 覆盖）
# 映射成 config-qemu 里传给 ./configure 的 -Dgunyah/-Dgzvm meson 特性。
ifeq ($(BUILD_ACCEL), none)
ACCEL_MESON_FLAGS    :=
else ifeq ($(BUILD_ACCEL), gunyah)
ACCEL_MESON_FLAGS    := -Dgunyah=enabled -Dgzvm=disabled
else ifeq ($(BUILD_ACCEL), gzvm)
ACCEL_MESON_FLAGS    := -Dgunyah=disabled -Dgzvm=enabled
else
ACCEL_MESON_FLAGS    := -Dgunyah=enabled -Dgzvm=enabled
endif
# virglrenderer (host side of QEMU's virtio-gpu-gl-pci / CONFIG_VIRGL).
# Override the tag with e.g. export VIRGL_TAG=1.3.1 to follow upstream.
VIRGL_TAG           ?= 1.3.0
VIRGL_URL           := https://gitlab.freedesktop.org/virgl/virglrenderer.git
# Android 上 virglrenderer 必须带 EGL winsys：它没有 gbm/libdrm，上游 meson 的
# 通用分支（have_egl = gbm_dep.found() and ...）会静默把 EGL 关掉、
# vrend_winsys_egl.c 不进编译，于是 vrend_winsys_init_external() 直接报
# "EGL is not supported on this platform"，virtio-gpu-gl-pci 无法渲染。
# 该补丁把 Android 并入 Windows/macOS 那条 have_egl = true 分支（QEMU 通过
# get_egl_display 回调把自己的 EGLDisplay 交给它，不需要 gbm/render node）。
#
# 补丁同时带 venus 的 Android 适配（SDL2 参考补丁的同一套做法）：厂商 Vulkan
# 驱动不导出 dma-buf，host blob 改用 AHardwareBuffer 分配/导入再以 dma-buf fd
# 交给客户机，并把 dma_buf / drm_format_modifier 扩展以线性布局的方式对客户机
# 伪装。这部分由 ANDROID_VENUS 环境变量开启（vm-executor-jni.c 在 qemu_init()
# 之前设置），否则保持上游行为。
VIRGL_PATCH         := $(LIMBO_JNI_ROOT)/patches/virglrenderer-android-egl.patch
# libepoxy（QEMU 的 CONFIG_OPENGL 与 virglrenderer 的 vrend 都用它做 EGL/GL
# 入口分发）默认按编译期写死的 "libEGL.so"/"libGLESv2.so" dlopen。
#   * epoxy-android-angle-backend.patch：在 __ANDROID__ 分支把库名改成可写变量并
#     导出 epoxy_set_library_path()，运行时把 EGL/GLES 换成 ANGLE 的
#     libEGL_angle.so / libGLESv2_angle.so（做法抄自 termux-packages 的
#     virglrenderer-android 0003-use-angle.patch）；
#   * epoxy-android-library-names.patch：在其基础上再导出
#     epoxy_set_library_names()，可指定任意库名（zink 用 libEGL_zink.so 等）。
# 调用方见 limbo/vm-executor-jni.c 的
# Java_com_freshingair_limbo_jni_VMExecutor_nativeSetVirglRenderBackend。
# epoxy 是 gtk4android 的 meson wrap，源码在 config-gtk 的 meson setup 才
# 下载，所以补丁也在那之后应用（见 PATCH_EPOXY）。
EPOXY_ANGLE_PATCH   := $(LIMBO_JNI_ROOT)/patches/epoxy-android-angle-backend.patch
EPOXY_NAMES_PATCH   := $(LIMBO_JNI_ROOT)/patches/epoxy-android-library-names.patch
GTK4_URL            := https://github.com/SlugAir928437/gtk4android.git
GTK4_BRANCH         := master
GLIB_URL            := https://gitlab.gnome.org/GNOME/glib.git
GLIB_COMMIT         := ed3abf0b5221d613a333ed5b118b2f2acc66acd3
LIBFFI_TGZ          := https://github.com/libffi/libffi/releases/download/v3.5.2/libffi-3.5.2.tar.gz
PIXMAN_TGZ          := https://www.cairographics.org/releases/pixman-0.43.4.tar.gz
PIXMAN_TGZ_ALT      := https://github.com/mesonbuild/wrapdb/releases/download/pixman_0.43.4-1/pixman-0.43.4.tar.gz
# SDL 官方发布已迁移到 GitHub Releases；www.libsdl.org 的直链偶发截断，
# 会导致 gzip: unexpected end of file → tar 失败。GitHub 作为主源，官网作备用。
SDL2_VERSION        := 2.0.8
SDL2_TGZ            := https://github.com/libsdl-org/SDL/releases/download/release-$(SDL2_VERSION)/SDL2-$(SDL2_VERSION).tar.gz
SDL2_TGZ_ALT        := https://www.libsdl.org/release/SDL2-$(SDL2_VERSION).tar.gz
SLIRP_URL            := https://gitlab.freedesktop.org/slirp/libslirp.git
# revision pinned in qemu/subprojects/slirp.wrap (libslirp 4.7.0)
SLIRP_COMMIT         := 26be815b86e8d49add8c9a8b320239b9594ff03d
# spice stack tarballs (config-spice deps: spice-server vendors spice-common)
OPENSSL_TGZ          := https://www.openssl.org/source/openssl-3.0.16.tar.gz
LIBJPEG_TGZ          := https://github.com/libjpeg-turbo/libjpeg-turbo/releases/download/3.0.4/libjpeg-turbo-3.0.4.tar.gz
SPICE_PROTO_TGZ      := https://www.spice-space.org/download/releases/spice-protocol-0.14.5.tar.xz
SPICE_TGZ            := https://www.spice-space.org/download/releases/spice-0.16.0.tar.bz2
# 0.16.0 is required for -spice gl=on with a TCP port: it is the first release
# with the video-stream based GL scanout path (SPICE_DISPLAY_CAP_MULTI_CODEC)
# that lets remote clients receive the GL frames.  Older 0.15.x only supports
# local (unix socket) GL scanout.
SPICE_VERSION        := 0.16.0

# 所有客户机（x86/arm/ia64）共用同一棵 QEMU 源码树，gzvm / gunyah 加速器与
# Android EGL 初始化均可用。

# VirtIO GPU GL (virtio-gpu-gl-pci): hw/display/meson.build only builds
# virtio-gpu-pci-gl.c when meson found both virglrenderer and epoxy/EGL, so
# QEMU must be configured with -Dopengl=enabled -Dvirglrenderer=enabled.
#  - the flags are only passed when the checked out QEMU tree really declares
#    those meson options, otherwise ./configure would abort with "Unknown option";
#  - recursive '=' on purpose: the tree check runs when the config-qemu recipe
#    is expanded, i.e. after fetch-qemu has downloaded the source tree.
#  - the option names are matched without the "option('...')" punctuation: a
#    bare '(' inside a $(shell ...) argument unbalances make's paren matching
#    and aborts with "unterminated call to function 'if'".
VIRGL_MESON_FLAGS = $(if $(filter true,$(USE_VIRGL)),$(shell if grep -q virglrenderer "$(LIMBO_JNI_ROOT)/qemu/meson_options.txt" 2>/dev/null && grep -q opengl "$(LIMBO_JNI_ROOT)/qemu/meson_options.txt" 2>/dev/null; then echo -Dopengl=enabled -Dvirglrenderer=enabled; fi))

# ---------------------------------------------------------------------------
# EDK2（TianoCore）客户机 UEFI 固件
# Tag 固定在 edk2-stable202508
# 不构建 IA64：ia64-softmmu 客户机的 EDK2_ARCHS 为空，edk2 目标整体跳过。
# 默认【不编译 EDK2】，启用后只构建当前 BUILD_GUEST 对应的那一个架构。
# 需要一次构建全部时用 EDK2_ARCHS="IA32 X64 ARM AARCH64"。
# ---------------------------------------------------------------------------
EDK2_DIR          := $(LIMBO_JNI_ROOT)/edk2
EDK2_SCRIPT       := $(EDK2_DIR)/make_edk2.sh
EDK2_FIRMWARE_DIR := $(LIMBO_APP_LIBS)/assets/roms
EDK2_GIT_URL      ?= https://github.com/tianocore/edk2.git
EDK2_TAG          ?= edk2-stable202508
# edk2 工具链标签。默认 GCCNOLTO（非 LTO）：GCC5/GCC 带 -flto，在很新的 binutils
# （例如 Ubuntu 26.04 的 2.46）下链接超大 LTO 归档会失败
# （ld.bfd: .../OpensslLibCrypto.lib: ELF section name out of range），
# GCCNOLTO 不产生 .gnu.lto_* 节，可稳定构建。需要 LTO 时可 export EDK2_TOOLCHAIN=GCC5。
EDK2_TOOLCHAIN    ?= GCCNOLTO

# BUILD_GUEST 可以是逗号分隔的多客户机列表（见 make all 的 EXPORT_GUEST_ALL，例如
# x86_64-softmmu,aarch64-softmmu,ia64-softmmu），也可能是单个；先拆成空格分隔，
# 再逐项映射到 EDK2 架构。ia64-softmmu 不映射：上游没有可构建的 IA64 平台。
EDK2_COMMA := ,
EDK2_EMPTY :=
EDK2_SPACE := $(EDK2_EMPTY) $(EDK2_EMPTY)
EDK2_GUESTS := $(subst $(EDK2_COMMA),$(EDK2_SPACE),$(strip $(BUILD_GUEST)))

ifeq ($(strip $(EDK2_GUESTS)),)
# 未指定 BUILD_GUEST：默认构建全部四个架构
EDK2_ARCHS_DERIVED := IA32 X64 ARM AARCH64
else
EDK2_ARCHS_DERIVED := $(strip $(if $(filter x86_64-softmmu,$(EDK2_GUESTS)),X64) \
	$(if $(filter i386-softmmu,$(EDK2_GUESTS)),IA32) \
	$(if $(filter arm-softmmu,$(EDK2_GUESTS)),ARM) \
	$(if $(filter aarch64-softmmu,$(EDK2_GUESTS)),AARCH64))
endif

# 可用命令行/环境覆盖（export EDK2_ARCHS="IA32 X64 ARM AARCH64"）；派生结果为空
# （只选了 ia64 客户机）时 edk2 / fetch-edk2 会跳过。
ifndef EDK2_ARCHS
EDK2_ARCHS := $(EDK2_ARCHS_DERIVED)
endif

EDK2_ENV = EDK2_FIRMWARE_DIR="$(EDK2_FIRMWARE_DIR)" EDK2_GIT_URL="$(EDK2_GIT_URL)" \
	EDK2_TAG="$(EDK2_TAG)" EDK2_TOOLCHAIN="$(EDK2_TOOLCHAIN)" \
	BUILD_THREADS="$(BUILD_THREADS)" bash "$(EDK2_SCRIPT)"

fetch: fetch-glib fetch-libffi fetch-pixman $(if $(filter true,$(USE_SDL)),fetch-sdl2) fetch-slirp $(SPICE_FETCH_TARGETS) $(if $(filter true,$(USE_GTK)),fetch-gtk4android) fetch-virgl fetch-qemu $(if $(filter true,$(DXVK_ENABLED)),fetch-dxvk) $(if $(filter true,$(PANVK_ENABLED)),fetch-panvk) $(if $(filter true,$(USE_EDK2)),fetch-edk2) $(if $(filter true,$(USE_ANGLE)),fetch-angle) $(if $(filter true,$(USE_VIRGL_ZINK)),fetch-mesa)

fetch-virgl:
	@if [ "$(USE_VIRGL)" != "true" ]; then \
		echo ">> USE_VIRGL=$(USE_VIRGL)，跳过 virglrenderer"; \
	elif [ ! -f "$(LIMBO_JNI_ROOT)/virglrenderer/meson.build" ]; then \
		echo ">> GET virglrenderer $(VIRGL_TAG)"; \
		rm -rf "$(LIMBO_JNI_ROOT)/virglrenderer"; \
		git clone --depth 1 --branch $(VIRGL_TAG) --single-branch $(VIRGL_URL) "$(LIMBO_JNI_ROOT)/virglrenderer"; \
	else \
		echo ">> virglrenderer 已存在，跳过"; \
	fi
	@if [ "$(USE_VIRGL)" = "true" ] && [ -f "$(LIMBO_JNI_ROOT)/virglrenderer/meson.build" ] && \
	    git -C "$(LIMBO_JNI_ROOT)/virglrenderer" apply --check "$(VIRGL_PATCH)" 2>/dev/null; then \
		echo ">> 应用 virglrenderer Android EGL 补丁"; \
		git -C "$(LIMBO_JNI_ROOT)/virglrenderer" apply "$(VIRGL_PATCH)"; \
	fi

fetch-slirp:
	@if [ ! -d "$(LIMBO_JNI_ROOT)/slirp/.git" ] || [ ! -f "$(LIMBO_JNI_ROOT)/slirp/meson.build" ]; then \
		echo ">> GET libslirp @ $(SLIRP_COMMIT)"; \
		rm -rf "$(LIMBO_JNI_ROOT)/slirp"; \
		git clone $(SLIRP_URL) "$(LIMBO_JNI_ROOT)/slirp" && \
		git -C "$(LIMBO_JNI_ROOT)/slirp" checkout "$(SLIRP_COMMIT)" && \
		git -C "$(LIMBO_JNI_ROOT)/slirp" apply "$(LIMBO_JNI_ROOT)/patches/libslirp-cross-build.patch"; \
	else \
		echo ">> libslirp 已存在，跳过"; \
	fi

fetch-openssl:
	@if [ ! -f "$(LIMBO_JNI_ROOT)/openssl/Configure" ]; then \
		echo ">> GET openssl 3.0.16"; \
		rm -f /tmp/openssl-3.0.16.tar.gz; \
		wget --quiet --timeout=60 $(OPENSSL_TGZ) -O /tmp/openssl-3.0.16.tar.gz; \
		rm -rf /tmp/openssl-3.0.16; \
		tar -xzf /tmp/openssl-3.0.16.tar.gz -C /tmp && \
		mv -f /tmp/openssl-3.0.16 "$(LIMBO_JNI_ROOT)/openssl"; \
	else \
		echo ">> openssl 已存在，跳过"; \
	fi

fetch-libjpeg:
	@if [ ! -f "$(LIMBO_JNI_ROOT)/libjpeg/CMakeLists.txt" ]; then \
		echo ">> GET libjpeg-turbo 3.0.4"; \
		rm -f /tmp/libjpeg-turbo-3.0.4.tar.gz; \
		wget --quiet --timeout=60 $(LIBJPEG_TGZ) -O /tmp/libjpeg-turbo-3.0.4.tar.gz; \
		rm -rf /tmp/libjpeg-turbo-3.0.4; \
		tar -xzf /tmp/libjpeg-turbo-3.0.4.tar.gz -C /tmp && \
		mv -f /tmp/libjpeg-turbo-3.0.4 "$(LIMBO_JNI_ROOT)/libjpeg"; \
	else \
		echo ">> libjpeg 已存在，跳过"; \
	fi

fetch-spice-protocol:
	@if [ ! -f "$(LIMBO_JNI_ROOT)/spice-protocol/meson.build" ]; then \
		echo ">> GET spice-protocol 0.14.5"; \
		rm -f /tmp/spice-protocol-0.14.5.tar.xz; \
		wget --quiet --timeout=60 $(SPICE_PROTO_TGZ) -O /tmp/spice-protocol-0.14.5.tar.xz; \
		rm -rf /tmp/spice-protocol-0.14.5; \
		tar -xJf /tmp/spice-protocol-0.14.5.tar.xz -C /tmp && \
		mv -f /tmp/spice-protocol-0.14.5 "$(LIMBO_JNI_ROOT)/spice-protocol"; \
	else \
		echo ">> spice-protocol 已存在，跳过"; \
	fi

fetch-spice:
	@if [ ! -f "$(LIMBO_JNI_ROOT)/spice/meson.build" ] || \
	    [ "`cat $(LIMBO_JNI_ROOT)/spice/.tarball-version 2>/dev/null`" != "$(SPICE_VERSION)" ]; then \
		echo ">> GET spice-server $(SPICE_VERSION)"; \
		rm -f /tmp/spice-$(SPICE_VERSION).tar.bz2; \
		wget --quiet --timeout=60 $(SPICE_TGZ) -O /tmp/spice-$(SPICE_VERSION).tar.bz2; \
		rm -rf /tmp/spice-$(SPICE_VERSION) "$(LIMBO_JNI_ROOT)/spice"; \
		tar -xjf /tmp/spice-$(SPICE_VERSION).tar.bz2 -C /tmp && \
		mv -f /tmp/spice-$(SPICE_VERSION) "$(LIMBO_JNI_ROOT)/spice"; \
		cd $(LIMBO_JNI_ROOT)/spice && test -f .tarball-version || echo "$(SPICE_VERSION)" > .tarball-version; \
		echo ">> Applying spice-android.patch"; \
		patch -p1 -d $(LIMBO_JNI_ROOT)/spice < $(LIMBO_JNI_ROOT)/patches/spice-android.patch; \
	else \
		echo ">> spice 已存在，跳过"; \
	fi

fetch-glib:
	@if [ ! -d "$(LIMBO_JNI_ROOT)/glib/.git" ] || [ ! -f "$(LIMBO_JNI_ROOT)/glib/meson.build" ]; then \
		echo ">> GET glib @ $(GLIB_COMMIT)"; \
		rm -rf "$(LIMBO_JNI_ROOT)/glib"; \
		git init "$(LIMBO_JNI_ROOT)/glib" && \
		git -C "$(LIMBO_JNI_ROOT)/glib" remote add origin $(GLIB_URL) && \
		git -C "$(LIMBO_JNI_ROOT)/glib" fetch --depth 1 origin $(GLIB_COMMIT) && \
		git -C "$(LIMBO_JNI_ROOT)/glib" checkout FETCH_HEAD && \
		git -C "$(LIMBO_JNI_ROOT)/glib" apply "$(LIMBO_JNI_ROOT)/patches/glib-2.89.3-android.patch"; \
	else \
		echo ">> glib 已存在，跳过"; \
	fi

fetch-libffi:
	@if [ ! -f "$(LIMBO_JNI_ROOT)/libffi/configure.ac" ]; then \
		echo ">> GET libffi 3.5.2"; \
		rm -f /tmp/libffi-3.5.2.tar.gz; \
		wget --quiet --timeout=60 $(LIBFFI_TGZ) -O /tmp/libffi-3.5.2.tar.gz || \
			wget --quiet --timeout=60 $(LIBFFI_TGZ) -O /tmp/libffi-3.5.2.tar.gz; \
		rm -rf /tmp/libffi-3.5.2; \
		tar -xzf /tmp/libffi-3.5.2.tar.gz -C /tmp && \
		mv -f /tmp/libffi-3.5.2 "$(LIMBO_JNI_ROOT)/libffi"; \
	else \
		echo ">> libffi 已存在，跳过"; \
	fi

fetch-pixman:
	@if [ ! -f "$(LIMBO_JNI_ROOT)/pixman/meson.build" ]; then \
		echo ">> GET pixman 0.43.4"; \
		rm -f /tmp/pixman-0.43.4.tar.gz; \
		wget --quiet --timeout=60 $(PIXMAN_TGZ) -O /tmp/pixman-0.43.4.tar.gz || \
			wget --quiet --timeout=60 $(PIXMAN_TGZ_ALT) -O /tmp/pixman-0.43.4.tar.gz; \
		rm -rf /tmp/pixman-0.43.4; \
		tar -xzf /tmp/pixman-0.43.4.tar.gz -C /tmp && \
		mv -f /tmp/pixman-0.43.4 "$(LIMBO_JNI_ROOT)/pixman"; \
	else \
		echo ">> pixman 已存在，跳过"; \
	fi

fetch-sdl2:
	@if [ ! -f "$(LIMBO_JNI_ROOT)/SDL2/configure" ]; then \
		echo ">> GET SDL2 $(SDL2_VERSION)"; \
		rm -rf /tmp/SDL2-$(SDL2_VERSION) "$(LIMBO_JNI_ROOT)/SDL2"; \
		ok=0; \
		for url in $(SDL2_TGZ) $(SDL2_TGZ_ALT); do \
			for try in 1 2 3; do \
				rm -f /tmp/SDL2-$(SDL2_VERSION).tar.gz; \
				echo ">> SDL2 下载 $$url (第 $$try 次)"; \
				if wget --quiet --tries=1 --timeout=60 -O /tmp/SDL2-$(SDL2_VERSION).tar.gz "$$url" && \
				   gzip -t /tmp/SDL2-$(SDL2_VERSION).tar.gz 2>/dev/null; then \
					ok=1; break 2; \
				fi; \
				echo ">> SDL2 下载失败或文件不完整（gzip 校验未通过），重试"; \
				sleep 3; \
			done; \
		done; \
		if [ $$ok -ne 1 ]; then \
			echo "ERROR: SDL2 $(SDL2_VERSION) 下载失败或压缩包损坏"; \
			rm -f /tmp/SDL2-$(SDL2_VERSION).tar.gz; \
			exit 1; \
		fi; \
		tar -xzf /tmp/SDL2-$(SDL2_VERSION).tar.gz -C /tmp && \
		mv -f /tmp/SDL2-$(SDL2_VERSION) "$(LIMBO_JNI_ROOT)/SDL2" && \
		( cd "$(LIMBO_JNI_ROOT)/SDL2" && patch -p1 < "$(LIMBO_JNI_ROOT)/patches/sdl2-$(SDL2_VERSION)-android.patch" ) && \
		( cd "$(LIMBO_JNI_ROOT)/SDL2" && patch -p1 < "$(LIMBO_JNI_ROOT)/patches/sdl2-$(SDL2_VERSION)-android-silent-capture.patch" ); \
	else \
		echo ">> SDL2 已存在，跳过"; \
	fi

fetch-qemu:
	@echo ">> fetch-qemu: BUILD_GUEST='$(BUILD_GUEST)' 源码=$(QEMU_OFFICIAL_URL) ($(QEMU_OFFICIAL_BRANCH))"
	@if [ ! -d "$(LIMBO_JNI_ROOT)/qemu/.git" ]; then \
		echo ">> 克隆已打补丁的 QEMU 源码（官方 v11.0.0 + Limbo 全部补丁 + IA-64 模拟）"; \
		rm -rf "$(LIMBO_JNI_ROOT)/qemu"; \
		git clone --depth 1 --branch $(QEMU_OFFICIAL_BRANCH) --single-branch $(QEMU_OFFICIAL_URL) "$(LIMBO_JNI_ROOT)/qemu"; \
	else \
		echo ">> 已打补丁的 QEMU 源码已存在，跳过"; \
	fi; \
	if git -C "$(LIMBO_JNI_ROOT)/qemu" apply --check "$(QEMU_GL_PATCH)" 2>/dev/null; then \
		echo ">> qemu: 应用 GTK/SPICE gl=on 补丁"; \
		git -C "$(LIMBO_JNI_ROOT)/qemu" apply "$(QEMU_GL_PATCH)"; \
	else \
		echo ">> qemu: GTK/SPICE gl=on 补丁已合入，跳过"; \
	fi; \
	echo ">> qemu 就绪（补丁已包含在源码里）"

# ---------------------------------------------------------------------------
# DXVK Native（vmvga 的 D3D9/D3D11 渲染后端）—— 支持一次构建多个版本
#   * 源码：doitsujin/dxvk（native 构建，含 Vulkan-Headers / SPIRV-Headers /
#     libdisplay-info 子模块）。每个版本一棵独立源码树：
#         $(LIMBO_JNI_ROOT)/dxvk/<version>
#     构建目录 <src>/build-<abi>，版本之间互不干扰。
#   * 只编译 SDL2 WSI：这些 SDL 符号由 QEMU 的 vmvga shim 在运行时提供，编译期
#     只需要 SDL2 头文件，所以生成一个只带 Cflags 的 sdl2.pc，避免交叉链接宿主
#     的 SDL2。
#   * APK 只能打包 lib*.so：config-dxvk 会把 meson.build 里的 so 版本后缀清空，
#     让 SONAME / DT_NEEDED 都是 libdxvk_*.so，避免带 .so.0 的文件无法进 APK。
#   * 多版本产物按版本号后缀命名（3.0.1 -> libdxvk_d3d9_301.so），由 vmvga
#     的 dxvk-version 属性在运行时挑选：
#         -device vmvga,dxvk-version=3.0.1
#     DXVK_DEFAULT_VERSION 的产物会再拷一份成不带后缀的 libdxvk_d3d9.so，
#     作为没指定版本（或指定了 APK 里没有的版本）时的默认构建。
#   * 2.7.1 是默认构建；3.0.1 同时构建一份供设置里切换。DXVK 3.0 改了
#     dxvk_device_info.cpp 的上下文，config-dxvk 会按版本挑
#     dxvk-3.0.1-*.patch；以后再加 3.x 版本时先确认这些补丁还打得上去。
# 开关：USE_DXVK（默认 true）；USE_SDL=false 或 IA64 客户机时自动关闭。
# 用法：
#   make dxvk                                  # 构建 DXVK_VERSIONS 里的全部版本
#   make dxvk DXVK_VERSIONS="2.7.1 3.0.1"    # 多版本（第一个是默认构建）
# ---------------------------------------------------------------------------
DXVK_URL      ?= https://github.com/doitsujin/dxvk.git
# 要构建的版本列表（不带 v 前缀），第一个是默认构建。
DXVK_VERSIONS        ?= 2.7.1 3.0.1
DXVK_DEFAULT_VERSION ?= $(firstword $(DXVK_VERSIONS))
# vmvga 从不 Present D3D9 的隐式 swapchain；Android Vulkan 驱动（如 Mali）
# 没有 VK_EXT_headless_surface，若照常创建会直接导致 D3D9 设备创建失败。
# 补丁让 D3D9 在 DXVK_HEADLESS_SWAPCHAIN=1 时跳过隐式 swapchain。
DXVK_SWAPCHAIN_PATCH := $(LIMBO_JNI_ROOT)/patches/dxvk-headless-swapchain.patch
# DXVK 自己按名字 dlopen libvulkan.so，Android 的系统 loader 只解析 vendor ICD，
# 要换成 Turnip 一类实现，只能让它按 DXVK_VULKAN_LIBRARY 的路径加载。
DXVK_VULKAN_LIBRARY_PATCH := $(LIMBO_JNI_ROOT)/patches/dxvk-vulkan-loader-override.patch
# 没有 WSI 的 ICD（Turnip android 形态）不导出 VK_KHR_swapchain，放宽这条硬性要求。
DXVK_SWAPCHAIN_EXT_PATCH := $(LIMBO_JNI_ROOT)/patches/dxvk-headless-swapchain-extension.patch
DXVK_DRAW_PARAMETERS_PATCH := $(LIMBO_JNI_ROOT)/patches/dxvk-optional-shader-draw-parameters.patch
# DXVK 3.0 起 dxvk_device_info.cpp 里这两处的上下文变了，用 3.x 版本。
DXVK_3X_SWAPCHAIN_EXT_PATCH := $(LIMBO_JNI_ROOT)/patches/dxvk-3.0.1-headless-swapchain-extension.patch
DXVK_3X_DRAW_PARAMETERS_PATCH := $(LIMBO_JNI_ROOT)/patches/dxvk-3.0.1-optional-shader-draw-parameters.patch
DXVK_PATCHES := $(DXVK_SWAPCHAIN_PATCH) $(DXVK_SWAPCHAIN_EXT_PATCH) $(DXVK_VULKAN_LIBRARY_PATCH) $(DXVK_DRAW_PARAMETERS_PATCH)
DXVK_3X_PATCHES := $(DXVK_SWAPCHAIN_PATCH) $(DXVK_3X_SWAPCHAIN_EXT_PATCH) $(DXVK_VULKAN_LIBRARY_PATCH) $(DXVK_3X_DRAW_PARAMETERS_PATCH)
# Windows 上 clone 出来的源码是 CRLF，补丁本身是 LF，严格匹配会被判成
# “不适用”并静默跳过（结果就是补丁没进构建却没有任何报错）。因此统一用
# --ignore-whitespace 应用，并用反向 --check 区分“已应用”和“真打不上”。
DXVK_SRC_ROOT  := $(LIMBO_JNI_ROOT)/dxvk
DXVK_PC_DIR    := $(DXVK_SRC_ROOT)/android-pc
DXVK_PC_MESON  := $(if $(filter arm64-v8a,$(APP_ABI)),aarch64,$(if $(filter armeabi-v7a,$(APP_ABI)),arm,$(if $(filter x86,$(APP_ABI)),x86,x86_64)))
DXVK_TRIPLE    := $(TARGET_PREFIX)$(NDK_PLATFORM_API)
DXVK_OUT_DIR   := $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)

fetch-dxvk:
	@if [ "$(DXVK_ENABLED)" != "true" ]; then \
		echo ">> USE_DXVK=$(USE_DXVK) USE_SDL=$(USE_SDL)：跳过 DXVK"; \
		exit 0; \
	fi; \
	for v in $(DXVK_VERSIONS); do \
		src="$(DXVK_SRC_ROOT)/$$v"; \
		if [ -f "$$src/meson.build" ]; then \
			echo ">> dxvk $$v 已存在，更新子模块"; \
			git -C "$$src" submodule update --init --recursive --depth 1 || exit 1; \
		else \
			echo ">> GET dxvk v$$v"; \
			rm -rf "$$src"; \
			git clone --depth 1 --branch "v$$v" --single-branch \
				--recurse-submodules --shallow-submodules \
				"$(DXVK_URL)" "$$src" || exit 1; \
		fi; \
		if ! grep -q 'native_sdl2' "$$src/meson_options.txt" 2>/dev/null; then \
			echo ">> dxvk $$v：该版本没有 native（SDL2 WSI）构建选项，config 阶段会跳过" >&2; \
		fi; \
	done

config-dxvk:
	@if [ "$(DXVK_ENABLED)" != "true" ]; then \
		echo ">> USE_DXVK=$(USE_DXVK) USE_SDL=$(USE_SDL)：跳过 DXVK 配置"; exit 0; \
	fi; \
	mkdir -p "$(DXVK_PC_DIR)"; \
	printf '%s\n' \
		'prefix=$(LIMBO_JNI_ROOT)/SDL2' \
		'includedir=$${prefix}/include' \
		'' \
		'Name: sdl2' \
		'Description: SDL2 headers for DXVK native WSI (symbols resolved at runtime)' \
		'Version: 2.30.0' \
		'Cflags: -I$${includedir}' \
		'Libs:' > "$(DXVK_PC_DIR)/sdl2.pc"; \
	for v in $(DXVK_VERSIONS); do \
		src="$(DXVK_SRC_ROOT)/$$v"; \
		build="$$src/build-$(APP_ABI)"; \
		cross="$$src/android-$(APP_ABI).ini"; \
		if [ ! -f "$$src/meson.build" ]; then \
			echo ">> dxvk $$v：源码缺失（先 make fetch-dxvk），跳过"; \
			continue; \
		fi; \
		if ! grep -q 'native_sdl2' "$$src/meson_options.txt" 2>/dev/null; then \
			echo ">> dxvk $$v：上游没有 native 构建选项，跳过（需要移植 dxvk-native）" >&2; \
			continue; \
		fi; \
		printf '%s\n' \
			'[binaries]' \
			"c = '$(TOOLCHAIN_CLANG_PREFIX)/clang'" \
			"cpp = '$(TOOLCHAIN_CLANG_PREFIX)/clang++'" \
			"ar = '$(TOOLCHAIN_CLANG_PREFIX)/llvm-ar'" \
			"strip = '$(TOOLCHAIN_CLANG_PREFIX)/llvm-strip'" \
			"ranlib = '$(TOOLCHAIN_CLANG_PREFIX)/llvm-ranlib'" \
			"pkgconfig = 'pkg-config'" \
			'' \
			'[host_machine]' \
			"system = 'linux'" \
			"cpu_family = '$(DXVK_PC_MESON)'" \
			"cpu = '$(DXVK_PC_MESON)'" \
			"endian = 'little'" \
			'' \
			'[properties]' \
			'needs_exe_wrapper = true' \
			'' \
			'[built-in options]' \
			"c_args = ['--target=$(DXVK_TRIPLE)']" \
			"cpp_args = ['--target=$(DXVK_TRIPLE)']" \
			"c_link_args = ['--target=$(DXVK_TRIPLE)', '-static-libstdc++']" \
			"cpp_link_args = ['--target=$(DXVK_TRIPLE)', '-static-libstdc++']" \
			> "$$cross"; \
		sed -i "s|^  dxvk_so_version = {'version': .*}|  dxvk_so_version = {}|" \
			"$$src/meson.build"; \
		patches="$(DXVK_PATCHES)"; \
		case "$$v" in 3.*) patches="$(DXVK_3X_PATCHES)" ;; esac; \
		for p in $$patches; do \
			name=$$(basename "$$p" .patch); \
			if git -C "$$src" apply --check --ignore-whitespace "$$p" 2>/dev/null; then \
				echo ">> dxvk $$v：应用补丁 $$name"; \
				git -C "$$src" apply --ignore-whitespace "$$p" || exit 1; \
			elif git -C "$$src" apply --check -R --ignore-whitespace "$$p" 2>/dev/null; then \
				echo ">> dxvk $$v：补丁 $$name 已应用，跳过"; \
			else \
				echo ">> dxvk $$v：警告：补丁 $$name 打不上（版本差异或源码已改），继续构建" >&2; \
			fi; \
		done; \
		reconfigure=; [ -d "$$build" ] && reconfigure=--reconfigure; \
		PKG_CONFIG_LIBDIR="$(DXVK_PC_DIR)" PKG_CONFIG_PATH="$(DXVK_PC_DIR)" \
			meson setup $$reconfigure "$$build" "$$src" \
			--cross-file "$$cross" --buildtype release \
			-Dnative_sdl2=enabled -Dnative_sdl3=disabled -Dnative_glfw=disabled \
			-Denable_d3d8=false || exit 1; \
	done

dxvk:
	@if [ "$(DXVK_ENABLED)" != "true" ]; then \
		echo ">> USE_DXVK=$(USE_DXVK) USE_SDL=$(USE_SDL)：跳过 DXVK 构建"; exit 0; \
	fi; \
	mkdir -p "$(DXVK_OUT_DIR)"; \
	for v in $(DXVK_VERSIONS); do \
		src="$(DXVK_SRC_ROOT)/$$v"; \
		build="$$src/build-$(APP_ABI)"; \
		if [ ! -d "$$build" ]; then \
			echo ">> dxvk $$v：未配置（config 阶段被跳过？），跳过构建"; \
			continue; \
		fi; \
		suffix=$$(echo "$$v" | tr -d '.'); \
		echo ">> dxvk $$v -> libdxvk_<lib>_$$suffix.so"; \
		ninja -C "$$build" || exit 1; \
		for lib in d3d9 d3d11 dxgi; do \
			cp -Lf "$$build/src/$$lib/libdxvk_$$lib.so" \
				"$(DXVK_OUT_DIR)/libdxvk_$${lib}_$$suffix.so" || exit 1; \
			$(STRIP) "$(DXVK_OUT_DIR)/libdxvk_$${lib}_$$suffix.so"; \
		done; \
	done; \
	defsuffix=$$(echo "$(DXVK_DEFAULT_VERSION)" | tr -d '.'); \
	if [ -f "$(DXVK_OUT_DIR)/libdxvk_d3d9_$$defsuffix.so" ]; then \
		echo ">> dxvk 默认构建 $(DXVK_DEFAULT_VERSION) -> libdxvk_*.so"; \
		for lib in d3d9 d3d11 dxgi; do \
			cp -Lf "$(DXVK_OUT_DIR)/libdxvk_$${lib}_$$defsuffix.so" \
				"$(DXVK_OUT_DIR)/libdxvk_$$lib.so" || exit 1; \
		done; \
	else \
		echo ">> dxvk：默认构建 $(DXVK_DEFAULT_VERSION) 没有产物，未生成 libdxvk_*.so" >&2; \
	fi

clean-dxvk:
	-@for v in $(DXVK_VERSIONS); do \
		rm -rf "$(DXVK_SRC_ROOT)/$$v/build-$(APP_ABI)"; \
	done

fetch-gtk4android:
	@if [ ! -d "$(LIMBO_JNI_ROOT)/gtk4android/.git" ]; then \
		echo ">> GET gtk4android @ $(GTK4_BRANCH)"; \
		rm -rf "$(LIMBO_JNI_ROOT)/gtk4android"; \
		git clone --depth 1 --branch $(GTK4_BRANCH) --single-branch $(GTK4_URL) "$(LIMBO_JNI_ROOT)/gtk4android"; \
	else \
		echo ">> gtk4android 已存在，跳过"; \
	fi


# ---------------------------------------------------------------------------
# Vulkan loader（Khronos Vulkan-Loader）——给 vmvga 3D 换掉厂商 blob 驱动
#
# Adreno 650 这类厂商驱动只报 Vulkan 1.1.128，缺 maintenance5/pipeline_library，
# 跑不了 DXVK 2.x。改用 Mesa Turnip 的 ICD、由这里自带的 loader 加载，才能拿到
# Vulkan 1.3；Android 的系统 loader 不认 VK_ICD_FILENAMES，也没法被 app 顶替。
#
# 版本：上游自 v1.3.266 起在 CMake 里直接
#     FATAL_ERROR("Android build not supported!")
# 所以固定 v1.3.261（最后一个支持 Android 的版本），headers 用同版本。
#
# 产物名 libvulkan_limbo.so：不叫 libvulkan.so，避免与系统同名库混淆；
# QEMU 会按 nativeLibraryDir 里的这个名字自动找到它（vmware_vga_dxvk.c）。
#
# 用法：
#   make fetch-vulkan-loader && make config-vulkan-loader && make vulkan-loader
# ---------------------------------------------------------------------------
VULKAN_LOADER_URL     ?= https://github.com/KhronosGroup/Vulkan-Loader.git
VULKAN_LOADER_TAG     ?= v1.3.261
VULKAN_HEADERS_URL    ?= https://github.com/KhronosGroup/Vulkan-Headers.git
VULKAN_HEADERS_TAG    ?= v1.3.261
# 上游 Android 分支要求 API 26 及以上（hwvulkan/AAsset 相关符号）
VULKAN_ANDROID_PLATFORM ?= android-26
VULKAN_LOADER_ROOT    := $(LIMBO_JNI_ROOT)/vulkan-loader
VULKAN_HEADERS_ROOT   := $(LIMBO_JNI_ROOT)/vulkan-headers
VULKAN_HEADERS_PREFIX := $(VULKAN_HEADERS_ROOT)/install
# 宿主侧 cmake/ninja（用于构建 Vulkan-Headers 与交叉编译 loader）。
VULKAN_CMAKE          ?= cmake
VULKAN_NINJA          ?= ninja
VULKAN_LOADER_BUILD   := $(VULKAN_LOADER_ROOT)/build-$(APP_ABI)
VULKAN_LOADER_SO      := $(VULKAN_LOADER_BUILD)/loader/libvulkan.so
VULKAN_LOADER_OUT     := $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/libvulkan_limbo.so
# Android 的 nativeLibraryDir 只读且每次安装路径都不同，没法随包放一份
# library_path 写死的 JSON 清单，所以让 loader 接受直接指向 .so 的条目。
VULKAN_LOADER_ICD_PATCH := $(LIMBO_JNI_ROOT)/patches/vulkan-loader-direct-icd-path.patch

fetch-vulkan-loader:
	@if [ ! -d "$(VULKAN_LOADER_ROOT)/.git" ]; then \
		echo ">> GET Vulkan-Loader $(VULKAN_LOADER_TAG)"; \
		git clone --depth 1 --branch $(VULKAN_LOADER_TAG) \
			"$(VULKAN_LOADER_URL)" "$(VULKAN_LOADER_ROOT)" || exit 1; \
	else \
		echo ">> Vulkan-Loader 已存在，跳过"; \
	fi
	@if [ ! -d "$(VULKAN_HEADERS_ROOT)/.git" ]; then \
		echo ">> GET Vulkan-Headers $(VULKAN_HEADERS_TAG)"; \
		git clone --depth 1 --branch $(VULKAN_HEADERS_TAG) \
			"$(VULKAN_HEADERS_URL)" "$(VULKAN_HEADERS_ROOT)" || exit 1; \
	else \
		echo ">> Vulkan-Headers 已存在，跳过"; \
	fi

config-vulkan-loader: fetch-vulkan-loader
	@if [ ! -f "$(VULKAN_HEADERS_PREFIX)/share/cmake/VulkanHeaders/VulkanHeadersConfig.cmake" ]; then \
		echo ">> 安装 Vulkan-Headers 到 $(VULKAN_HEADERS_PREFIX)"; \
		$(VULKAN_CMAKE) -S "$(VULKAN_HEADERS_ROOT)" \
			-B "$(VULKAN_HEADERS_ROOT)/build-host" -G Ninja \
			-DCMAKE_BUILD_TYPE=Release -DVULKAN_HEADERS_ENABLE_TESTS=OFF \
			-DCMAKE_INSTALL_PREFIX="$(VULKAN_HEADERS_PREFIX)" || exit 1; \
		$(VULKAN_CMAKE) --install "$(VULKAN_HEADERS_ROOT)/build-host" || exit 1; \
	else \
		echo ">> Vulkan-Headers 已安装，跳过"; \
	fi
	if [ -f "$(VULKAN_LOADER_ROOT)/loader/loader.c" ] && \
	   ! grep -q 'Limbo: allow VK_ICD_FILENAMES' "$(VULKAN_LOADER_ROOT)/loader/loader.c"; then \
		echo ">> Vulkan-Loader: 允许 VK_ICD_FILENAMES 直接指向 ICD .so"; \
		patch -p1 -d "$(VULKAN_LOADER_ROOT)" --forward < "$(VULKAN_LOADER_ICD_PATCH)" \
			|| { echo 'ERROR: loader 的直接 ICD 补丁没打上'; exit 1; }; \
	fi; \
	echo ">> 配置 Vulkan-Loader ($(APP_ABI), $(VULKAN_ANDROID_PLATFORM))"; \
	$(VULKAN_CMAKE) -S "$(VULKAN_LOADER_ROOT)" -B "$(VULKAN_LOADER_BUILD)" -G Ninja \
		-DCMAKE_TOOLCHAIN_FILE=$(NDK_ROOT)/build/cmake/android.toolchain.cmake \
		-DANDROID_ABI=$(APP_ABI) -DANDROID_PLATFORM=$(VULKAN_ANDROID_PLATFORM) \
		-DCMAKE_BUILD_TYPE=Release -DBUILD_TESTS=OFF -DUPDATE_DEPS=OFF -DENABLE_WERROR=OFF \
		-DBUILD_WSI_XCB_SUPPORT=OFF -DBUILD_WSI_XLIB_SUPPORT=OFF \
		-DBUILD_WSI_WAYLAND_SUPPORT=OFF -DBUILD_WSI_DIRECTFB_SUPPORT=OFF \
		-DVULKAN_HEADERS_INSTALL_DIR="$(VULKAN_HEADERS_PREFIX)" \
		-DCMAKE_PREFIX_PATH="$(VULKAN_HEADERS_PREFIX)" || exit 1

vulkan-loader: config-vulkan-loader
	$(VULKAN_NINJA) -C "$(VULKAN_LOADER_BUILD)" vulkan || exit 1
	mkdir -p "$(dir $(VULKAN_LOADER_OUT))"
	cp -Lf "$(VULKAN_LOADER_SO)" "$(VULKAN_LOADER_OUT)" || exit 1
	$(STRIP) "$(VULKAN_LOADER_OUT)"
	@echo ">> $(VULKAN_LOADER_OUT)"

clean-vulkan-loader:
	-@rm -rf "$(VULKAN_LOADER_BUILD)"


EXPORT_GUEST_ALL=export BUILD_GUEST=x86_64-softmmu,aarch64-softmmu,ia64-softmmu

#most common combinations
all:
	make distclean && $(EXPORT_GUEST_ALL) && export BUILD_HOST=arm64-v8a && make limbo
	make distclean && $(EXPORT_GUEST_ALL) && export BUILD_HOST=armeabi-v7a && make limbo
	make distclean && $(EXPORT_GUEST_ALL) && export BUILD_HOST=x86 && make limbo
	make distclean && $(EXPORT_GUEST_ALL) && export BUILD_HOST=x86_64 && make limbo

ndk-gdb:
	@echo APP_ABI=$(APP_ABI)
	$(COPY_GDB_SETUP_LIBS)
	$(ndkgdb) --attach $(PKG_NAME) --verbose -t

distclean: clean-qemu clean-ffi clean-glib clean-pixman clean-slirp clean-spice clean-gtk clean-virgl clean-mesa clean-angle clean-dxvk clean-ncat clean-edk2 clean-symbols clean-ndk clean-vulkan-loader clean-turnip clean-panvk

clean: 
	make clean-qemu 
	make clean-ffi 
	make clean-glib 
	make clean-pixman
	make clean-slirp
	make clean-spice
	make clean-gtk
	make clean-virgl
	make clean-mesa
	make clean-angle
	make clean-dxvk
	make clean-panvk
	make clean-edk2
	make clean-symbols
	make clean-ndk
	# only remove build artifacts (files), never directories -- the old -name
	# "*.d" pattern also matched any dir whose basename ends in ".d" (e.g.
	# subprojects/fontconfig/conf.d) and wiped it with rm -rf.
	-find . -type f -name "*.d" -exec rm -f {} \;
	-find . -type f -name "*.a" -exec rm -f {} \;
	-find . -type f -name "*.o" -exec rm -f {} \;
	-find . -type f -name "*.so" -exec rm -f {} \;
	$(MAKE) createdirs
	
help:
	@echo " Usage: export BUILD_GUEST=<emu-arch>-softmmu && export BUILD_HOST=<eabi> && make limbo"
	@echo "  emu-arch (emulator): x86_64, aarch64"
	@echo "  eabi (device): armeabi-v7a, arm64-v8a, x86, x86_64"
	@echo "  optional: export NDK_DEBUG=1 for debuggable binaries"
	@echo "  optional: make symbols 把所有 .so 构建产物的符号表输出到 obj/symbols/<abi>/"
	@echo "           （SYMBOLS_KEEP_UNSTRIPPED=false 可只导出符号表文本、不复制 .so）"
	@echo "  optional: make edk2 构建当前 BUILD_GUEST 对应的 EDK2 UEFI 固件到 assets/roms/"
	@echo "           （默认不编译 EDK2；USE_EDK2=true 时 make limbo 才会带上它。"
	@echo "            EDK2_ARCHS=\"IA32 X64 ARM AARCH64\" 可一次构建全部；IA64 不在范围内，见 edk2/make_edk2.sh）"
	@echo " example: export BUILD_GUEST=x86_64-softmmu && export BUILD_HOST=armeabi-v7a && make limbo"

# ---------------------------------------------------------------------------
# bufferiszero-rs: Rust port of util/bufferiszero.c (built with cargo + NDK)
# ---------------------------------------------------------------------------
BUFZERO_RS_SRC   := $(LIMBO_JNI_ROOT)/qemu/rust/bufferiszero-rs
BUFZERO_RS_OUT   := $(NDK_PROJECT_PATH)/jniLibs/$(APP_ABI_DIR)/libbufferiszero_rs.so
BUFZERO_NDK_BIN  := $(NDK_ROOT)/toolchains/llvm/prebuilt/$(NDK_ENV)/bin

bufferiszero-rust:
	@if [ "$(APP_ABI)" != "arm64-v8a" ]; then \
	    echo ">> bufferiszero-rs: only arm64-v8a is set up, skipping $(APP_ABI)"; exit 0; \
	fi; \
	echo ">> Building bufferiszero-rs for $(APP_ABI)"; \
	CARGO_BIN=$$( [ -x "$$HOME/.cargo/bin/cargo" ] && echo "$$HOME/.cargo/bin/cargo" || echo cargo ); \
	( cd "$(BUFZERO_RS_SRC)" && \
	  CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$(BUFZERO_NDK_BIN)/aarch64-linux-android24-clang" \
	  CC_aarch64_linux_android="$(BUFZERO_NDK_BIN)/aarch64-linux-android24-clang" \
	  AR_aarch64_linux_android="$(BUFZERO_NDK_BIN)/llvm-ar" \
	  "$$CARGO_BIN" build --release --target aarch64-linux-android \
	) || exit 1; \
	cp -f "$(BUFZERO_RS_SRC)/target/aarch64-linux-android/release/libbufferiszero_rs.so" "$(BUFZERO_RS_OUT)" || exit 1; \
	$(STRIP) "$(BUFZERO_RS_OUT)" || true; \
	echo ">> $(BUFZERO_RS_OUT)"
