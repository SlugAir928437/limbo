/*
Copyright (C) Max Kastanas 2012

 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 59 Temple Place, Suite 330, Boston, MA  02111-1307  USA
 *
 */
package com.freshingair.limbo.main;

import android.os.Environment;

import com.freshingair.limbo.BuildConfig;

/**
 * Configuration
 */
public class Config {

    // Constants
    public static final int SDL_MOUSE_LEFT = 1;
    public static final int SDL_MOUSE_MIDDLE = 2;
    public static final int SDL_MOUSE_RIGHT = 3;

    // SDL 显示方式（缩放模式），取值与 QEMU 侧 limbo_sdl_scale_mode /
    // limbo_gtk_scale_mode 一致（见 patches/qemu-v11.0.0-limbo-sdl-scale.patch）
    /** 拉伸至全屏：铺满窗口，忽略客户机画面的宽高比 */
    public static final int SDL_SCALE_STRETCH = 0;
    /** 等比缩放：保持客户机画面的宽高比，居中留黑边（默认） */
    public static final int SDL_SCALE_ASPECT = 1;
    /** 原始分辨率 1:1：按客户机原始像素居中显示，放不下就裁剪 */
    public static final int SDL_SCALE_NATIVE = 2;

    // SDL 可变刷新率（VRR），取值与 QEMU 侧 limbo_sdl_refresh_rate 一致
    // （见 patches/qemu-v11.0.0-limbo-sdl-vrr.patch）
    /** 关闭：保持 QEMU 原有的忙/闲刷新节奏 */
    public static final int SDL_REFRESH_OFF = 0;
    /** 跟随屏幕：按当前显示模式的刷新率作为目标频率 */
    public static final int SDL_REFRESH_AUTO = -1;
    /** 可变刷新率可选的固定目标频率（Hz） */
    public static final int[] SDL_REFRESH_RATES = {60, 90, 120};

    public static final int SETTINGS_RETURN_CODE = 1000;

    public static final int SDL_REQUEST_CODE = 1007;
    public static final int SDL_QUIT_RESULT_CODE = 1009;

    public static final int OPEN_IMAGE_FILE_REQUEST_CODE = 2001;
    public static final int OPEN_IMAGE_FILE_ASF_REQUEST_CODE = 2002;

    public static final int OPEN_IMAGE_DIR_REQUEST_CODE = 2003;
    public static final int OPEN_IMAGE_DIR_ASF_REQUEST_CODE = 2004;

    public static final int OPEN_SHARED_DIR_REQUEST_CODE = 2005;
    public static final int OPEN_SHARED_DIR_ASF_REQUEST_CODE = 2006;

    public static final int OPEN_EXPORT_DIR_REQUEST_CODE = 2007;
    public static final int OPEN_EXPORT_DIR_ASF_REQUEST_CODE = 2008;

    public static final int OPEN_IMPORT_FILE_REQUEST_CODE = 2009;
    public static final int OPEN_IMPORT_FILE_ASF_REQUEST_CODE = 2010;

    public static final int OPEN_LOG_FILE_DIR_REQUEST_CODE = 2011;
    public static final int OPEN_LOG_FILE_DIR_ASF_REQUEST_CODE = 2012;

    public static final int OPEN_IMPORT_BIOS_FILE_REQUEST_CODE = 2013;
    public static final int OPEN_IMPORT_BIOS_FILE_ASF_REQUEST_CODE = 2014;
    public static final int STATUS_CREATED = 1000;
    public static final int STATUS_PAUSED = 1001;
    public static final String ACTION_START = "com.freshingair.limbo.action.STARTVM";

    // ------------------------------------------------------------------
    // App <-> JNI 原生执行体的通信方式（AIDL / Binder）
    // ------------------------------------------------------------------

    /**
     * 是否通过 AIDL(Binder) 与 JNI 原生执行体通信。
     *
     * <p>开启后，{@code MachineController} 持有的执行器是 {@code AidlVmExecutor}
     * ——它把所有调用转发给 {@code VmExecutorService}，由服务端那个进程内的
     * {@code VMExecutor} 去调用 JNI。
     */
    public static boolean enableAidlVm = true;

    /**
     * 是否把原生 VM 隔离到独立进程。
     *
     * <p>置为 true 时必须同时给 AndroidManifest 里的
     * {@code .vm.VmExecutorService} 加上 {@code android:process=":vm"}，
     * 否则本字段没有实际效果。
     *
     * <p>注意：SDL 显示后端强依赖"与 SurfaceView 同进程"（原生 SDL 会回调
     * 本进程的 {@code SDLActivity}），因此隔离进程时只有把 Surface 显式通过
     * {@link com.freshingair.limbo.vm.IVmExecutorService#setSurface} 交给服务端、
     * 且显示后端不依赖 SDL Java 胶水的场景才可用。
     */
    public static boolean vmProcessIsolated = false;

    /** VmExecutorService 的 action，客户端绑定时使用。 */
    public static final String vmServiceAction = "com.freshingair.limbo.action.VM_EXECUTOR";

    /** 客户端等待 VmExecutorService 连接的超时时间（毫秒）。 */
    public static final long vmServiceBindTimeoutMs = 15000;

    // GUI Options（启动时由 BuildFeatures 按构建配置覆盖）
    public static boolean enable_SDL = true;

    // delay
    static int keyDelay = 100;
    static int mouseButtonDelay = 100;

    // App config
    public static final String APP_NAME = "Limbo FA";

    public static final String defaultDNSServer = "8.8.8.8";
    // App Config
    public static final String downloadLink = "https://github.com/SlugAir928437/limbo/releases";
    public static final String newVersionLink = "https://raw.githubusercontent.com/SlugAir928437/limbo/qemu-10.2.1/VERSION";
    // GitHub Releases API used to resolve the latest version tag and APK download URL for updates
    public static final String latestReleaseApi =
            "https://api.github.com/repos/SlugAir928437/limbo/releases/latest";
    // Optional substring filter when matching the APK asset inside a release; "" matches the first .apk
    public static final String apkAssetKeyword = "";

    public static final boolean enableKeyboardLayoutOption = true;
    public static final boolean enableMouseOption = true;

    // Debug
    public static final boolean debug = BuildConfig.DEBUG;
    public static final boolean debugQmp = false;
    public static final boolean debugStrictMode = false;

    public static final int EXIT_SUCCESS = 1;
    public static final int EXIT_UNKNOWN = 2;


    public static boolean enableSDLSound = true;

    // stack size to remove an issue with SDL Audio
    public static long stackSize = 10 * 1024 * 1024;
    // native alternative to audio track
    public static String aaudioLibName = "libcompat-SDL2-addons.so";

    // if you don't want to enable software updates set to false
    public static boolean enableSoftwareUpdates = true;

    //TODO: enable immersive mode at some point in time
    public static boolean enableImmersiveMode = false;

    public static boolean syncFilesOnClose = true;

    public enum Arch {
        x86, x86_64, arm, arm64, ia64, ia64w
    }

    //Enable if you build with KVM support, needes android-21 platform
    public static boolean enableKVM = false;
    // Enable if you build with the gunyah / gzvm accelerators (arm64 hypervisors)
    public static boolean enableGunyah = true;
    public static boolean enableGZVM = true;
    // Enable if the QEMU library was built with the henge accelerator
    // (arm64 宿主上直接跑 arm64 客户机的用户态翻译器，无需 root / KVM)。
    public static boolean enableHenge = true;
    // Enable if the QEMU library was built with the AGL (Android Graphics
    // Layer) display backend (meson option -Dagl=enabled, needs epoxy/EGL).
    // AGL renders the guest into an Android Surface owned by the app, which is
    // how the gunyah/gzvm accelerated aarch64 VMs are displayed.
    // 引擎里究竟有没有这个后端，App 运行期还会用 AglDisplay#isBackendPresent
    // 再确认一次：没有的话改用无画面启动，而不是让 QEMU 以
    // "Parameter 'type' does not accept value 'agl'" 退出。
    public static boolean enableAgl = true;
    public static String storagedir = null;
    public static boolean loadNativeLibsEarly = false;
    //XXX: QEMU 3.1.0 needs the libraries to be loaded from the main thread
    public static boolean loadNativeLibsMainThread = true;
    public static String wakeLockTag = "limbo:wakelock";
    public static String wifiLockTag = "limbo:wifilock";

    public static boolean viewLogInternally = true;
    //XXX some archs don't support floppy or sd card
    public static boolean enableEmulatedFloppy = true;
    public static boolean enableEmulatedSDCard;
    public static String destLogFilename = "limbolog.txt";
    public static String notificationChannelID = "limbo";
    public static String notificationChannelName = "limbo";
    public static boolean showToast = false;
    public static boolean closeFileDescriptors = true;
    //XXX: qemu vvfat is buggy so we disable
    public static boolean enableSharedFolder = false;

    public static String machineFolder = "machines/";
    public static String logFilePath = null;

    public static String stateFilename = "vm.state";
    //QMP
    public static String QMPServer = "127.0.0.1";
    public static int QMPPort = 4444;
    // Console ports exposed over TCP so the nc module can connect to serial/monitor/parallel
    public static int serialPort = 4445;
    public static int monitorPort = 4446;
    public static int parallelPort = 4447;
    public static int MAX_DISPLAY_REFRESH_RATE = 100; //Hz
    // VNC Defaults
    public static String defaultVNCHost = "127.0.0.1";
    //It seems that new versions of qemu expect a relative number
    //  so we stop using absolute port numbers
    public static final int defaultVNCPort = 1;
    // SPICE Defaults
    // Unlike VNC, SPICE takes a real TCP port (no display-number offset).
    public static String defaultSPICEHost = "127.0.0.1";
    public static final int defaultSPICEPort = 5930;

    //Keyboard Layout
    public static String defaultKeyboardLayout = "en-us";

    //a little nicer ui
    public static boolean collapseSections = true;

    public static boolean enableToggleKeyboard = false;

    //override this at the app level it dependes on the host arch
    public static boolean enableMTTCG = true;

    public static boolean processMouseHistoricalEvents = false;

    //Change to true in prod if you want to be notified by default for new versions
    public static boolean defaultCheckNewVersion = false;

    //enable tracing
    // make sure you have access to the dir/files below
    public static boolean enableTracingLog = false;
    public static final String traceDir = Environment.getExternalStorageDirectory().getPath() + "/limbo/tmp/trace";
    public static final String traceEventsFile = Environment.getExternalStorageDirectory().getPath() + "/limbo/tmp/events";
    public static final String traceLogFile = Environment.getExternalStorageDirectory().getPath() + "/limbo/log.txt";

    // override translation block size
    public static boolean overrideTbSize;
    public static String tbSize = "32M";

    // Class that starts when user presses notification
    public static Class<?> clientClass = null;

}
