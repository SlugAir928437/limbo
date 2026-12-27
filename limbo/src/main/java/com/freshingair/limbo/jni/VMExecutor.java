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
package com.freshingair.limbo.jni;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.system.Os;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.freshingair.limbo.R;
import com.freshingair.limbo.files.FileUtils;
import com.freshingair.limbo.machine.ArchDefinitions;
import com.freshingair.limbo.machine.DeviceOptions;
import com.freshingair.limbo.machine.DxvkVersions;
import com.freshingair.limbo.machine.Machine;
import com.freshingair.limbo.machine.MachineAction;
import com.freshingair.limbo.machine.MachineController;
import com.freshingair.limbo.machine.MachineExecutor;
import com.freshingair.limbo.machine.MachineProperty;
import com.freshingair.limbo.main.BuildFeatures;
import com.freshingair.limbo.main.Config;
import com.freshingair.limbo.main.LimboApplication;
import com.freshingair.limbo.main.LimboSDLActivity;
import com.freshingair.limbo.main.LimboSettingsManager;
import com.freshingair.limbo.qmp.QmpClient;
import com.freshingair.limbo.toast.ToastUtils;
import com.freshingair.limbo.vm.AidlVmExecutor;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * VMExecutor 是 QEMU 虚拟机执行器。
 *
 * <p>它负责：
 * <ul>
 *   <li>把用户在界面上配置的 Machine 参数翻译成 QEMU 命令行参数；</li>
 *   <li>通过 JNI 启动/停止 QEMU 原生进程；</li>
 *   <li>在 gunyah/gzvm 等需要 root 的加速器场景下，通过 su + app_process
 *       启动一个独立的 root 子进程来运行 QEMU；</li>
 *   <li>转发鼠标、键盘、分辨率变化等事件给原生层；</li>
 *   <li>通过 QMP 与运行中的 QEMU 交互（暂停、继续、保存状态、更换可移动设备等）。</li>
 * </ul>
 */
public class VMExecutor extends MachineExecutor {
    private static final String TAG = "VMExecutor";

    /** CD-ROM 在 QMP 中的默认设备名（IDE 总线）。 */
    private static final String cdDeviceName = "ide1-cd0";
    /** 软驱 A 在 QMP 中的设备名。 */
    private static final String fdaDeviceName = "floppy0";
    /** 软驱 B 在 QMP 中的设备名。 */
    private static final String fdbDeviceName = "floppy1";
    /** SD 卡在 QMP 中的设备名。 */
    private static final String sdDeviceName = "sd0";

    /** QEMU 2.9.1 版本号，用于区分某些历史参数差异。 */
    private static final int  QEMU_VERSION_20901   = 20901;
    /** 读取日志文件时最多读取的字符数。 */
    private static final int  MAX_READ_CHARS       = 8192;
    /** prepareParams 中 ArrayList 的初始容量。 */
    private static final int  PREPARE_PARAMS_CAP   = 64;
    /** QEMU 正常退出时返回的状态字符串。 */
    private static final String VM_SHUTDOWN        = "VM shutdown";

    /** 当前 VM 的分辨率（由原生 SDL 扩展回调设置）。 */
    private static volatile int vm_width;
    private static volatile int vm_height;

    //TODO: make this a proper singleton but the views should not be able to access it
    /** 当前进程内的 VMExecutor 实例，供静态回调使用。 */
    private static volatile VMExecutor mInstance;

    // Root 子进程相关簿记。
    // 当加速器为 gunyah/gzvm 时，VM 会运行在一个独立启动的 root JVM
    // （RootVmLauncher）中，通过 su + app_process 启动，因为
    // /dev/gunyah 和 /dev/gzvm 是 root-only 的。
    /** root VM 启动脚本文件名。 */
    private static final String ROOT_VM_SCRIPT          = "root_vm.sh";
    /** root VM 的 PID 文件名。 */
    private static final String ROOT_VM_PID             = "root_vm.pid";
    /** root VM 的 stderr 日志文件名。 */
    private static final String ROOT_VM_STDERR          = "root_vm_stderr.log";
    /** root VM 启动超时时间（毫秒）。 */
    private static final long   ROOT_VM_START_TIMEOUT_MS = 20000;
    /** root VM 停止超时时间（毫秒）。 */
    private static final long   ROOT_VM_STOP_TIMEOUT_MS  = 8000;
    /** root VM 轮询间隔（毫秒）。 */
    private static final long   ROOT_VM_POLL_MS          = 300;
    /** 抓取 root 子进程 logcat 的超时时间（毫秒）。 */
    private static final long   ROOT_VM_LOGCAT_TIMEOUT_MS = 4000;
    /** 抓取 root 子进程 logcat 时最多保留的行数（留最近的，崩溃信息在最后）。 */
    private static final int    ROOT_VM_LOGCAT_LINES      = 200;

    /** su 子进程对象。 */
    private volatile Process rootVmProcess;
    /** root VM 的 PID。 */
    private volatile String  rootVmPid;
    /** 当前是否处于 root VM 模式。 */
    private volatile boolean rootVmMode;
    /** 父进程是否已请求停止 root VM，用于区分用户主动关机与子进程异常退出。 */
    private volatile boolean rootVmStopRequested;
    /** KVM 启动方式的选择结果：未决定 / 进程内直接启动 / root 子进程 / 先放宽 /dev/kvm。 */
    private static final int KVM_CHOICE_UNDECIDED = 0;
    private static final int KVM_CHOICE_NORMAL    = 1;
    private static final int KVM_CHOICE_ROOT      = 2;
    private static final int KVM_CHOICE_RELAX     = 3;

    /** 放宽 /dev/kvm 权限时 su 命令的超时时间（毫秒）。 */
    private static final long   RELAX_KVM_TIMEOUT_MS = 10000;

    private final AtomicInteger kvmChoice =
            new AtomicInteger(KVM_CHOICE_UNDECIDED);
    private final Object kvmChoiceLock = new Object();

    VMExecutor(MachineController machineController) {
        super(machineController);
        mInstance = this;
    }

    /**
     * 当虚拟机分辨率变化时由 SDL 兼容扩展调用（见 jni/compat/sdl-extensions）。
     *
     * @param width  宽度
     * @param height 高度
     */
    @Keep public static void onVMResolutionChanged(int width, int height) {
        vm_width = width;
        vm_height = height;
        VMExecutor inst = mInstance;
        if (inst != null) {
            inst.onResolutionChanged(width, height);
        }
    }

    //JNI Methods
    /** 启动 QEMU 原生进程。 */
    private native String start(String storage_dir, String base_dir,
                                String lib_filename, String lib_path,
                                Object[] params);

    /** 停止 QEMU 原生进程，restart 非 0 时表示重启。 */
    private native String stop(int restart);

    /** 设置默认刷新率。 */
    public native void setSDLRefreshRateDefault(int value);

    /** 设置空闲刷新率。 */
    public native void setSDLRefreshRateIdle(int value);

    /** 获取默认刷新率。 */
    public native int getSDLRefreshRateDefault();

    /** 获取空闲刷新率。 */
    public native int getSDLRefreshRateIdle();

    /** 发送鼠标事件。 */
    public native void nativeMouseEvent(int button, int action, int relative, int x, int y);

    /** 设置鼠标边界，用于绝对指针设备。 */
    public native void nativeMouseBounds(int xmin, int xmax, int ymin, int ymax);

    /** 切换全屏。 */
    public native void nativeFullscreen();

    /** 刷新屏幕。 */
    public native void nativeRefreshScreen(int value);

    /** 启用/禁用 AAudio。 */
    public native void nativeEnableAaudio(int value, String aaudioLibName, String aaudioLibPath);

    /**
     * 设置 SDL 显示方式（缩放模式），对应 QEMU 侧 ui/sdl2.c 的
     * limbo_sdl_scale_mode：0 = 拉伸至全屏，1 = 等比缩放，2 = 原始分辨率 1:1。
     *
     * <p>声明成 static，方便在拿到 VMExecutor 实例之前就设定（例如 Activity
     * 启动时按用户上次的选择预设）；值会缓存，等 QEMU 库加载后由 start() 下发，
     * 运行中再次调用则立即生效。
     */
    public static native void setSDLScaleMode(int mode);

    /**
     * setSDLScaleMode() 的带保护版本：native 库还没加载（或构建里没带该符号）时
     * 只记日志，不抛出 UnsatisfiedLinkError。
     */
    public static void setSdlScaleMode(int mode) {
        // 跨进程隔离时原生库加载在服务进程里，本进程直接调用会因为库未加载而失败，
        // 必须把设置通过 AIDL 转发给服务端。
        if (Config.enableAidlVm && Config.vmProcessIsolated
                && AidlVmExecutor.forwardSdlScaleMode(mode)) {
            return;
        }
        try {
            setSDLScaleMode(mode);
        } catch (Throwable t) {
            Log.w(TAG, "setSdlScaleMode(" + mode + ") 失败: " + t);
        }
    }

    /**
     * 看门狗绑定的物理核心（仅 KVM）：形如 {@code "4-7"} 的 CPU 列表，
     * 空串表示由 native 按大小核拓扑自动挑选一个同构簇。
     *
     * <p>看门狗会把 vCPU 线程持续收在这个掩码里；值会在 {@link #start()}
     * 启动原生 VM 之前下发（root 子进程路径走启动脚本的环境变量）。
     */
    public static native void nativeSetCpuAffinity(String cpuList);

    /** nativeSetCpuAffinity() 的带保护版本：库未加载时不抛异常，只记日志。 */
    public static void setCpuAffinity(String cpuList) {
        try {
            nativeSetCpuAffinity(cpuList == null ? "" : cpuList);
        } catch (Throwable t) {
            Log.w(TAG, "setCpuAffinity(" + cpuList + ") 失败: " + t);
        }
    }

    /**
     * 显卡渲染后端：系统 GLES（默认）。QEMU/virglrenderer 通过 libepoxy 加载
     * 设备厂商的 {@code libEGL.so / libGLESv2.so}。
     */
    public static final int GL_BACKEND_GLES = 0;
    /**
     * 显卡渲染后端：ANGLE。libepoxy 改加载 ANGLE 那套
     * {@code libEGL_angle.so / libGLESv1_CM_angle.so / libGLESv2_angle.so}，
     * 让 virglrenderer 跑在 Vulkan 之上的 GLES 实现里（部分设备的厂商 GL
     * 驱动与 vrend 期望的 ES profile 不匹配，换 ANGLE 才能起来）。
     *
     * <p>注意 SDL2 自带一份 EGL 加载器，默认还是 dlopen 系统的
     * {@code libEGL.so / libGLESv2.so}。native 侧会同时把
     * {@code SDL_VIDEO_EGL_DRIVER / SDL_VIDEO_GL_DRIVER} 指到同一套 ANGLE，
     * 否则 SDL 建的是系统 EGL 的上下文、epoxy 却从 ANGLE 解析 GL 入口，
     * 第一次 {@code glCreateShader()} 就会跳到地址 0（SIGSEGV, pc 0x0）。
     */
    public static final int GL_BACKEND_ANGLE = 1;
    /**
     * 显卡渲染后端：Mesa zink。libepoxy 改加载随 APK 分发的 Mesa 那套
     * {@code libEGL_zink.so / libGLESv1_CM_zink.so / libGLESv2_zink.so}，
     * 并设置 {@code GALLIUM_DRIVER=zink}：Mesa 的 GL/GLES 实现把调用翻译到
     * 设备的 Vulkan 驱动（系统 libvulkan.so）上。
     *
     * <p>与 ANGLE 相同，SDL2 也必须指向同一套库（native 侧会设
     * {@code SDL_VIDEO_EGL_DRIVER / SDL_VIDEO_GL_DRIVER}），否则两套 EGL 混用
     * 会在第一次 {@code glCreateShader()} 跳到地址 0。
     *
     * <p>这套库由 {@code USE_VIRGL_ZINK=true} 的构建产出；没随包分发时本后端
     * 不可用，启动前会自动回退系统 GLES。
     */
    public static final int GL_BACKEND_ZINK = 2;

    /**
     * 下发渲染后端给 native（libepoxy 的 {@code epoxy_set_library_names()}）。
     *
     * <p>时机由 native 侧保证：库还没加载时先缓存，{@code start()} 里在
     * {@code qemu_init()} 之前应用——epoxy 的 EGL/GL 入口是第一次调用时才
     * dlopen 的，晚于此点就改不动了。
     *
     * @param backend {@link #GL_BACKEND_GLES}、{@link #GL_BACKEND_ANGLE} 或
     *                {@link #GL_BACKEND_ZINK}
     * @param glDir   该后端那套 EGL/GLES 库所在目录，可为 null（native 侧按 APK
     *                的 nativeLibraryDir、/system/lib64、/vendor/lib64 依次探测）
     */
    public void setVirglRenderBackend(int backend, String glDir) {
        try {
            nativeSetVirglRenderBackend(backend, glDir);
        } catch (Throwable t) {
            // 跨进程隔离时原生库在服务进程里，本进程调用会失败；也兼容
            // 没打 epoxy 补丁的旧 native 库（那时符号不存在）。
            Log.w(TAG, "setVirglRenderBackend(" + backend + ") 失败: " + t);
        }
    }

    /** ANGLE 那套库：EGL 入口 + GLES2（virgl 全走 ES2/ES3）。 */
    private static final String[] ANGLE_LIBS = {
            "libEGL_angle.so", "libGLESv2_angle.so", "libGLESv1_CM_angle.so",
    };
    /** Mesa zink 那套库（USE_VIRGL_ZINK 的构建产物，随 APK 分发）。 */
    private static final String[] ZINK_LIBS = {
            "libEGL_zink.so", "libGLESv2_zink.so", "libGLESv1_CM_zink.so",
    };

    /** 各后端不可用的提示每个进程只弹一次，免得每次开虚拟机都弹。 */
    private static boolean sAngleFallbackNotified;
    private static boolean sZinkFallbackNotified;

    /**
     * 按设置里的选择下发渲染后端；在 {@code start()} 里、native 启动之前调用。
     *
     * <p>选 ANGLE / zink 时先在 Java 侧实测一遍能不能加载（见
     * {@link #resolveLoadableGlDir}），不行就回退系统 GLES：libepoxy 的
     * dlopen 失败不是返回错误，而是直接 {@code abort()} 掉整个进程（SDL 建窗口
     * 时表现为 SIGABRT），必须挡在它前面。
     */
    private void applyVirglRenderBackend() {
        Context context = LimboApplication.getInstance();
        int backend = LimboSettingsManager.getVirglRenderBackend(context);
        String glDir = FileUtils.getNativeLibSearchDir(context);

        if (backend == GL_BACKEND_ANGLE || backend == GL_BACKEND_ZINK) {
            String[] libs = backend == GL_BACKEND_ZINK ? ZINK_LIBS : ANGLE_LIBS;
            String usableDir = resolveLoadableGlDir(glDir, libs);
            if (usableDir != null) {
                glDir = usableDir;
            } else {
                Log.w(TAG, "选了 " + (backend == GL_BACKEND_ZINK ? "zink" : "ANGLE")
                        + " 渲染后端，但本进程的 linker 命名空间里没有一套 "
                        + libs[0] + " + " + libs[1] + " 能被 dlopen（APK 没随包"
                        + "分发这套库，设备系统目录里那份又不允许 app 直接加载），"
                        + "本次改用系统 GLES");
                notifyGlFallback(context, backend);
                backend = GL_BACKEND_GLES;
                glDir = null;
            }
        }
        setVirglRenderBackend(backend, glDir);
    }

    /**
     * vmvga 3D 使用的 Vulkan 实现来源（设置里的“Vulkan loader”）。
     *
     * <p>bundled：随包的 libvulkan_limbo.so + Turnip/PanVK ICD；
     * system：设备的 libvulkan.so + 厂商 ICD。QEMU 在 vmvga realize 时读取
     * {@code LIMBO_VULKAN_LOADER}（见 hw/display/vmware_vga_dxvk.c）。
     *
     * <p>设置里选中了“外部 Vulkan 驱动”时，仍使用随包的 Khronos loader，但只
     * 挂载导入的那一个 ICD。QEMU 对显式的 LIMBO_VULKAN_LIBRARY / LIMBO_VULKAN_ICD
     * / LIMBO_VULKAN_ICD_PANVK 优先级更高；但已安装的 libqemu 还没有
     * LIMBO_VULKAN_LOADER 的“不回退随包件”逻辑，ICD 变量留空仍会把随包的
     * Turnip/PanVK 一起塞进 VK_ICD_FILENAMES。两个 PanVK 同时初始化可能拖死
     * vmvga realize（此时还没走到显示初始化，所以 SDL/GTK 都是黑屏），因此
     * 给 PanVK 槽位放一个不存在的 .so 路径，让 loader 跳过它。
     */
    private void applyVulkanLoaderMode() {
        Context context = LimboApplication.getInstance();
        Map<String, String> env = buildVulkanEnvironment(context);
        for (Map.Entry<String, String> entry : env.entrySet()) {
            try {
                Os.setenv(entry.getKey(), entry.getValue(), true);
            } catch (Throwable t) {
                Log.w(TAG, "setenv " + entry.getKey() + "=" + entry.getValue() + " 失败: " + t);
            }
        }
    }

    /**
     * 构造 vmvga 3D 需要的 Vulkan 环境变量。
     *
     * <p>没有选外部驱动时：显式把 LIMBO_VULKAN_LIBRARY / LIMBO_VULKAN_ICD /
     * LIMBO_VULKAN_ICD_PANVK 置空，让 QEMU 按 LIMBO_VULKAN_LOADER 走原有逻辑，
     * 也顺便清掉同一进程里上一次启动留下的外部驱动设置。
     */
    private static Map<String, String> buildVulkanEnvironment(Context context) {
        Map<String, String> env = new LinkedHashMap<>();
        String driverPath = LimboSettingsManager.getExternalVulkanDriverPath(context);
        if (driverPath != null) {
            env.put("LIMBO_VULKAN_LOADER", LimboSettingsManager.VULKAN_LOADER_SYSTEM);
            env.put("LIMBO_VULKAN_LIBRARY", bundledVulkanLoaderPath(context));
            env.put("LIMBO_VULKAN_ICD", driverPath);
            env.put("LIMBO_VULKAN_ICD_PANVK", disabledPanvkIcdPath(context));
        } else {
            env.put("LIMBO_VULKAN_LOADER",
                    LimboSettingsManager.getVulkanLoaderMode(context));
            env.put("LIMBO_VULKAN_LIBRARY", "");
            env.put("LIMBO_VULKAN_ICD", "");
            env.put("LIMBO_VULKAN_ICD_PANVK", "");
        }
        return env;
    }

    /** 随包 Khronos loader 的路径；APK 内直读时交回裸库名让 linker 自己找。 */
    private static String bundledVulkanLoaderPath(Context context) {
        String dir = FileUtils.getNativeLibSearchDir(context);
        if (dir == null || dir.contains("!/")) {
            return "libvulkan_limbo.so";
        }
        return dir + "/libvulkan_limbo.so";
    }

    /**
     * 占位 ICD 路径：文件不存在，loader 加载失败后跳过该条目。用来阻止 QEMU
     * 在外部驱动模式下把随包 PanVK 也拼进 VK_ICD_FILENAMES。
     */
    private static String disabledPanvkIcdPath(Context context) {
        File dir = context.getCacheDir();
        if (dir == null) {
            dir = context.getFilesDir();
        }
        return new File(dir, "limbo-disabled-panvk.so").getAbsolutePath();
    }

    /**
     * 找出本进程真的能加载的一套 EGL/GLES 库目录。
     *
     * <p>native 侧原来只用 {@code access()} 判断文件在不在，但“文件在”不等于
     * “能加载”：Android 的 linker 命名空间默认禁止 app dlopen {@code /system}
     * 下没列进 {@code public.libraries.txt} 的私有库，logcat 里只会留一行
     * {@code library ".../libEGL_angle.so" ... is not accessible for the
     * namespace}。这里用 {@link System#load} 真加载一遍——它和 epoxy 走同一个
     * linker 命名空间，结论一致。
     *
     * <p>前两个库（EGL + GLES2）都必须能加载；第三个（GLES1）缺了不算失败，
     * QEMU/virgl 不走 GLES1 入口。
     *
     * <p>加载成功的库不卸载：epoxy 之后 dlopen 同一路径拿到的是同一个 handle。
     *
     * @param hint 优先尝试的目录，可能是 {@code .../base.apk!/lib/arm64-v8a}
     *             这种 APK 内路径（linker 支持按 zip 内路径加载）
     * @param libs 该后端的库名，前两个是 EGL / GLES2
     * @return 可用的目录；一套都加载不了时返回 null
     */
    @Nullable
    private static String resolveLoadableGlDir(@Nullable String hint, String[] libs) {
        String[] candidates = {
                hint,
                "/system/lib64",
                "/system/lib",
                "/vendor/lib64",
                "/vendor/lib",
        };
        for (String dir : candidates) {
            if (dir == null || dir.isEmpty()) {
                continue;
            }
            if (!loadGlLib(dir, libs[0])) {
                continue;
            }
            if (!loadGlLib(dir, libs[1])) {
                continue;
            }
            if (libs.length > 2) {
                loadGlLib(dir, libs[2]);
            }
            return dir;
        }
        return null;
    }

    /** 试加载 {@code dir/libName}，返回是否成功。 */
    private static boolean loadGlLib(String dir, String libName) {
        String path = dir + "/" + libName;
        try {
            System.load(path);
            Log.i(TAG, "渲染后端库可用: " + path);
            return true;
        } catch (Throwable t) {
            // 被 linker 命名空间挡住时抛的是 UnsatisfiedLinkError（Error，不是
            // Exception），所以这里接 Throwable。
            Log.d(TAG, "渲染后端候选不可用: " + path + " (" + t + ")");
            return false;
        }
    }

    /** 提示一次“所选后端不可用，已回退系统 GLES”。 */
    private static void notifyGlFallback(Context context, int backend) {
        if (context == null) {
            return;
        }
        boolean zink = backend == GL_BACKEND_ZINK;
        if (zink ? sZinkFallbackNotified : sAngleFallbackNotified) {
            return;
        }
        if (zink) {
            sZinkFallbackNotified = true;
        } else {
            sAngleFallbackNotified = true;
        }
        try {
            ToastUtils.toastLong(context, context.getString(
                    zink ? R.string.virglZinkUnavailable : R.string.virglAngleUnavailable));
        } catch (Throwable t) {
            Log.w(TAG, "提示渲染后端回退失败: " + t);
        }
    }

    private native void nativeSetVirglRenderBackend(int backend, String glDir);

    /**
     * 设置显示后端的可变刷新率（VRR）目标频率：0 = 关闭（后端沿用自身节奏），
     * 大于 0 表示目标刷新率（Hz），与 Android 面板的
     * {@code Surface.setFrameRate()} 取同一数值。
     *
     * <p>SDL 与 GTK 后端分别对应 QEMU 侧 ui/sdl2.c 的 limbo_sdl_refresh_rate 与
     * ui/gtk.c 的 limbo_gtk_refresh_rate；AGL 后端由
     * {@code AglDisplay.setSurface()} 随 Surface 一起收到刷新率（mHz）。
     *
     * <p>声明成 static，方便在拿到 VMExecutor 实例之前就设定；值会缓存，
     * 等 QEMU 库加载后由 start() 下发，运行中再次调用则立即生效。
     */
    public static native void setSDLRefreshRateHz(int hz);

    /**
     * setSDLRefreshRateHz() 的带保护版本：native 库还没加载（或构建里没带该符号）时
     * 只记日志，不抛出 UnsatisfiedLinkError。
     */
    public static void setSdlRefreshRateHz(int hz) {
        // 跨进程隔离时原生库加载在服务进程里，本进程直接调用会因为库未加载而失败，
        // 必须把设置通过 AIDL 转发给服务端。
        if (Config.enableAidlVm && Config.vmProcessIsolated
                && AidlVmExecutor.forwardSdlRefreshRateHz(hz)) {
            return;
        }
        try {
            setSDLRefreshRateHz(hz);
        } catch (Throwable t) {
            Log.w(TAG, "setSdlRefreshRateHz(" + hz + ") 失败: " + t);
        }
    }

    /**
     * 运行期切换画面输出，见 {@link #switchDisplayOutput(int)}。
     *
     * <p>实现在 libqemu-system-*.so 的 ui/console.c（limbo_display_switch），
     * 由 JNI 层用 dlsym() 找到后调用；切换本身会投递到 QEMU 主循环线程执行。
     */
    private static native void nativeSwitchDisplay(int delta);

    /**
     * 把画面切到下一块（{@code delta > 0}）/ 上一块（{@code delta < 0}）显卡的
     * 控制台。
     *
     * <p>典型场景是 extra params 里加了 {@code -device ramfb}（供固件/开机阶段
     * 显示）同时又挂了 virtio-gpu（客户机驱动加载后输出到这里）：QEMU 会为两块
     * 显卡各建一个图形控制台，但 Android 的显示后端一次只能显示其中一个，
     * 开机后需要手动切过去才能看到客户机系统的画面。
     *
     * <p>原生库还没加载（VM 未启动）或旧引擎没有该入口时只记日志，不抛异常。
     */
    public static void switchDisplayOutput(int delta) {
        try {
            nativeSwitchDisplay(delta);
        } catch (Throwable t) {
            Log.w(TAG, "switchDisplayOutput(" + delta + ") 失败: " + t);
        }
    }

    /**
     * 当前机器是否配置了多块显卡输出（需要“切换画面输出”）。
     *
     * <p>目前只有 ramfb 会与另一块显卡共存：它由 extra params 添加
     * （{@code -device ramfb}），负责固件阶段（UEFI/BIOS）的画面，而
     * virtio-gpu 负责客户机驱动加载后的画面，两者是两个独立的控制台。
     */
    public static boolean hasMultipleDisplayOutputs() {
        Machine machine = MachineController.getInstance().getMachine();
        if (machine == null) {
            return false;
        }
        String extra = machine.getExtraParams();
        return extra != null && extra.toLowerCase(Locale.US).contains("ramfb");
    }

    /**
     * 以 QEMU 格式打印参数，便于调试。
     *
     * @param params 参数数组
     */
    public void printParams(@NonNull String[] params) {
        Log.d(TAG, "Params:");
        for (int i = 0; i < params.length; i++) {
            Log.d(TAG, i + ": " + params[i]);
        }
    }

    // Translate to QEMU format
    /**
     * 获取声卡设备名。如果 SDL 声音未启用或声卡为 none，则返回 null。
     */
    private String getSoundCard() {
        if (Config.enableSDLSound && getMachine().getSoundCard() != null
                && !getMachine().getSoundCard().equalsIgnoreCase("none"))
            return getMachine().getSoundCard();
        return null;
    }

    /**
     * 根据当前架构选择对应的 QEMU 系统库文件名。
     */
    private String getQemuLibrary() {
        switch (LimboApplication.arch) {
            case x86:
                return "libqemu-system-i386.so";
            case x86_64:
                return "libqemu-system-x86_64.so";
            case arm:
                return "libqemu-system-arm.so";
            case arm64:
                return "libqemu-system-aarch64.so";
            case ia64:
                return "libqemu-system-ia64.so";
            case ia64w:
                return "libqemu-system-ia64w.so";
            default:
                throw new IllegalStateException("Unexpected value: " + LimboApplication.arch);
        }
    }

    /**
     * 获取保存状态文件的完整路径。
     */
    @NonNull
    private String getSaveStateName() {
        String machineSaveDirectory = MachineController.getInstance().getMachineSaveDir();
        return machineSaveDirectory + "/" + Config.stateFilename;
    }

    /**
     * 组装完整的 QEMU 参数列表。
     *
     * <p>参数按固定顺序添加：UI、CPU/主板、驱动器、启动项、BIOS、显卡、音频、
     * 网络、通用选项、状态恢复、高级选项、加速器。加速器选项最后添加，
     * 因为 QEMU 只认第一个同名选项，放在最后可以避免被 extra params 覆盖。
     */
    private String[] prepareParams(Context context) throws Exception {
        ArrayList<String> paramsList = new ArrayList<>(PREPARE_PARAMS_CAP);
        paramsList.add(getQemuLibrary());
        addUIOptions(context, paramsList);
        addCpuBoardOptions(context, paramsList);
        addDrives(paramsList);
        addBootOptions(context, paramsList);
        addBIOSOption(paramsList);
        addGraphicsOptions(context, paramsList);
        addAudioOptions(context, paramsList);
        addNetworkOptions(context, paramsList);
        addGenericOptions(context, paramsList);
        addStateOptions(paramsList);
        addAdvancedOptions(paramsList);
        addAccelerationOptions(context, paramsList);
        return paramsList.toArray(new String[0]);
    }

    /**
     * 把 JSON 里配置好的 QEMU 参数片段按空格拆开后追加到参数列表。
     */
    private static void addArgs(ArrayList<String> paramsList, String args) {
        if (args == null) {
            return;
        }
        String trimmed = args.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        for (String token : trimmed.split("\\s+")) {
            if (!token.isEmpty()) {
                paramsList.add(token);
            }
        }
    }

    /**
     * 如果虚拟机处于暂停状态，添加 -incoming 参数以恢复保存的状态。
     *
     * @param paramsList 现有参数列表
     */
    private void addStateOptions(ArrayList<String> paramsList) {
        if (MachineController.getInstance().isPaused() && !getSaveStateName().isEmpty()) {
            // 使用 "file:" 方案让 QEMU 自己打开并持有状态文件。
            // 传 "fd:N" 会让 QEMU 在 incoming migration 完成时关闭 fd，
            // 这会触发 Android 的 fdsan（SIGABRT），因为该 fd 属于
            // FileUtils.get_fd() 打开的 ParcelFileDescriptor。
            paramsList.add("-incoming");
            paramsList.add("file:" + getSaveStateName());
        }
    }

    /**
     * 读取显示后端的参数片段；JSON 缺失时退回内置值，避免拼接出 "null"。
     */
    private static String displayArg(Context context, String key, String fallback) {
        String args = DeviceOptions.argsFor(context, DeviceOptions.FILE_DISPLAY, key);
        return args != null ? args : fallback;
    }

    /**
     * 添加 UI 相关选项：VNC、monitor/serial/parallel 控制台、显示后端、键盘、鼠标。
     */
    private void addUIOptions(Context context, ArrayList<String> paramsList) {
        String ui = ArchDefinitions.resolveUI(getMachine().getUI());
        boolean gtk = "GTK".equals(ui);
        boolean agl = "AGL".equals(ui);
        boolean spice = "SPICE".equals(ui);
        if (MachineController.getInstance().isVNCEnabled() && !gtk) {
            addArgs(paramsList, displayArg(context, "VNC", "-vnc"));
            String vncParam = "";
            if (LimboSettingsManager.getVNCEnablePassword(context)) {
                //TODO: Allow connections from External Use with x509 auth and TLS for encryption
                vncParam += ":1";
            } else {
                // 仅允许 localhost 通过本地 socket 连接，无密码
                vncParam += Config.defaultVNCHost + ":" + Config.defaultVNCPort;
            }
            if (LimboSettingsManager.getVNCEnablePassword(context))
                vncParam += ",password";

            paramsList.add(vncParam);

            // 允许 monitor 控制台，虽然它只对 VNC 有支持；
            // Android 的 SDL 不支持多于一个窗口。
            paramsList.add("-monitor");
            paramsList.add("vc");
            // VNC 模式原来不接串口，guest 的控制台输出全丢了；debug 构建补一条
            // 只落文件的串口日志，用来抓 UEFI / 内核启动阶段的异常现场。
            addDebugSerialLog(context, paramsList);

        } else if (spice) {
            // SPICE 服务端输出：QEMU 的 spice server 自己就是一种显示后端。
            // 本地不建窗口，统一 -display none（不指定时 QEMU 会默认挑 GTK，
            // 在后台服务里多开一个窗口）。
            //
            // GL 只能由 -spice gl=on 提供：它会在每块图形控制台上注册自己的
            // GL 上下文（qemu_console_set_display_gl_ctx）和 GL 显示监听器
            // （display_listener_gl_ops），virtio-gpu-gl 的 dpy_gl_scanout 才
            // 能送到 spice-server。
            // 不能再叠加 -display egl-headless,gl=on：egl-headless 会先占用
            // 控制台的 GL 上下文，spice 随后 qemu_console_set_display_gl_ctx()
            // 直接以 "The console already has an OpenGL context." 退出；而不带
            // gl 的 -spice 只注册 2D 监听器，GL 扫描输出被静默丢弃，SPICE
            // 客户端永远收不到画面。
            //
            // QXL 是 2D/3D 半虚拟显卡，画面由 spice-server 通过 QXL 命令直接
            // 取走，不需要 QEMU 侧 GL（带上 gl=on 反而会多跑一次 error_fatal
            // 的 egl_init，初始化失败就整个 VM 起不来），因此只有 virtio-gpu-gl
            // 才请求 gl=on；未编入 OpenGL（USE_VIRGL=false）的引擎里 -spice
            // 不认识 gl= 参数，传了会以 "Invalid parameter 'gl'" 退出，所以
            // 还要看 BuildFeatures.virgl()。
            String vga = getMachine().getVga();
            boolean glGpu = vga != null && vga.startsWith("virtio-gpu-gl");
            addArgs(paramsList, displayArg(context, "SPICE", "-display none"));
            addSpiceOptions(context, paramsList, glGpu && BuildFeatures.virgl());
            // 没有本地窗口，monitor/serial/parallel 通过 TCP 暴露给 nc 模块
            addConsoleTcpOptions(context, paramsList);
        } else {
            // gtk 允许多窗口
            if (!gtk) {
                addConsoleTcpOptions(context, paramsList);
            }
            if (gtk) {
                // GTK4 Android 后端（由 activity 侧的 LimboGtk 初始化）。
                // 默认全屏铺满整个屏幕，并按等比缩放铺满可用区域（zoom-to-fit）。
                // 设置里打开“显示 GTK 内置菜单”后改为 full-screen=off，
                // GTK 才会在窗口内显示 QEMU 自带的菜单栏。
                String fullScreen = LimboSettingsManager.getGtkShowMenubar(context)
                        ? "off" : "on";
                addArgs(paramsList, displayArg(context, "GTK", "-display gtk")
                        + getDisplayGLOption() + ",full-screen=" + fullScreen + ",zoom-to-fit=on");
                // GTK 分支不走 addConsoleTcpOptions，这里单独补 debug 串口日志。
                addDebugSerialLog(context, paramsList);
            } else if (agl) {
                // AGL (Android Graphics Layer): LimboAglActivity hands its
                // Surface to the backend through nativeAglSetSurface(), and the
                // touch/keyboard events go through nativeAglPointer/Scroll/Key.
                // The backend enables OpenGL itself (agl_display_early_init()),
                // so it must not get the ,gl=on option here.
                addArgs(paramsList, displayArg(context, "AGL", "-display agl"));
            } else {
                // SDL 后端必须加 show-cursor=on：客户机装上真正的 GPU/KMS 驱动后，
                // 合成器改用 DRM 硬件光标平面，不再把光标画进帧缓冲，
                // 内核驱动通过 virtio-gpu 的 UPDATE_CURSOR 通知 QEMU，
                // hw/display/virtio-gpu.c 调用 dpy_cursor_define()，
                // ui/sdl2.c 的 sdl_mouse_define() 再用 SDL_CreateColorCursor()
                // 造一个客户机光标；而 Android 的 SDL 视频后端没有实现光标接口
                // （jni/SDL2/src/video/android 下没有任何 Cursor 实现），
                // guest_sprite 为空，且 sdl_hide_cursor() 已经把宿主机指针关掉
                // （SDL_ShowCursor(SDL_DISABLE) + 相对鼠标模式），于是屏幕上
                // 一个指针都不剩。show-cursor=on 会让 sdl_hide_cursor()/
                // sdl_show_cursor() 直接 return，QEMU 完全不碰宿主机指针，
                // Android 自己的指针始终可见（该选项自 QEMU 6.0 起替代已删除的
                // -show-cursor，见 qemu-options.hx 的 "sdl[,gl=on|core|es|off]"
                // "[,grab-mod=<mod>][,show-cursor=on|off]"）。
                //
                // GL 显式要 ES profile（gl=es）：Android 的 libEGL 只有 GLES，
                // 而 gl=on 会让 SDL 先按桌面 CORE profile + 版本 4.6 建上下文。
                // 驱动通常直接回 EGL_BAD_MATCH，SDK 只能逐级退化；一旦退化出的
                // 上下文与 vrend 的假设不一致，vrend 在 vrend_add_formats()
                // 探测格式时拿到的 epoxy GL 入口就是 NULL，blr 到地址 0
                // （logcat 里 libvirglrenderer.so 的 pc=0 SIGSEGV，栈为
                // virgl_renderer_init -> vrend_renderer_init ->
                // vrend_build_format_list_common -> vrend_add_formats）。
                addArgs(paramsList, displayArg(context, "SDL", "-display sdl,show-cursor=on")
                        + getSDLDisplayGLOption());
            }
        }

        if (getMachine().getKeyboard() != null) {
            addArgs(paramsList, DeviceOptions.argsFor(context, DeviceOptions.FILE_KEYBOARD,
                    getMachine().getKeyboard()));
        }

        if (getMachine().getMouse() != null) {
            addArgs(paramsList, DeviceOptions.argsFor(context, DeviceOptions.FILE_MOUSE,
                    getMachine().getMouse()));
        }
        // FreshingAir: 在后面的位置加 USB 控制器，
        // 会被 usb-tablet “忽略”，故而找不到控制器
        // 挪到前面，让 usb-tablet 识别
        addUSBController(context, paramsList);
    }

    /**
     * 通过 TCP (server,nowait) 暴露 monitor/serial/parallel，这样 nc 模块可以
     * 连接查看控制台。使用 raw tcp（非 telnet）不会打开 SDL 窗口，避免 SDL
     * 多窗口限制。
     */
    private void addConsoleTcpOptions(Context context, ArrayList<String> paramsList) {
        paramsList.add("-monitor");
        paramsList.add("tcp:127.0.0.1:" + Config.monitorPort + ",server,nowait");

        if (Config.debug) {
            // debug 构建：串口既给 nc 控制台，又把收发内容镜像到文件。
            addDebugSerialLog(context, paramsList);
        } else {
            paramsList.add("-serial");
            paramsList.add("tcp:127.0.0.1:" + Config.serialPort + ",server,nowait");
        }

        paramsList.add("-parallel");
        paramsList.add("tcp:127.0.0.1:" + Config.parallelPort + ",server,nowait");
    }

    /**
     * 把 guest 的串口 0 输出同时写进应用私有目录，只对 debug 构建生效。
     *
     * <p>用来抓 UEFI / 内核启动阶段的异常输出，例如 EDK2 打印的
     * {@code Synchronous Exception} 后面还有 ESR / FAR / ELR 和寄存器现场，
     * 这些在 VNC / SDL 下都看不到。release 构建直接返回，不会产生该文件，
     * 行为与原来完全一致。
     *
     * <p>用 {@code chardev socket} 的 {@code logfile=} 而不是
     * {@code -serial file:...}：nc 控制台还要连同一个串口，socket chardev 能
     * 同时做服务端和文件镜像。{@code logappend=off} 让每次启动虚拟机重新写，
     * 避免把上一次的日志混进来。
     *
     * <p>文件位置：{@code /data/data/<包名>/files/serial.log}，debug 包可直接
     * 用 {@code adb shell run-as com.freshingair.limbo cat files/serial.log} 取走。
     */
    private void addDebugSerialLog(Context context, ArrayList<String> paramsList) {
        if (!Config.debug) {
            return;
        }
        File logFile = new File(context.getFilesDir(), "serial.log");
        Log.i(TAG, "串口日志（debug）：" + logFile);
        paramsList.add("-chardev");
        paramsList.add("socket,id=limboSerial,host=127.0.0.1,port=" + Config.serialPort
                + ",server=on,wait=off,logfile=" + logFile + ",logappend=off");
        paramsList.add("-serial");
        paramsList.add("chardev:limboSerial");
    }

    /**
     * SPICE 服务端输出（{@code -spice}）。
     *
     * <p>spice-server 会把 QXL 显卡的帧缓冲编码后发给 SPICE 客户端
     * （remote-viewer / virt-viewer 等）。默认只监听 127.0.0.1，避免把未加密的
     * 远程控制端口暴露到局域网；只有用户在设置里打开“允许外部 SPICE 连接”
     * 时才绑定 0.0.0.0。密码是可选的 ticketing 认证，和 VNC 一样未加密。
     *
     * <p>QEMU 从 6.1 起删掉了 {@code -spice password=}，密码只能写成
     * {@code password-secret=<id>} 并引用一个 {@code -object secret}。这里用
     * base64 传密码，避免密码里的逗号/空格把 QEMU 的选项分隔符弄坏。
     *
     * @param gl 是否启用 QEMU 的 SPICE GL 扫描输出（{@code gl=on}）。只有
     *           virtio-gpu-gl 需要；QXL 的画面由 spice-server 自己取走。
     *           引擎没编 OpenGL 时不能传（-spice 不认识该参数）。
     */
    private void addSpiceOptions(Context context, ArrayList<String> paramsList, boolean gl) {
        boolean external = LimboSettingsManager.getEnableExternalSPICE(context);
        boolean usePassword = LimboSettingsManager.getSPICEEnablePassword(context);
        String password = LimboSettingsManager.getSPICEPass(context);

        StringBuilder spice = new StringBuilder();
        spice.append("port=").append(Config.defaultSPICEPort);
        spice.append(",addr=").append(external ? "0.0.0.0" : Config.defaultSPICEHost);
        if (usePassword && password != null && !password.isEmpty()) {
            // ticketing 认证：客户端可填任意用户名 + 该密码
            final String secretId = "limbo-spice-pass";
            String encoded = Base64.encodeToString(
                    password.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            paramsList.add("-object");
            paramsList.add("secret,id=" + secretId + ",data=" + encoded + ",format=base64");
            spice.append(",password-secret=").append(secretId);
        } else {
            if (external) {
                Log.w(TAG, "SPICE is bound to all interfaces without a password");
            }
            spice.append(",disable-ticketing=on");
        }
        if (gl) {
            spice.append(",gl=on");
        }

        paramsList.add("-spice");
        paramsList.add(spice.toString());
    }

    /**
     * virtio-gpu-gl-pci 只有在显示后端启用 OpenGL 时才能工作：
     * 否则 QEMU 在设备 realize 时会中止，报
     * "The display backend does not have OpenGL support enabled"
     * (hw/display/virtio-gpu-gl.c)。因此该选项与显示后端一起提供，
     * 而不是留给机器的 extra params。AGL 后端自己会打开 OpenGL。
     *
     * @return 当机器使用 VirGL (GL) virtio-gpu 设备时返回 ",gl=on"，否则返回空字符串
     */
    @NonNull private String getDisplayGLOption() {
        String vga = getMachine().getVga();
        return (vga != null && vga.startsWith("virtio-gpu-gl")) ? ",gl=on" : "";
    }

    /**
     * SDL 后端的 GL 选项。与 GTK（自己用 Android 适配的 egl_init() 建 GLES3
     * 上下文）不同，SDL 会按这里给的 profile 去建上下文，所以 Android 上必须
     * 显式要 ES profile：{@code gl=on} 先请求桌面 CORE profile + 4.6，Android
     * 的 libEGL 没有桌面 GL，只能 EGL_BAD_MATCH 再逐级退化；退化出的上下文和
     * vrend 的假设不一致时，vrend 探测格式拿到的 epoxy GL 入口为 NULL，blr
     * 到地址 0（libvirglrenderer.so 里 pc=0 的 SIGSEGV）。
     *
     * @return 当机器使用 VirGL (GL) virtio-gpu 设备时返回 ",gl=es"，否则返回空字符串
     */
    @NonNull private String getSDLDisplayGLOption() {
        String vga = getMachine().getVga();
        return (vga != null && vga.startsWith("virtio-gpu-gl")) ? ",gl=es" : "";
    }

    /**
     * 添加高级选项：USB 控制器以及用户自定义 extra params。
     */
    private void addAdvancedOptions(ArrayList<String> paramsList) {
        String extra = getMachine().getExtraParams();
        if (extra != null && !extra.trim().isEmpty()) {
            String[] paramsTmp = extra.split(" ");
            paramsList.addAll(Arrays.asList(paramsTmp));
        }
    }

    /**
     * 添加高级设置中选择的 USB 控制器/HID 设备。
     *
     * <p>设备名对应的 QEMU 参数存放在 assets/devices/usb_controllers.*.json，
     * UI 只提供目标引擎中实际编译进去的型号（见 ArchDefinitions#getUsbControllerValues）。
     *
     * <p>{@code usb-kbd} 的参数是 {@code -usb -device usb-kbd}；如果 USB 鼠标
     * 已经启用过 {@code -usb}，这里去掉重复的 {@code -usb}。
     */
    private void addUSBController(Context context, ArrayList<String> paramsList) {
        String usbController = getMachine().getUsbController();
        if (usbController == null)
            return;
        String device = usbController.trim();
        if (device.isEmpty() || "None".equalsIgnoreCase(device))
            return;

        String args = DeviceOptions.argsFor(context, DeviceOptions.usbControllerFile(), device);
        if (args == null) {
            // 兼容旧数据：未知值仍按 -device <name> 处理
            paramsList.add("-device");
            paramsList.add(device);
            return;
        }
        if (paramsList.contains("-usb") && args.contains("-usb")) {
            args = args.replace("-usb", "").trim();
        }
        addArgs(paramsList, args);
    }

    /**
     * 添加音频设备选项。
     */
    private void addAudioOptions(Context context, ArrayList<String> paramsList) {
        String soundCard = getSoundCard();
        if (soundCard == null) {
            return;
        }
        // virtio-sound-pci 的参数已带 streams=1（只保留播放流），见
        // assets/devices/soundcards.json。
        String args = DeviceOptions.argsFor(context, DeviceOptions.FILE_SOUNDCARDS, soundCard);
        if (args == null) {
            paramsList.add("-device");
            paramsList.add(soundCard);
            return;
        }
        addArgs(paramsList, args);
    }

    /**
     * 添加通用选项：-L、QMP、trace、tb-size、realtime/overcommit、rtc。
     */
    private void addGenericOptions(Context context, @NonNull ArrayList<String> paramsList) {
        paramsList.add("-L");
        paramsList.add(LimboApplication.getBasefileDir());
        if (LimboSettingsManager.getEnableQmp(context)) {
            paramsList.add("-qmp");
            if (getQMPAllowExternal()) {
                String qmpParams = "tcp:";
                qmpParams += (":" + Config.QMPPort);
                qmpParams += ",server,nowait";
                paramsList.add(qmpParams);
            } else {
                // 使用 Unix 本地域套接字，仅限本地连接
                String qmpParams = "unix:";
                qmpParams += LimboApplication.getLocalQMPSocketPath();
                qmpParams += ",server,nowait";
                paramsList.add(qmpParams);
            }
        }

        // 启用 tracing 日志
        if (Config.enableTracingLog) {
            paramsList.add("-D");
            paramsList.add(Config.traceLogFile);
            paramsList.add("--trace");
            paramsList.add("events=" + Config.traceEventsFile);
            paramsList.add("--trace");
            paramsList.add("file=" + Config.traceDir);
        }

        if (Config.overrideTbSize) {
            paramsList.add("-tb-size");
            paramsList.add(Config.tbSize); // 不要调大，会崩溃
        }

        if (LimboApplication.getQemuVersion() == QEMU_VERSION_20901) {
            paramsList.add("-realtime");
            paramsList.add("mlock=off");
        } else {
            paramsList.add("-overcommit");
            paramsList.add("mem-lock=off");
        }

        paramsList.add("-rtc");
        paramsList.add("base=localtime");
    }

    /**
     * 添加 CPU 和主板相关选项：-smp、-M、-cpu、-m，以及 ACPI/HPET 禁用。
     */
    private void addCpuBoardOptions(Context context, ArrayList<String> paramsList) {
        //XXX: SMP 对某些 guest OS 不能正常工作，
        // 因此只在 KVM 下启用多核；
        // 普通模拟除非启用 mttcg 否则没有收益，而 mttcg 对 x86 guest 尚不可用。
        if (getMachine().getCpuNum() > 1) {
            paramsList.add("-smp");
            paramsList.add(getMachine().getCpuNum() + "");
        }
        String machineType = getMachineType();
        // henge 只支持 GICv3、不实现 EL3，机型必须选 virt 家族；未指定机型时
        // 用 virt（aarch64-softmmu 的默认机型本来就是它）。"gic-version=3,
        // secure=off" 这类后缀写在使用 henge 时的 accelerators.json 的
        // appendon 里，见 DeviceOptions。
        if ((machineType == null || machineType.equals("Default"))
                && Machine.ACCEL_HENGE.equals(getMachine().getAccelMode())) {
            machineType = "virt";
        }
        if (machineType != null && !machineType.equals("Default")) {
            // 机型对应的 -M 参数及条件后缀来自 assets/devices/machine_types.*.json。
            // 例如 IA-64 的 i8042=off / nvram=<path> 由 JSON 的 append 条件表声明，
            // 其他架构的 JSON 里没有这些后缀，因此不会收到它们。
            String machineParams = DeviceOptions.argsFor(context,
                    DeviceOptions.machineTypesFile(), machineType);
            if (machineParams == null) {
                machineParams = "-M " + machineType;
            }
            machineParams += DeviceOptions.appendFor(context,
                    DeviceOptions.machineTypesFile(), machineType);
            // 加速器要求的机型后缀（如 henge 的 gic-version=3,secure=off）
            // 写在 accelerators.json 对应项的 appendon 里。
            machineParams += DeviceOptions.appendOnFor(context,
                    DeviceOptions.FILE_ACCELERATORS,
                    ArchDefinitions.accelLabelFor(getMachine().getAccelMode()), "machine");
            addArgs(paramsList, machineParams);
        }

        // HP 工作站型号 (hp-i2000 / hp-zx2000 / hp-zx6000) 硬性要求
        // 它们自己的 CPU (merced-800 / mckinley-900 / madison-1500)，
        // 拒绝 -cpu 覆盖，因此对它们绝不要传用户选择的 CPU；
        // QEMU 会使用机器默认 CPU。
        boolean isHpMachine = machineType != null && machineType.startsWith("hp-");

        // CPU 型号对应的 -cpu 参数及条件后缀来自 assets/devices/cpu.*.json。
        // 例如 x86 的 disableTSC 后缀（Default 型回退到 qemu32,-tsc）只写在
        // cpu.x86.json 里，其他架构的 CPU 列表不会收到 -tsc。
        String cpu = getMachine().getCpu();
        String cpuArgs = null;
        if (!isHpMachine && cpu != null) {
            String cpuParams = DeviceOptions.argsFor(context, DeviceOptions.cpuFile(), cpu);
            if (cpuParams == null) {
                cpuParams = "-cpu '" + cpu + "'"; // XXX: cpu 名称含空格时需要加引号
            }
            cpuParams += DeviceOptions.appendFor(context, DeviceOptions.cpuFile(), cpu);
            if (!cpuParams.trim().isEmpty()) {
                cpuArgs = cpuParams;
            }
        }

        // ACPI/HPET 禁用是 x86 独有的概念。QEMU 9.0 移除了 -no-acpi/-no-hpet
        // 开关，改为机器属性（acpi=off / hpet=off）；这些属性只存在于 x86 机器上，
        // 因此其他目标（ia64、arm 等）完全不能收到它们。
        if (LimboApplication.arch == Config.Arch.x86 || LimboApplication.arch == Config.Arch.x86_64) {
            if (getMachine().getDisableAcpi() != 0) {
                if (LimboApplication.getQemuVersion() >= 90000) {
                    paramsList.add("-machine");
                    paramsList.add("acpi=off");
                } else {
                    paramsList.add("-no-acpi");
                }
            }
            if (getMachine().getDisableHPET() != 0) {
                if (LimboApplication.getQemuVersion() >= 90000) {
                    paramsList.add("-machine");
                    paramsList.add("hpet=off");
                } else {
                    paramsList.add("-no-hpet");
                }
            }
        }

        if (!isHpMachine && cpuArgs != null) {
            addArgs(paramsList, cpuArgs);
        }

        paramsList.add("-m");
        paramsList.add(getMachine().getMemory() + "");

        // Gunyah (aarch64) guest 不能收到 ALS 参考选项
        // "-M virt,confidential-guest-support=prot0" 和
        // "-object arm-confidential-guest,id=prot0,swiotlb-size=256M"。
        // 本应用构建的 QEMU（v11.0.0 加上
        // patches/qemu-v11.0.0-gunyah-gzvm-accel.patch）没有实现该对象：
        // 它的 swiotlb 缓冲区是加速器状态的内部字段
        // (GUNYAHState.swiotlb_size，在 gunyah_init() 中用默认值填充)，
        // 而 gunyah 代码路径由加速器自身选择 (gunyah_enabled())。
        // QEMU 会用 error_fatal 拒绝未知的 "-object" -> 在 qemu_init()
        // 运行期间 exit(1)，导致 VM 在启动前就中止。
    }


    /**
     * 添加加速器选项。
     *
     * <p>注意：加速器选项放在 extra params 之后添加，因为 QEMU 只认第一个
     * 同名选项，这样 extra params 无法覆盖它。
     */
    private void addAccelerationOptions(Context context, @NonNull ArrayList<String> paramsList) {

        // XXX: 我们在 extra params 之后添加加速器选项，
        // 因为 QEMU 只应用该选项的第一个实例，
        // 这样 extra params 无法覆盖它。
        String accelMode = getMachine().getAccelMode();
        // 加速器名称、参数与末尾追加规则（如 TCG 的 thread=multi/single）
        // 全部来自 assets/devices/accelerators.json
        String accelLabel = ArchDefinitions.accelLabelFor(accelMode);
        String args = DeviceOptions.argsFor(context, DeviceOptions.FILE_ACCELERATORS, accelLabel);
        if (args == null) {
            paramsList.add("-accel");
            if (Machine.ACCEL_KVM.equals(accelMode)) {
                paramsList.add("kvm");
            } else if (Machine.ACCEL_GUNYAH.equals(accelMode)) {
                paramsList.add("gunyah");
            } else if (Machine.ACCEL_GZVM.equals(accelMode)) {
                paramsList.add("gzvm");
            } else if (Machine.ACCEL_HENGE.equals(accelMode)) {
                paramsList.add("henge");
            } else {
                paramsList.add(getMachine().getEnableMTTCG() != 0
                        ? "tcg,thread=multi"
                        : "tcg,thread=single");
            }
            return;
        }
        args += DeviceOptions.appendFor(context, DeviceOptions.FILE_ACCELERATORS, accelLabel);
        addArgs(paramsList, args);
    }

    /**
     * 获取机器类型。对于 x86/x86_64，如果未设置则默认 "pc"。
     */
    private String getMachineType() {
        String machineType = getMachine().getMachineType();
        if ((LimboApplication.arch == Config.Arch.x86 || LimboApplication.arch == Config.Arch.x86_64)
                && machineType == null) {
            machineType = "pc";
        }
        return machineType;
    }

    /**
     * 添加网络选项：-net user/tap/none 以及 -net nic。
     */
    private void addNetworkOptions(Context context, ArrayList<String> paramsList) throws Exception {

        String network = getNetCfg();
        if (network != null) {
            paramsList.add("-net");
            switch (network) {
                case "user":
                    StringBuilder netParams = new StringBuilder(network);
                    String hostFwd = getHostFwd();
                    if (hostFwd != null) {

                        //hostfwd=[tcp|udp]:[hostaddr]:hostport-[guestaddr]:guestport{,hostfwd=...}
                        // 示例：将 guest 22 端口转发到 host 2222 端口：
                        // hostfwd=tcp::2222-:22
                        if (hostFwd.startsWith("hostfwd")) {
                            throw new Exception("Invalid format for Host Forward, should be: tcp:hostport1:guestport1,udp:hostport2:questport2,...");
                        }
                        String[] hostFwdParams = hostFwd.split(",");
                        for (String hostFwdParam : hostFwdParams) {
                            netParams.append(",");
                            String[] hostfwdparam = hostFwdParam.split(":");
                            netParams.append("hostfwd=").append(hostfwdparam[0]).append("::").append(hostfwdparam[1]).append("-:").append(hostfwdparam[2]);
                        }
                    }
                    paramsList.add(netParams.toString());
                    break;
                case "tap":
                    paramsList.add("tap,vlan=0,ifname=tap0,script=no");
                    break;
                case "none":
                    paramsList.add("none");
                    break;
                default:
                    // 未知接口
                    paramsList.add("none");
                    break;
            }
        }

        String networkCard = getNicCard();
        if (networkCard != null) {
            // 网卡参数（含 -net nic）来自 assets/devices/nic_cards.*.json
            String nicArgs = DeviceOptions.argsFor(context, DeviceOptions.nicFile(), networkCard);
            if (nicArgs == null) {
                // 兼容旧数据：未知网卡仍按旧的 -net nic 形式拼接
                StringBuilder nicParams = new StringBuilder("-net nic");
                if ("tap".equals(network))
                    nicParams.append(",vlan=0");
                if (!networkCard.equals("Default"))
                    nicParams.append(",model=").append(networkCard);
                nicArgs = nicParams.toString();
            } else if ("tap".equals(network)) {
                nicArgs += ",vlan=0";
            }
            addArgs(paramsList, nicArgs);
        }
    }

    /**
     * 获取主机端口转发配置，仅在 User 网络模式下有效。
     */
    private String getHostFwd() {
        if (getMachine().getNetwork().equals("User")) {
            if (getMachine().getHostFwd() != null && !getMachine().getHostFwd().isEmpty())
                return getMachine().getHostFwd();
        }
        return null;
    }

    /**
     * 获取网卡型号，网络为 None 时返回 null。
     */
    private String getNicCard() {
        if (getMachine().getNetwork() == null || getMachine().getNetwork().equals("None")) {
            return null;
        } else if (getMachine().getNetwork().equals("User")) {
            return getMachine().getNetworkCard();
        } else if (getMachine().getNetwork().equals("TAP")) {
            return getMachine().getNetworkCard();
        }
        return null;
    }

    /**
     * 获取网络配置类型：none/user/tap。
     */
    private String getNetCfg() {
        if (getMachine().getNetwork() == null || getMachine().getNetwork().equals("None")) {
            return "none";
        } else if (getMachine().getNetwork().equals("User")) {
            return "user";
        } else if (getMachine().getNetwork().equals("TAP")) {
            return "tap";
        }
        return null;
    }

    /**
     * 添加显卡选项。
     *
     * <p>virtio-gpu 系列使用 -device 挂载，并配合 -vga none 避免与主板默认
     * VGA 冲突；virtio-gpu-gl 还会追加 blob/hostmem/venus 属性。
     */
    private void addGraphicsOptions(Context context, ArrayList<String> paramsList) {
        String vga = getMachine().getVga();
        if (vga == null) {
            return;
        }
        // 旧引擎（没有应用 patches/qemu-arm-qxl.patch 的 ARM/AArch64 构建）
        // 里没有 qxl 设备，机器配置中残留的 qxl 值会让 QEMU 报
        // "QXL VGA not available" 并 exit(1)。这种架构上统一退回 std。
        if ((!ArchDefinitions.isQxlAvailable() || !BuildFeatures.spice()) && vga.equals("qxl")) {
            vga = "std";
        }
        // VirGL 没编进引擎时退回非 GL 的 virtio-gpu-pci
        if (vga.startsWith("virtio-gpu-gl") && !BuildFeatures.virgl()) {
            vga = "virtio-gpu-pci";
        }
        // SPICE 的显示通道由 QXL 显卡原生提供（ui/spice-core.c 只接受
        // QXLInstance）；QXL 现在在 x86/x86_64 与 arm/arm64 里都编进来了
        // （configs/devices/arm-softmmu/default.mak 里有 CONFIG_QXL=y）。
        // virtio-gpu 走另一条路径：SPICE 会给它注册一个合成的 QXL 接口，
        // 普通 virtio-gpu 用 2D 更新、virtio-gpu-gl 用 -spice gl=on 的 GL
        // 扫描输出（见 addUIOptions），因此用户显式选择 virtio-gpu* 时保留
        // 其选择；其余本地显卡（Default/std/cirrus/ati/...）统一落到 qxl-vga。
        if ("SPICE".equals(ArchDefinitions.resolveUI(getMachine().getUI()))) {
            if (ArchDefinitions.isQxlAvailable()) {
                if (!vga.startsWith("virtio-gpu")) {
                    vga = "qxl";
                }
            } else if (!vga.startsWith("virtio-gpu")
                    && (vga.equals("Default") || vga.equals("nographic"))) {
                vga = "std";
            }
        }
        if (vga.equals("Default")) {
            // 不做任何事
            return;
        }
        if (vga.equals("nographic")) {
            paramsList.add("-nographic");
            return;
        }
        // 显卡对应的参数（含 -vga / -device）与条件后缀（virtio-gpu-gl 的
        // blob/hostmem/venus）全部来自 assets/devices/vga.*.json
        String args = DeviceOptions.argsFor(context, DeviceOptions.vgaFile(), vga);
        if (args == null) {
            // 兼容旧数据：未知显卡值仍按 -vga <name> 处理
            paramsList.add("-vga");
            paramsList.add(vga);
            return;
        }
        args += DeviceOptions.appendFor(context, DeviceOptions.vgaFile(), vga);
        // DXVK 版本（设置页的“DXVK 版本”）：只有 vmvga 认这个属性。
        // 关掉 3D 的 vmvga-2d 不加，免得命令行里出现无意义的版本号。
        if (args.contains("-device vmvga") && !args.contains("3d=off")
                && !args.contains("dxvk-version=")) {
            String dxvkVersion = LimboSettingsManager.getDxvkVersion(context);
            if (DxvkVersions.isExplicit(dxvkVersion)
                    && !DxvkVersions.sonameSuffix(dxvkVersion).isEmpty()) {
                args = args.replace("-device vmvga",
                        "-device vmvga,dxvk-version=" + dxvkVersion);
                if (Config.debug) {
                    Log.d(TAG, "VMVGA: requesting DXVK " + dxvkVersion
                            + " (libdxvk_d3d9_"
                            + DxvkVersions.sonameSuffix(dxvkVersion) + ".so)");
                }
            }
        }
        // Debug 构建自动打开 vmvga 的设备级调试轨迹（VMVGA-* 行），
        // 便于排查 Win7/VMware 驱动下的黑屏问题；Release 保持静默。
        if (Config.debug && args.contains("-device vmvga")
                && !args.contains("debug=on")) {
            args = args.replace("-device vmvga", "-device vmvga,debug=on");
        }
        addArgs(paramsList, args);
    }

    /**
     * 添加启动选项：-boot、-kernel、-initrd、-append。
     */
    private void addBootOptions(Context context, ArrayList<String> paramsList) {
        // 启动设备对应的 -boot 参数来自 assets/devices/boot_devices.json
        String boot = getMachine().getBootDevice();
        String bootArgs = null;
        if (boot != null && !boot.equals("Default")
                && LimboApplication.arch != Config.Arch.arm
                && LimboApplication.arch != Config.Arch.arm64) {
            bootArgs = DeviceOptions.argsFor(context, DeviceOptions.FILE_BOOT_DEVICES, boot);
        }
        if (bootArgs != null) {
            addArgs(paramsList, bootArgs);
        } else if (getBootDevice() != null) {
            paramsList.add("-boot");
            paramsList.add(getBootDevice());
        }

        String kernel = getKernel();
        if (kernel != null && !kernel.isEmpty()) {
            paramsList.add("-kernel");
            paramsList.add(kernel);
        }

        String initrd = getInitRd();
        if (initrd != null && !initrd.isEmpty()) {
            paramsList.add("-initrd");
            paramsList.add(initrd);
        }

        if (getMachine().getAppend() != null && !getMachine().getAppend().isEmpty()) {
            paramsList.add("-append");
            paramsList.add(getMachine().getAppend());
        }
    }

    /**
     * 获取 -boot 参数值。ARM/ARM64 不适用，返回 null。
     */
    @Nullable private String getBootDevice() {
        if (LimboApplication.arch == Config.Arch.arm || LimboApplication.arch == Config.Arch.arm64) {
            return null;
        } else if (getMachine().getBootDevice().equals("Default")) {
            return null;
        } else if (getMachine().getBootDevice().equals("CDROM")) {
            return "d";
        } else if (getMachine().getBootDevice().equals("Floppy")) {
            return "a";
        } else if (getMachine().getBootDevice().equals("Hard Disk")) {
            return "c";
        }
        return null;
    }

    /**
     * 添加 "-bios" 选项。如果用户在 BIOS 下拉框选择了固件（存储在 machine 中的
     * assets/roms 文件名），则使用该文件；否则使用应用 assets 中附带的 SeaBIOS。
     * SeaBIOS 回退仅适用于 x86/x86_64（以及 IA-64）机器：在 ARM 板上 "-bios"
     * 要么被忽略（Cortex-M 板 microbit、lm3s*、netduino* 只从 "-kernel" 加载固件），
     * 要么被当作地址 0 处的第一条指令源加载（raspi/vexpress/aspeed/cubieboard/orangepi），
     * 此时 x86 blob 会被当作固件执行。
     */
    private void addBIOSOption(ArrayList<String> paramsList) {
        Machine machine = getMachine();
        String bios = machine != null ? machine.getBios() : null;
        if (bios != null && !bios.isEmpty() && !bios.equals("None")) {
            // 用户从 BIOS 下拉框选择的固件
            File biosFile = new File(bios);
            if (!biosFile.isAbsolute()) {
                biosFile = new File(LimboApplication.getBasefileDir() + bios);
            }
            if (biosFile.exists()) {
                paramsList.add("-bios");
                paramsList.add(biosFile.getAbsolutePath());
                return;
            }
            Log.w(TAG, "BIOS file not found: " + biosFile.getPath());
            return;
        }
        // SeaBIOS 是 x86 固件：绝不要在 ARM 上回退到它。那里读取 "-bios" 的板子
        // 会把它当作 reset/boot 固件加载，而 Cortex-M 板则完全忽略它 ——
        // 这两种情况下给它们 bios-256k.bin 只会掩盖没有可用固件的事实。
        if (LimboApplication.arch == Config.Arch.arm
                || LimboApplication.arch == Config.Arch.arm64) {
            return;
        }
        // QEMU 10.x 在 PC 机器上默认使用 bios-256k.bin；bios.bin 是
        // 作为回退保留的旧版 128K SeaBIOS。
        String[] biosCandidates = {"bios-256k.bin", "bios.bin"};
        for (String biosFile : biosCandidates) {
            File biosF = new File(LimboApplication.getBasefileDir() + biosFile);
            if (biosF.exists()) {
                paramsList.add("-bios");
                paramsList.add(biosF.getAbsolutePath());
                return;
            }
        }
    }

    /** 获取 initrd 路径，并编码 document file path。 */
    private String getInitRd() {
        return FileUtils.encodeDocumentFilePath(getMachine().getInitRd());
    }

    /** 获取 kernel 路径，并编码 document file path。 */
    private String getKernel() {
        return FileUtils.encodeDocumentFilePath(getMachine().getKernel());
    }

    /** 获取驱动器文件路径，None 返回 null，否则编码。 */
    public String getDriveFilePath(String driveFilePath) {
        String imgPath = driveFilePath;
        if (imgPath == null || imgPath.equals("None"))
            return null;
        imgPath = FileUtils.encodeDocumentFilePath(imgPath);
        return imgPath;
    }

    /** 判断镜像是否为 raw 格式（.img/.raw）。 */
    private boolean isRawImage(String imagePath) {
        if (imagePath == null)
            return false;
        String lower = imagePath.toLowerCase(Locale.US);
        return lower.endsWith(".img") || lower.endsWith(".raw");
    }

    /**
     * 解析 -drive if= 接口。null/空 回退到 "ide"（QEMU 默认总线），
     * 与之前未暴露 per-drive 接口时行为一致。
     */
    @NonNull private String resolveDriveInterface(String iface) {
        if (iface == null || iface.trim().isEmpty())
            return "ide";
        return iface;
    }

    /**
     * 解析 -drive format=。null/空/"auto" 保持旧行为：
     * 硬盘只有 raw 镜像才用 "raw"（否则自动检测），CD-ROM 始终用 "raw"。
     * 用户设置的任何具体格式都原样使用。
     *
     * @param explicit 存储的 per-drive 格式（未设置时为 null）
     * @param path     镜像文件路径（用于 raw 检测）
     * @param isDisk   true 表示硬盘，false 表示 CD-ROM
     */
    @Nullable
    private String resolveDriveFormat(String explicit, String path, boolean isDisk) {
        if (explicit == null || explicit.trim().isEmpty() || explicit.equals("auto")) {
            return isDisk ? (isRawImage(path) ? "raw" : null) : "raw";
        }
        return explicit;
    }

    /**
     * 解析 -drive cache=。用户设置的 per-drive 值原样使用；
     * null/空 回退到全局 cache 设置（用户选择 "default" 时该值已为 null）。
     */
    private String resolveDriveCache(String explicit, String fallback) {
        if (explicit != null && !explicit.trim().isEmpty()) {
            return explicit.trim();
        }
        return fallback;
    }

    /**
     * 以统一的 "-drive" 参数形式输出所有存储设备
     * （HDA..HDD、CDROM、FDA/FDB、SD 卡以及共享文件夹）。
     */
    public void addDrives(ArrayList<String> paramsList) {
        // 全局回退 cache 模式，来自设置（"default"/空 -> 不添加 cache=）。
        String globalCache = LimboSettingsManager.getDiskCache(LimboApplication.getInstance());
        if (globalCache == null || globalCache.equals("default"))
            globalCache = null;

        // 硬盘 HDA..HDD。if= 来自机器的 per-drive 接口
        //（null/空 -> "ide"，QEMU 默认）。format= 来自机器的 per-drive 格式
        //（设置时），否则使用旧的 auto/raw 检测。cache= 来自机器的 per-drive
        // cache（用户设置时），否则回退到全局 disk-cache 设置。
        // HP 工作站型号 (hp-i2000 / hp-zx2000 / hp-zx6000) 只通过
        // IFB (82468GX) / CMD649 IDE 控制器连接板载存储；
        // 其固件从 IDE 启动，-drive if=scsi 会落到固件无法读取的
        // PCI SCSI HBA (isp12160 / lsi53c895a) 上。因此对它们强制 IDE，
        // 无论配置的 per-drive 接口是什么（VPC 型号继续使用 LSI 板载 SCSI）。
        // 注意 hp-zx2000：其 EFI 固件只枚举主 IDE 通道，
        // 因此只有 index=0/1 的介质对它可见 —— 在该机器上从 CD 启动时，
        // 请让 HDA/HDB 空闲（或不使用）。
        final Machine machine = getMachine();
        final boolean isHp = getMachineType() != null && getMachineType().startsWith("hp-");

        String ifaceHda = isHp ? "ide" : resolveDriveInterface(machine.getHdaInterface());
        String ifaceHdb = isHp ? "ide" : resolveDriveInterface(machine.getHdbInterface());
        String ifaceHdc = isHp ? "ide" : resolveDriveInterface(machine.getHdcInterface());
        String ifaceHdd = isHp ? "ide" : resolveDriveInterface(machine.getHddInterface());

        String pathHda = getDriveFilePath(machine.getHdaImagePath());
        String pathHdb = getDriveFilePath(machine.getHdbImagePath());
        String pathHdc = getDriveFilePath(machine.getHdcImagePath());
        String pathHdd = getDriveFilePath(machine.getHddImagePath());

        String fmtHda = resolveDriveFormat(machine.getHdaFormat(), pathHda, true);
        String fmtHdb = resolveDriveFormat(machine.getHdbFormat(), pathHdb, true);
        String fmtHdc = resolveDriveFormat(machine.getHdcFormat(), pathHdc, true);
        String fmtHdd = resolveDriveFormat(machine.getHddFormat(), pathHdd, true);

        String cacheHda = resolveDriveCache(machine.getHdaCache(), globalCache);
        String cacheHdb = resolveDriveCache(machine.getHdbCache(), globalCache);
        String cacheHdc = resolveDriveCache(machine.getHdcCache(), globalCache);
        String cacheHdd = resolveDriveCache(machine.getHddCache(), globalCache);

        addDrive(paramsList, "0", ifaceHda, "disk", null, pathHda, fmtHda, cacheHda);
        addDrive(paramsList, "1", ifaceHdb, "disk", null, pathHdb, fmtHdb, cacheHdb);
        addDrive(paramsList, "2", ifaceHdc, "disk", null, pathHdc, fmtHdc, cacheHdc);
        addDrive(paramsList, "3", ifaceHdd, "disk", null, pathHdd, fmtHdd, cacheHdd);

        // CDROM 使用 machine.getCDInterface()。接口按配置使用
        //（null/空 通过 resolveDriveInterface 回退到 QEMU 默认），
        // 例如 IA-64 启动介质用 "scsi"。
        String cdInterface = isHp ? "ide" : resolveDriveInterface(machine.getCDInterface());
        String cdPath = getDriveFilePath(machine.getCdImagePath());
        addDrive(paramsList, null,
                cdInterface, "cdrom", null,
                cdPath, resolveDriveFormat(machine.getCDFormat(), cdPath, false), null);

        // 软驱 FDA/FDB
        if (Config.enableEmulatedFloppy) {
            addDrive(paramsList, "0", "floppy", null, null,
                    getDriveFilePath(machine.getFdaImagePath()), null, null);
            addDrive(paramsList, "1", "floppy", null, null,
                    getDriveFilePath(machine.getFdbImagePath()), null, null);
        }

        // SD 卡：-drive if=none,id=sd0 与 sd-card 设备配对
        if (Config.enableEmulatedSDCard) {
            String sdImagePath = getDriveFilePath(machine.getSdImagePath());
            if (sdImagePath != null) {
                paramsList.add("-device");
                paramsList.add("sd-card,drive=sd0,bus=sd-bus");
                addDrive(paramsList, null, "none", null, "sd0", sdImagePath, null, null);
            }
        }

        // 共享文件夹作为虚拟 FAT 驱动器挂载
        if (Config.enableSharedFolder) {
            String sharedFolderPath = getDriveFilePath(machine.getSharedFolderPath());
            if (sharedFolderPath != null) {
                addDrive(paramsList, "3", "ide", "disk", null,
                        "fat:rw:" + sharedFolderPath, "raw", null);
            }
        }
    }

    /**
     * 向 paramsList 追加单个 "-drive" 参数。所有存储设备都通过该辅助方法，
     * 以保持 QEMU 命令行统一。
     *
     * @param index 总线索引 ("0".."3")，if=none（SD 卡）时为 null
     * @param iface 接口：ide、scsi、virtio、floppy、none、...
     * @param media 介质类型：disk、cdrom 或 null
     * @param id    drive id（用于 if=none 的驱动器，如 sd0）
     * @param file  镜像文件路径，或共享文件夹的 "fat:rw:<dir>"
     * @param format 强制格式 (raw)，null 表示自动检测
     * @param cache  cache 模式或 null
     */
    private void addDrive(ArrayList<String> paramsList, String index, String iface, String media,
                          String id, String file, String format, String cache) {
        if (file == null || file.trim().isEmpty())
            return;
        StringBuilder param = new StringBuilder(128);
        if (index != null)
            appendDriveField(param, "index", index);
        if (iface != null)
            appendDriveField(param, "if", iface);
        appendDriveField(param, "media", media);
        appendDriveField(param, "id", id);
        appendDriveField(param, "file", file);
        appendDriveField(param, "format", format);
        appendDriveField(param, "cache", cache);
        paramsList.add("-drive");
        paramsList.add(param.toString());
    }

    /** 向 -drive 参数字符串追加一个字段。 */
    private void appendDriveField(StringBuilder param, String field, String value) {
        if (value == null || value.isEmpty())
            return;
        if (param.length() > 0)
            param.append(",");
        param.append(field).append("=").append(value);
    }


    /**
     * 在连接前更改 VNC 密码。
     * 用户也会被提示创建证书。
     *
     * @param vncPassword 要发送给 QEMU 的 VNC 密码
     */
    protected void vncchangepassword(String vncPassword) throws Exception {
        String res = QmpClient.sendCommand(QmpClient.getChangeVncPasswdCommand(vncPassword));
        String desc;
        if (res != null && !res.isEmpty()) {
            JSONObject resObj = new JSONObject(res);
            if (!resObj.equals("") && res.contains("error")) {
                String resInfo = resObj.getString("error");
                if (!resInfo.isEmpty()) {
                    JSONObject resInfoObj = new JSONObject(resInfo);
                    desc = resInfoObj.getString("desc");
                    Log.e(TAG, desc);
                }
            }
        }
    }

    /** 通过 QMP 更换设备介质。 */
    protected String changedev(String dev, String value) {
        String response = QmpClient.sendCommand(QmpClient.getChangeDeviceCommand(dev, value));
        if (Config.debug) {
            Context app = LimboApplication.getInstance();
            String displayDevValue = FileUtils.getFullPathFromDocumentFilePath(value);
            ToastUtils.toastLong(app, Gravity.BOTTOM,
                    app.getString(R.string.ChangedDevice) + ": " + dev + ": " + displayDevValue);
        }
        return response;
    }

    /** 通过 QMP 弹出设备介质。 */
    protected String ejectdev(String dev) {
        String response = QmpClient.sendCommand(QmpClient.getEjectDeviceCommand(dev));
        if (Config.debug) {
            Context app = LimboApplication.getInstance();
            ToastUtils.toastLong(app, Gravity.BOTTOM,
                    app.getString(R.string.EjectedDevice) + ": " + dev);
        }
        return response;
    }


    /**
     * 启动稍后会启动 qemu 进程的服务。
     */
    public void startService() {
        Intent i = new Intent(Config.ACTION_START, null, LimboApplication.getInstance(),
                MachineController.getInstance().getServiceClass());
        Bundle b = new Bundle();
        i.putExtras(b);
        Log.d(TAG, "Starting VM service");
        // API 26+ 对于会调用 startForeground() 的服务（MachineService 会）
        // 要求使用 startForegroundService()。在那里使用 startService()
        // 会受后台服务启动限制影响。
        Context app = LimboApplication.getInstance();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(i);
        } else {
            app.startService(i);
        }
    }

    /**
     * 返回可以用于弹对话框的 Activity。
     *
     * <p>不能用 {@link LimboApplication#getInstance()}（Application Context）弹窗：
     * 应用主题不是 Theme.AppCompat 后代时 {@code MaterialAlertDialogBuilder} 的构造函数
     * 会直接抛出 {@code IllegalArgumentException: The style on this component requires
     * your app theme to be Theme.AppCompat (or a descendant)}；即使主题正确，
     * Application Context 也没有窗口 token，{@code show()} 依旧会抛
     * {@code WindowManager$BadTokenException}。
     *
     * @return 可用的 Activity，没有则返回 null
     */
    @Nullable
    private Activity getDialogActivity() {
        Activity activity = LimboApplication.getCurrentActivity();
        if (activity == null || activity.isFinishing()) {
            return null;
        }
        if (activity.isDestroyed()) {
            return null;
        }
        return activity;
    }

    /**
     * 记录 KVM 启动方式的选择，只会生效一次（避免对话框销毁回调覆盖用户的选择）。
     */
    private void decideKvmRoot(java.util.concurrent.atomic.AtomicBoolean decided,
                               int choice,
                               java.util.concurrent.CountDownLatch latch) {
        if (decided.compareAndSet(false, true)) {
            kvmChoice.set(choice);
            latch.countDown();
        }
    }

    /**
     * 当加速器为 KVM 且当前进程打不开 /dev/kvm 时，询问用户怎么启动。
     *
     * <p>三个选项对应三种取舍：
     * <ul>
     *   <li>{@link #KVM_CHOICE_RELAX}：用 su 把 /dev/kvm 放开给 app 进程，
     *       QEMU 留在 app 进程里跑 —— 唯一能"KVM + GPU 加速"同时成立的组合；</li>
     *   <li>{@link #KVM_CHOICE_ROOT}：VM 跑到 root 子进程里，不动 SELinux，
     *       但子进程是 headless（-display none），用不了 virtio-gpu-gl；</li>
     *   <li>{@link #KVM_CHOICE_NORMAL}：直接进程内启动，由 QEMU 自己报权限错误。</li>
     * </ul>
     *
     * <p>该方法会阻塞调用线程（后台线程），直到用户在对话框上做出选择。
     * 对话框本身在主线程弹出。
     *
     * @return 用户的选择（见上面的常量）
     */
    private int askKvmChoice() {
        // 已经问过（例如重启）就直接复用上次结果
        int cached = kvmChoice.get();
        if (cached != KVM_CHOICE_UNDECIDED) {
            return cached;
        }

        synchronized (kvmChoiceLock) {
            if (kvmChoice.get() == KVM_CHOICE_UNDECIDED) {
                final java.util.concurrent.CountDownLatch latch =
                        new java.util.concurrent.CountDownLatch(1);
                final java.util.concurrent.atomic.AtomicBoolean decided =
                        new java.util.concurrent.atomic.AtomicBoolean(false);

                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    final Activity activity = getDialogActivity();
                    if (activity == null) {
                        // 没有 Activity 时无法弹窗，直接按普通方式启动
                        Log.w(TAG, "No Activity available, skipping KVM dialog");
                        decideKvmRoot(decided, KVM_CHOICE_NORMAL, latch);
                        return;
                    }
                    try {
                        new MaterialAlertDialogBuilder(activity)
                                .setTitle(R.string.kvm_root_dialog_title)
                                .setMessage(R.string.kvm_root_dialog_message)
                                .setCancelable(false)
                                .setPositiveButton(R.string.kvm_root_dialog_relax,
                                        (d, w) -> decideKvmRoot(decided, KVM_CHOICE_RELAX, latch))
                                .setNeutralButton(R.string.kvm_root_dialog_root,
                                        (d, w) -> decideKvmRoot(decided, KVM_CHOICE_ROOT, latch))
                                .setNegativeButton(R.string.kvm_root_dialog_normal,
                                        (d, w) -> decideKvmRoot(decided, KVM_CHOICE_NORMAL, latch))
                                // 例如 Activity 被销毁导致对话框消失时兜底，
                                // 否则 VM 启动线程会一直阻塞在 latch 上
                                .setOnDismissListener(d ->
                                        decideKvmRoot(decided, KVM_CHOICE_NORMAL, latch))
                                .show();
                    } catch (Throwable t) {
                        // 弹窗失败（如无 Activity）时回退到普通启动
                        Log.e(TAG, "Failed to show KVM dialog", t);
                        decideKvmRoot(decided, KVM_CHOICE_NORMAL, latch);
                    }
                });

                try {
                    latch.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    kvmChoice.set(KVM_CHOICE_NORMAL);
                }
            }
        }
        return kvmChoice.get();
    }

    /**
     * 当前（非 root）进程能否打开 /dev/kvm。
     *
     * <p>用 O_RDWR 打开，和 QEMU 自己做的是同一件事，因此这是"KVM 到底能不能用"的
     * 最小判据：文件权限（chmod）和 SELinux（untrusted_app 域 → kvm_device）任意一项
     * 不合格都会失败。
     */
    private static boolean canOpenKvm() {
        try (java.io.RandomAccessFile kvm = new java.io.RandomAccessFile("/dev/kvm", "rw")) {
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * 用 su 把 /dev/kvm 放开给 app 进程，好让 QEMU 留在 app 进程里跑
     * （这样 SDL 的 gl=on / virtio-gpu-gl-pci 的 GPU 加速才保得住）。
     *
     * <p>分两步，能停就停：
     * <ol>
     *   <li>{@code chmod 666 /dev/kvm}：解决文件权限（很多设备是 0600 root:root）；</li>
     *   <li>{@code setenforce 0}：app 所在的 untrusted_app 域默认没有 kvm_device 的
     *       访问规则，只有 SELinux permissive 才放行。注意这会把整机 SELinux 临时降到
     *       permissive（重启后恢复 enforcing），所以只在用户明确选择该选项时执行。</li>
     * </ol>
     *
     * @return app 进程最终能否打开 /dev/kvm
     */
    private static boolean relaxKvmAccess() {
        if (canOpenKvm()) {
            return true;
        }
        if (!RootUtils.hasSu()) {
            return false;
        }
        execAsRoot("chmod 666 /dev/kvm", RELAX_KVM_TIMEOUT_MS);
        if (canOpenKvm()) {
            Log.i(TAG, "/dev/kvm opened after chmod, KVM stays in-process (GL preserved)");
            return true;
        }
        execAsRoot("setenforce 0", RELAX_KVM_TIMEOUT_MS);
        boolean usable = canOpenKvm();
        Log.i(TAG, "/dev/kvm usable after setenforce 0: " + usable);
        return usable;
    }

    /**
     * 启动原生进程。应从后台线程的前台服务中调用，以防止进程被杀。
     *
     * @return 来自原生代码 vm-executor-jni.cpp 的字符串
     */
    public String start() {
        String res = null;
        try {
            String[] params = prepareParams(LimboApplication.getInstance());
            printParams(params);

            // 看门狗绑定的物理核心（KVM 专用）：必须在原生 VM 启动之前下发。
            // root 子进程调不到 JNI，改由启动脚本里的环境变量传递。
            setCpuAffinity(LimboSettingsManager.getWatchdogCpuAffinity(
                    LimboApplication.getInstance()));

            // gunyah/gzvm 会打开 /dev/gunyah 或 /dev/gzvm，在目标设备上
            // 这是 root-only 的：除非当前进程已经是 root，
            // 否则在 root 子进程中运行 VM（通过 app_process 启动独立 JVM）。
            // KVM 同样可能因为 /dev/kvm 权限问题需要 root，此时询问用户。
            String accelMode = getMachine().getAccelMode();
            boolean needsRootAccel = Machine.ACCEL_GUNYAH.equals(accelMode)
                    || Machine.ACCEL_GZVM.equals(accelMode);
            if (needsRootAccel && !RootUtils.isRoot()) {
                // The AGL display paints into a Surface owned by this process,
                // so the VM cannot live in the su/app_process child (that
                // process has no window to render into).  Follow the ALS
                // approach and elevate *this* process through KernelSU, then
                // run QEMU in-process; when that is not available fall back to
                // the (headless) root child process.
                if (isAglDisplay() && grantRootInProcess()) {
                    Log.d(TAG, "Root granted in-process (KernelSU), "
                            + "running the VM in-process for the AGL display");
                } else {
                    if (isAglDisplay()) {
                        ToastUtils.toastLong(LimboApplication.getInstance(),
                                LimboApplication.getInstance().getString(R.string.agl_root_fallback));
                    }
                    return startRootProcess(params);
                }
            }

            // KVM：先看当前进程能不能直接用 /dev/kvm。
            // 注意"root 子进程"和"GPU 加速"是互斥的：root 子进程没有 SDL 窗口，
            // 只能是 -display none，而 virtio-gpu-gl-pci / SDL gl=on 都依赖 app 进程
            // 里的那个窗口。所以打不开 /dev/kvm 时，优先用 su 把 /dev/kvm 放开给
            // app 进程，让 QEMU 留在进程内跑（KVM 与 GPU 加速同时成立）。
            boolean isKvm = Machine.ACCEL_KVM.equals(accelMode);
            if (isKvm && !RootUtils.isRoot() && !canOpenKvm()) {
                int choice = askKvmChoice();
                if (choice == KVM_CHOICE_ROOT) {
                    return startRootProcess(params);
                }
                if (choice == KVM_CHOICE_RELAX && !relaxKvmAccess()) {
                    // 放宽失败（没有 su / 授权被拒）：退回 root 子进程，否则 KVM 用不了，
                    // 代价是没有 GPU 加速（headless 显示后端）。
                    Log.w(TAG, "Could not make /dev/kvm usable, falling back to root VM");
                    ToastUtils.toastLong(LimboApplication.getInstance(),
                            LimboApplication.getInstance().getString(R.string.kvm_relax_failed));
                    return startRootProcess(params);
                }
                // KVM_CHOICE_NORMAL：继续走进程内路径，让 QEMU 自己报权限错误
            }

            // XXX: 对于远程显示（VNC/SPICE），没有 Activity 会替我们把 VM
            // 从 -incoming 的暂停状态里唤醒，因此需要手动恢复。
            if (getMachine().getPaused() == 1 && getMachine().isRemoteDisplay()) {
                continueVM(5000);
            }

            if (MachineController.getInstance().isVNCEnabled()
                    && LimboSettingsManager.getVNCEnablePassword(LimboApplication.getInstance())) {
                changeVncPass(LimboApplication.getInstance(), 2000);
            }

            QmpClient.setExternal(LimboSettingsManager.getEnableExternalQMP(LimboApplication.getInstance()));
            // 显卡渲染后端（GLES / ANGLE）要在 QEMU 起显示之前定下来：libepoxy
            // 的 EGL/GL 入口一旦第一次被调用就锁定库名，之后再改无效。
            applyVirglRenderBackend();
            // vmvga 3D 的 Vulkan loader/ICD 来源（随包 / 系统），同样要在
            // QEMU 初始化 vmvga 之前定下来。
            applyVulkanLoaderMode();
            // 在 VM 启动时读取，使设置对当前运行生效。
            String libFilename = getQemuLibrary();
            res = start(Config.storagedir, LimboApplication.getBasefileDir(),
                    libFilename,
                    FileUtils.getNativeLibSearchDir(LimboApplication.getInstance()) + "/" + libFilename,
                    params);
        } catch (Exception ex) {
            Log.e(TAG, "VM start failed", ex);
            ToastUtils.toastLong(LimboApplication.getInstance(), String.valueOf(ex.getMessage()));
            return res;
        }
        return res;
    }

    /**
     * 测试入口（{@code com.freshingair.limbo.debug.QemuCommandTestActivity} 使用）：不走
     * {@link #prepareParams(Context)} 的参数拼装，直接把给定参数交给原生 QEMU 引导流程
     * （loadLib + qemu_init + qemu_main_loop + qemu_cleanup）。
     *
     * <p>必须在非主线程调用，调用期间会一直阻塞到 QEMU 退出。
     *
     * @param params      原样交给 QEMU 的参数数组，不会追加任何参数
     * @param libFilename 需要 dlopen 的 QEMU 库文件名（如 libqemu-system-x86_64.so）
     * @return 原生层返回的结果字符串
     */
    String startRaw(@NonNull String[] params, @NonNull String libFilename) {
        String libPath = FileUtils.getNativeLibSearchDir(LimboApplication.getInstance())
                + "/" + libFilename;
        return start(Config.storagedir, LimboApplication.getBasefileDir(),
                libFilename, libPath, params);
    }

    /** 测试入口：请求终止由 {@link #startRaw(String[], String)} 启动的 QEMU。 */
    String stopRaw(int restart) {
        return stop(restart);
    }

    /**
     * 测试入口：取当前进程的 {@link VMExecutor} 实例。
     *
     * <p>优先复用 {@link MachineController} 已经创建的实例；若还没有创建过，
     * MachineController 的构造过程会创建它自己的 VMExecutor，这里直接取该实例，
     * 避免出现第二个实例。
     */
    static VMExecutor obtain() {
        if (mInstance == null) {
            MachineController.getInstance();
        }
        return mInstance;
    }

    /** True when this VM paints through the AGL display (in-process Surface). */
    private boolean isAglDisplay() {
        return getMachine() != null && "AGL".equals(getMachine().getUI());
    }

    /**
     * 通过 KernelSU 给“当前线程”提权（ALS 参考实现的做法）。AGL 需要 App 的
     * Surface，因此虚拟机必须跑在本进程里，不能像以往那样放到 su/app_process
     * 子进程中。设备没有 KernelSU（或本应用未被授权）时返回 false。
     */
    private boolean grantRootInProcess() {
        int res;
        try {
            res = RootUtils.grantRoot();
        } catch (Throwable t) {
            Log.w(TAG, "KernelSU root request failed", t);
            return false;
        }
        boolean root = res == 0 && RootUtils.isRoot();
        if (!root)
            Log.w(TAG, "KernelSU root request failed: " + res);
        return root;
    }

    /**
     * 在 root 子进程中启动 VM：su + app_process 运行独立 JVM
     * （RootVmLauncher）来加载 qemu 库。阻塞直到子进程退出，
     * 这样 MachineService 生命周期与进程内路径保持一致。
     */
    private String startRootProcess(String[] params) {
        final Context ctx = LimboApplication.getInstance();
        if (isRootVmRunning()) {
            return ctx.getString(R.string.root_vm_already_running);
        }
        try {
            File filesDir   = ctx.getFilesDir();
            File scriptFile = new File(filesDir, ROOT_VM_SCRIPT);
            File pidFile    = new File(filesDir, ROOT_VM_PID);
            File statusFile = new File(filesDir, RootVmLauncher.STATUS_FILENAME);
            File errFile    = new File(filesDir, ROOT_VM_STDERR);

            // 关闭安装时解压时 nativeLibraryDir 为空，getNativeLibSearchDir 会返回
            // APK 内的 lib/<abi> 路径（<apk>!/lib/<abi>），子进程可直接从 APK 加载。
            String nativeLibDir = FileUtils.getNativeLibSearchDir(ctx);
            String apkPath = ctx.getApplicationInfo().sourceDir;
            if (apkPath == null || !new File(apkPath).exists()) {
                return startFailed("APK path unavailable: " + apkPath);
            }
            String appProcess = new File("/system/bin/app_process64").exists()
                    ? "/system/bin/app_process64" : "/system/bin/app_process";
            if (!new File(appProcess).exists()) {
                return startFailed("app_process not found");
            }

            String libFilename = params[0];
            String libPath     = nativeLibDir + "/" + libFilename;
            // root 子进程绕开 FUSE 读写镜像：/storage/emulated/<user> 换成底层
            // /data/media/<user>（同一份文件）。root 走 FUSE 又慢，又容易因为
            // MediaProvider 的守护进程出问题而连带把系统内部储存搞掉。
            String[] childParams = ExternalStorage.remapForRoot(headlessParams(params));

            writeRootVmScript(scriptFile, nativeLibDir, apkPath, appProcess,
                    filesDir, pidFile, libFilename, libPath, childParams);

            deleteQuietly(pidFile);
            deleteQuietly(statusFile);
            deleteQuietly(errFile);

            launchSuProcess(scriptFile, errFile);

            if (!awaitRootVmStart(pidFile, errFile)) {
                return startFailed(rootVmPid == null
                        ? "no pid after " + ROOT_VM_START_TIMEOUT_MS + "ms. " + readTail(errFile)
                        : "su exited early. " + readTail(errFile));
            }

            Log.d(TAG, "Root VM running with pid " + rootVmPid);
            awaitRootVmExit();
            rootVmMode = false;
            rootVmProcess = null;

            return parseRootVmStatus(statusFile, errFile);
        } catch (IOException e) {
            Log.e(TAG, "Failed to launch root VM", e);
            if (!RootUtils.hasSu()) {
                return ctx.getString(R.string.root_vm_no_su);
            }
            return startFailed(e.getMessage());
        } catch (Exception e) {
            Log.e(TAG, "Failed to launch root VM", e);
            return startFailed(e.getMessage());
        }
    }

    /** 构造 root VM 启动失败时的提示字符串。 */
    @NonNull private String startFailed(String detail) {
        return LimboApplication.getInstance().getString(R.string.root_vm_start_failed)
                + (detail == null || detail.isEmpty() ? "" : ": " + detail);
    }

    /** 生成 root VM 启动脚本。 */
    private void writeRootVmScript(File scriptFile, String nativeLibDir, String apkPath,
                                   String appProcess, @NonNull File filesDir, @NonNull File pidFile,
                                   String libFilename, String libPath,
                                   @NonNull String[] childParams) throws IOException {
        StringBuilder sb = new StringBuilder(512);
        sb.append("#!/system/bin/sh\n");
        // 看门狗绑定的物理核心：root 子进程没有 JNI 入口，用环境变量传给 native
        // （空值表示自动选簇）。
        sb.append("export LIMBO_WATCHDOG_CPUS=")
                .append(shq(LimboSettingsManager.getWatchdogCpuAffinity(
                        LimboApplication.getInstance()))).append("\n");
        // 界面语言：root 子进程的 native 层拿不到 JNI 的 Locale，这里从父进程
        // 导出，gettext 会在 <base_dir>/locale 下找对应的 .mo。
        java.util.Locale locale = java.util.Locale.getDefault();
        String localeName = locale.getLanguage();
        if (!locale.getCountry().isEmpty()) {
            localeName += "_" + locale.getCountry();
        }
        sb.append("export LIMBO_LANG=").append(shq(localeName)).append("\n");
        // vmvga 3D 的 Vulkan loader 来源（随包 / 系统 / 外部驱动）：root 子进程
        // 没有 JNI 入口，同样用环境变量传给 native。
        for (Map.Entry<String, String> entry
                : buildVulkanEnvironment(LimboApplication.getInstance()).entrySet()) {
            sb.append("export ").append(entry.getKey()).append('=')
                    .append(shq(entry.getValue())).append("\n");
        }
        sb.append("export LD_LIBRARY_PATH=").append(shq(nativeLibDir)).append("\n");
        sb.append("export CLASSPATH=").append(shq(apkPath)).append("\n");
        sb.append("echo $$ > ").append(shq(pidFile.getAbsolutePath())).append("\n");
        // 新版 app_process 只认命令行 vm 选项，不再读取 CLASSPATH 环境变量：
        // 必须在“父目录”参数之前用 -cp 传类路径，否则子进程 boot classpath 里没有
        // 应用 dex，FindClass("com/limbo/emu/jni/RootVmLauncher") 返回 null，留下的
        // pending ClassNotFoundException 会让 startReg() 里的 AssertNoPendingException
        // 直接 abort。上面的 export CLASSPATH 仅对老版本 app_process 有效，保留无副作用。
        sb.append("exec ").append(appProcess).append(" -cp ").append(shq(apkPath))
                .append(" /system/bin com.freshingair.limbo.jni.RootVmLauncher");
        sb.append(' ').append(shq(nativeLibDir));
        sb.append(' ').append(shq(filesDir.getAbsolutePath()));
        sb.append(' ').append(shq(libFilename));
        sb.append(' ').append(shq(libPath));
        sb.append(' ').append(shq(Config.storagedir));
        sb.append(' ').append(shq(LimboApplication.getBasefileDir()));
        for (String p : childParams) {
            sb.append(' ').append(shq(p));
        }
        sb.append('\n');

        try (FileOutputStream fos = new FileOutputStream(scriptFile, false)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    /** 通过 su 启动脚本进程，并排空其输出到日志文件。 */
    private void launchSuProcess(@NonNull File scriptFile, File errFile) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(
                "su", "-c", "sh " + shq(scriptFile.getAbsolutePath()));
        pb.redirectErrorStream(true);
        rootVmProcess = pb.start();
        drainRootVmLog(rootVmProcess, errFile);
    }

    /** 等待 root VM 启动（pid 文件出现）。 */
    private boolean awaitRootVmStart(File pidFile, File errFile) {
        long deadline = System.currentTimeMillis() + ROOT_VM_START_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline && rootVmPid == null) {
            // 先看 pid 文件：部分 su 实现 fork 出命令后自己立刻退出，此时不能
            // 因为 su 进程结束就判定启动失败。
            String pid = readPid(pidFile);
            if (pid != null) {
                rootVmPid = pid;
                rootVmMode = true;
                return true;
            }
            if (!isProcessAlive(rootVmProcess)) {
                return false;
            }
            try {
                Thread.sleep(ROOT_VM_POLL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return rootVmPid != null;
    }

    /** 阻塞等待 root VM 退出。 */
    private void awaitRootVmExit() {
        while (isRootVmAlive()) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    /**
     * 解析 root VM 退出状态文件。
     *
     * <p>只有两种情况算"正常关机"：子进程自己写了 {@code stopped} 状态（用户关机后
     * QEMU 正常退出），或者关机是父进程发起的（父进程先杀子进程，子进程被信号终结、
     * 来不及写状态）。
     *
     * <p>其余情况（状态文件停留在 {@code starting}，或者根本没有状态文件）都说明
     * root 子进程是被信号杀死或崩溃退出的，必须报错并带上子进程日志末尾；否则会被
     * 当成"用户关机"处理，表现就是"开机即关机"而且没有任何提示。
     *
     * <p>这种情况下还要额外抓一次子进程自己的 logcat 和退出码：子进程 uid 0 拿不到
     * tombstone，它的 logcat 对 App 也不可见（App 只能读自己 uid 的日志），只靠状态
     * 文件里的 {@code starting} 是查不出原因的。
     */
    private String parseRootVmStatus(File statusFile, File errFile) {
        boolean stopRequested = rootVmStopRequested;
        rootVmStopRequested = false;
        String status = readText(statusFile);
        if (status != null && status.startsWith(RootVmLauncher.STATUS_PREFIX_ERROR)) {
            // 子进程里的异常（UnsatisfiedLinkError 等）只打在它自己的 logcat 上，
            // App 看不到，抓回来一起报。
            collectRootVmLogcat(errFile);
            return startFailed(status.substring(RootVmLauncher.STATUS_PREFIX_ERROR.length()).trim()
                    + tailOf(errFile));
        }
        if (status != null && status.startsWith(RootVmLauncher.STATUS_PREFIX_STOPPED)) {
            String res = status.substring(RootVmLauncher.STATUS_PREFIX_STOPPED.length()).trim();
            if (!res.isEmpty() && !VM_SHUTDOWN.equals(res)) {
                return res;
            }
            return VM_SHUTDOWN;
        }
        if (stopRequested) {
            // 用户主动关机：状态文件不会更新，属于预期内的正常退出。
            return VM_SHUTDOWN;
        }
        collectRootVmLogcat(errFile);
        String detail = (status == null ? "no status file" : status) + rootVmExitDetail();
        return LimboApplication.getInstance().getString(R.string.root_vm_exited_unexpectedly)
                + ": " + detail + tailOf(errFile);
    }

    /**
     * 拼出 root 子进程（su）的退出码说明。
     *
     * <p>su 的退出码就是子进程的退出状态：0 = 正常结束，1..127 = 自己退出（QEMU
     * 参数错、加速器初始化失败等都是 {@code exit(1)}），128+n = 被信号 n 杀死
     * （137 = SIGKILL，139 = SIGSEGV，134 = SIGABRT）。区分"自己退出"和"被信号
     * 打死"是定位问题的第一步：前者去 logcat 里找 QEMU 打印的原因，后者看崩溃回溯。
     *
     * @return 形如 {@code " (exit status 1)"} 的片段，拿不到退出码时为空串
     */
    @NonNull private String rootVmExitDetail() {
        Process p = rootVmProcess;
        if (p == null) {
            return "";
        }
        int code;
        try {
            code = p.exitValue();
        } catch (IllegalThreadStateException e) {
            // su 还没退出（拿不到状态）：不加这段说明
            return "";
        }
        if (code > 128) {
            return " (exit status " + code + ", killed by signal " + (code - 128) + ")";
        }
        return " (exit status " + code + ")";
    }

    /**
     * 抓取 root 子进程自己的 logcat 并留档。
     *
     * <p>为什么非抓不可：子进程 uid 0，系统不为它生成 tombstone；App 的 logcat 又
     * 只包含本 uid 的日志，而子进程里 QEMU/ART/linker 的输出全部走 logcat（本项目的
     * limbo_logutils.h 把 printf/fprintf 也改道到 logcat 了），于是子进程崩溃或
     * {@code exit(1)} 的真正原因在 App 侧完全看不到，只剩状态文件里的 {@code starting}。
     *
     * <p>抓到的内容写进 root_vm_stderr.log（{@link #tailOf} 会带进报错里），同时用
     * {@code Log.e} 打到 App 自己的日志上，这样不连 adb 也能在"Limbo 日志"里看到。
     */
    private void collectRootVmLogcat(File errFile) {
        String pid = rootVmPid;
        if (pid == null || pid.trim().isEmpty()) {
            return;
        }
        String dump = execAsRoot(
                "logcat -d -t 600 -v threadtime --pid=" + pid.trim(),
                ROOT_VM_LOGCAT_TIMEOUT_MS);
        if (dump == null || dump.trim().isEmpty()) {
            Log.w(TAG, "No logcat output for root VM pid " + pid);
            return;
        }
        // 只留最后若干行：崩溃/报错信息都在末尾
        String[] lines = dump.split("\n");
        int start = Math.max(0, lines.length - ROOT_VM_LOGCAT_LINES);
        StringBuilder tail = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            if (!lines[i].trim().isEmpty()) {
                tail.append(lines[i]).append('\n');
            }
        }
        dump = tail.toString();
        if (dump.isEmpty()) {
            return;
        }
        appendToFile(errFile, "\n----- root vm logcat (uid 0, app cannot read it) -----\n"
                + dump + "----- end root vm logcat -----\n");
        for (String line : dump.split("\n")) {
            Log.e(TAG, "[root-vm] " + line);
        }
    }

    /** 以 root 身份执行命令并读回输出（带超时）。超时或失败返回 null。 */
    @Nullable private static String execAsRoot(@NonNull String cmd, long timeoutMs) {
        Process p = null;
        final int maxChars = MAX_READ_CHARS * 4;
        // StringBuffer：读线程写、调用线程读，需要同步
        final StringBuffer out = new StringBuffer();
        try {
            p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            final Process proc = p;
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        out.append(line).append('\n');
                        // 只留末尾：要的就是最后那段输出
                        if (out.length() > maxChars) {
                            out.delete(0, out.length() - maxChars);
                        }
                    }
                } catch (Throwable ignored) {
                }
            });
            reader.setDaemon(true);
            reader.start();

            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline && isProcessAlive(p)) {
                Thread.sleep(50);
            }
            if (isProcessAlive(p)) {
                // 卡住了（例如弹授权框）：不再等，能拿到多少算多少
                p.destroy();
            }
            reader.join(500);
            return out.length() == 0 ? null : out.toString();
        } catch (Exception e) {
            Log.w(TAG, "Could not run as root: " + cmd, e);
            if (p != null) {
                p.destroy();
            }
            return null;
        }
    }

    /** 追加文本到文件（失败只记日志）。 */
    private static void appendToFile(@Nullable File f, @NonNull String text) {
        if (f == null) {
            return;
        }
        try (FileOutputStream out = new FileOutputStream(f, true)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "Could not append to " + f, e);
        }
    }

    /** 读取 root 子进程日志末尾，拼成错误提示的一部分。 */
    @NonNull private static String tailOf(File f) {
        String tail = readTail(f);
        return tail.isEmpty() ? "" : "\n" + tail;
    }

    // SDL/GTK 窗口只存在于 app 进程中；root 子进程必须以 headless 运行。
    // 当配置了 VNC 或 SPICE 时，显示由子进程里的 QEMU 自己通过网络提供。
    private static String[] headlessParams(@NonNull String[] params) {
        boolean hasRemoteDisplay = false;
        int displayIdx = -1;
        for (int i = 0; i < params.length; i++) {
            String p = params[i];
            if ("-vnc".equals(p) || "-spice".equals(p)) {
                hasRemoteDisplay = true;
            } else if ("-display".equals(p) && i + 1 < params.length) {
                displayIdx = i;
            }
        }
        String[] out;
        if (displayIdx >= 0) {
            out = params.clone();
            out[displayIdx + 1] = "none";
        } else if (hasRemoteDisplay) {
            // -vnc / -spice 已经让 QEMU 跳过默认显示（display_remote），
            // 不能再补 -display none，否则远程显示通道不会初始化。
            out = params;
        } else {
            out = Arrays.copyOf(params, params.length + 2);
            out[params.length]     = "-display";
            out[params.length + 1] = "none";
        }
        // -display none 没有任何 OpenGL 后端，因此 VirGL 设备必须一起降级，
        // 否则 QEMU 在 realize virtio-gpu-gl-pci 时直接报
        // "The display backend does not have OpenGL support enabled" 并退出。
        return downgradeGLDevices(out);
    }

    /**
     * 把 GL（VirGL）显卡设备降级成同族的非 GL 设备。
     *
     * <p>root 子进程只能用 {@code -display none}，而 virtio-gpu-gl-pci 依赖显示后端
     * 提供 OpenGL（见 hw/display/virtio-gpu-gl.c）：headless 下 QEMU 会以
     * {@code -device virtio-gpu-gl-pci,...: The display backend does not have OpenGL
     * support enabled} 直接退出，整个虚拟机起不来。headless 场景下 GL 也没有任何
     * 意义（没有窗口、VNC 也读不到 blob 帧缓冲），所以这里退化成普通 virtio-gpu。
     *
     * @return 需要改动时返回新数组，否则原样返回
     */
    @NonNull private static String[] downgradeGLDevices(@NonNull String[] params) {
        String[] out = null;
        for (int i = 0; i < params.length; i++) {
            String p = params[i];
            if (p == null || !p.startsWith("virtio-gpu-gl")) {
                continue;
            }
            if (out == null) {
                out = params.clone();
            }
            out[i] = downgradeGLDevice(p);
        }
        return out == null ? params : out;
    }

    /**
     * {@code virtio-gpu-gl-pci,blob=on,hostmem=2G,venus=on} → {@code virtio-gpu-pci}。
     * blob/hostmem/venus 是 GL 设备才认识的属性，非 GL 设备上必须一并去掉。
     */
    @NonNull private static String downgradeGLDevice(@NonNull String device) {
        int comma = device.indexOf(',');
        String name = comma < 0 ? device : device.substring(0, comma);
        StringBuilder sb = new StringBuilder(device.length());
        sb.append(name.replace("virtio-gpu-gl", "virtio-gpu"));
        if (comma >= 0) {
            for (String prop : device.substring(comma + 1).split(",")) {
                if (prop.isEmpty()) {
                    continue;
                }
                if (prop.startsWith("blob=") || prop.startsWith("hostmem=")
                        || prop.startsWith("venus=")) {
                    continue;
                }
                sb.append(',').append(prop);
            }
        }
        return sb.toString();
    }

    /** shell 单引号转义。 */
    @NonNull private static String shq(@NonNull String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** 判断 Process 是否存活。 */
    private static boolean isProcessAlive(Process p) {
        if (p == null) {
            return false;
        }
        try {
            p.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }

    /**
     * 判断 root VM 是否存活。
     *
     * <p>不能用 {@code /proc/<pid>} 判断：Android 7 起 /proc 以 hidepid=2 挂载，
     * 应用看不到其它 uid 的进程目录，root 子进程的 /proc 项对 App 不可见。用它判断
     * 会把"正在运行"当成"已退出"，于是 root VM 刚启动就被当成正常关机、App 立刻退出
     * （表现就是"开机即关机"）。
     *
     * <p>因此以 su 进程为准：su 是 root 子进程的父进程，子 VM 退出后 su 才退出。
     * 若某些 su 实现 fork 出命令后自己先退出，再用 root 权限的 {@code kill -0} 兜底确认。
     */
    private boolean isRootVmAlive() {
        if (isProcessAlive(rootVmProcess)) {
            return true;
        }
        return isPidAliveAsRoot(rootVmPid);
    }

    /** 用 root 权限确认 pid 是否存活（App 看不到 root 进程的 /proc 项，只能问 root）。 */
    private static boolean isPidAliveAsRoot(@Nullable String pid) {
        if (pid == null || pid.trim().isEmpty()) {
            return false;
        }
        try {
            Process p = new ProcessBuilder("su", "-c", "kill -0 " + pid)
                    .redirectErrorStream(true).start();
            long deadline = System.currentTimeMillis() + ROOT_VM_POLL_MS;
            while (System.currentTimeMillis() < deadline && isProcessAlive(p)) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (isProcessAlive(p)) {
                // su 卡住（例如等待授权弹窗）：保守地当作子进程还活着
                p.destroy();
                return true;
            }
            return p.exitValue() == 0;
        } catch (IOException e) {
            Log.w(TAG, "Could not check root VM pid " + pid, e);
        }
        return false;
    }

    /**
     * 判断 root VM 是否正在运行。
     *
     * <p>以进程内状态为准：App 看不到 root 子进程的 /proc 项，用"pid 文件 + /proc"
     * 判断永远会得到"没在运行"，也就无法识别重复启动。
     */
    private boolean isRootVmRunning() {
        return rootVmMode && isRootVmAlive();
    }

    /** 从 pid 文件读取 pid。 */
    @Nullable private static String readPid(File pidFile) {
        String pid = readText(pidFile);
        if (pid == null) {
            return null;
        }
        String trimmed = pid.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 读取文本文件内容。 */
    private static String readText(File f) {
        if (f == null || !f.exists()) {
            return null;
        }
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder(256);
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
                if (sb.length() >= MAX_READ_CHARS) {
                    break;
                }
            }
            return sb.toString().trim();
        } catch (IOException e) {
            return null;
        }
    }

    /** 读取文件末尾若干行，用于错误提示。 */
    private static String readTail(File f) {
        String text = readText(f);
        if (text == null || text.isEmpty()) {
            return "";
        }
        String[] lines = text.split("\n");
        int start = Math.max(0, lines.length - 5);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString().trim();
    }

    /** 静默删除文件。 */
    private static void deleteQuietly(File f) {
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    // 将子进程的 stdout/stderr 转发到日志文件，以便启动失败
    //（缺少库、SELinux 拒绝等）仍然可诊断。
    private void drainRootVmLog(final Process p, final File errFile) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                 FileOutputStream out = new FileOutputStream(errFile, true)) {
                String line;
                while ((line = r.readLine()) != null) {
                    out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                    Log.d(TAG, "[root-vm] " + line);
                }
            } catch (Throwable th) {
                Log.w(TAG, "drainRootVmLog stopped", th);
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /** 停止 root 子进程；restart 非 0 时改为复位（与进程内路径一致）。 */
    private void stopRootProcess(int restart) {
        if (restart != 0) {
            // 进程内路径用 QMP reset 让 QEMU 原地复位。root 模式下不能"杀掉子进程再起
            // 一个新的"：那会让仍在等 VM 退出的 start() 直接返回，App 会把复位当成关机
            // 并结束自己，于是复位一次就等于关机。
            QmpClient.sendCommand(QmpClient.getResetCommand());
            return;
        }
        // 记下这次退出是父进程主动要求的结果：子进程收到信号就结束了，来不及写
        // stopped 状态，不能把它当成"异常退出"来报错。
        rootVmStopRequested = true;
        killRootVm("TERM");
        long deadline = System.currentTimeMillis() + ROOT_VM_STOP_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline && isRootVmAlive()) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (isRootVmAlive()) {
            killRootVm("KILL");
        }
        if (rootVmProcess != null) {
            try {
                rootVmProcess.destroy();
            } catch (Throwable ignored) {
            }
        }
        rootVmPid = null;
        rootVmMode = false;
    }

    /** 向 root VM 发送信号。 */
    private void killRootVm(String signal) {
        if (rootVmPid == null) {
            return;
        }
        try {
            Process p = new ProcessBuilder("su", "-c", "kill -" + signal + " " + rootVmPid)
                    .redirectErrorStream(true).start();
            p.waitFor();
        } catch (IOException e) {
            Log.e(TAG, "Could not signal root VM (" + signal + ")", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 延迟更改 VNC 密码。 */
    private void changeVncPass(final Context context, final long delay) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                try {
                    vncchangepassword(LimboSettingsManager.getVNCPass(context));
                } catch (Exception e) {
                    ToastUtils.toastLong(LimboApplication.getInstance(),
                            context.getString(R.string.CouldNotSetVNCPass) + ": " + e.getMessage());
                    Log.e(TAG, "Failed to change VNC password", e);
                }
            }
        }).start();
    }

    /** 延迟继续 VM。 */
    private void continueVM(final int delay) {
        // TODO: We shouldn't have to go through the view dispatcher
        LimboApplication.getViewListener().onAction(MachineAction.CONTINUE_VM, delay);
    }

    /** 停止 VM，restart 非 0 时重启。 */
    public void stopvm(final int restart) {
        new Thread(() -> {
            if (rootVmMode) {
                stopRootProcess(restart);
                return;
            }
            if (restart != 0) {
                QmpClient.sendCommand(QmpClient.getResetCommand());
            } else {
                //XXX: Qmp command only halts the VM but doesn't exit so we use force close
                // QmpClient.sendCommand(QmpClient.powerDown());
                stop(restart);
            }
        }).start();
    }

    @Override
    public int getSdlRefreshRate(boolean idle) {
        return idle ? getSDLRefreshRateIdle() : getSDLRefreshRateDefault();
    }

    @Override
    public void setSdlRefreshRate(int value, boolean idle) {
        if (idle) {
            setSDLRefreshRateIdle(value);
        } else {
            setSDLRefreshRateDefault(value);
        }
    }

    @Override
    public String getDeviceName(@NonNull MachineProperty driveProperty) {
        // 在 IA-64 上，CD-ROM 位于 LSI SCSI 总线（unit 4，见 addDrives()），
        // 因此它的 QMP id 是 "scsi0-cd4"，而不是其他架构使用的旧式 "ide1-cd0"。
        if (driveProperty == MachineProperty.CDROM) {
            if (LimboApplication.arch == Config.Arch.ia64
                    || LimboApplication.arch == Config.Arch.ia64w) {
                // IA-64 VPC 型号把 CD-ROM 挂在板载 LSI SCSI 上
                //（unit 4 -> "scsi0-cd4"）。HP 工作站型号则通过
                // IFB/CMD649 IDE 控制器连接存储，因此它们的 CD 是普通
                // IDE CD 设备（尽力而为的名称；通道/单元取决于运行时
                // 4 单元 IDE 总线上有多少硬盘）。
                if (getMachineType() != null && getMachineType().startsWith("hp-")) {
                    return cdDeviceName;
                }
                return "scsi0-cd4";
            }
            return cdDeviceName;
        }
        switch (driveProperty) {
            case FDA:
                return fdaDeviceName;
            case FDB:
                return fdbDeviceName;
            case SD:
                return sdDeviceName;
            default:
                return null;
        }
    }

    @Override
    public synchronized void updateDisplay(int width, int height, int orientation) {
        if (!LimboSettingsManager.getPreventMouseOutOfBounds(LimboApplication.getInstance())) {
            return;
        }
        String mouse = getMachine().getMouse();
        // 如果 guest os 使用绝对指针设备（usb-tablet、virtio-tablet-pci），
        // 我们需要防止鼠标移出边界。当使用触控板且 guest 显示无法
        // 适配 Android Surface 时就会发生这种情况，而这几乎是常态。
        // 我们可以用 SurfaceHolder.setFixedSize() 来限制 surfaceview，
        // 但这会带来刷新 surfaceview 的问题，而且对于触控板我们仍然需要
        // 这个修复。
        // 注意：持久化的值可能带有 "(Fixes Mouse)" spinner 后缀，因此用 startsWith()
        if (mouse != null
                && (mouse.startsWith("usb-tablet") || mouse.startsWith("virtio-tablet-pci"))
                && vm_width > 0 && vm_height > 0) {
            // 计算 guest 图像在窗口内的实际显示矩形，方式与
            // QEMU ui/sdl2.c::limbo_compute_letterbox 完全一致。
            int mode = LimboSettingsManager.getSDLScaleMode(LimboApplication.getInstance());
            int dispW = width, dispH = height, xmin = 0, ymin = 0;
            switch (mode) {
                case Config.SDL_SCALE_STRETCH:
                    break;
                case Config.SDL_SCALE_NATIVE: {
                    dispW = Math.min(vm_width, width);
                    dispH = Math.min(vm_height, height);
                    xmin = (width - dispW) / 2;
                    ymin = (height - dispH) / 2;
                    break;
                }
                default: { /* SDL_SCALE_ASPECT — 等比居中（默认） */
                    double scale = Math.min((double) width / vm_width,
                                            (double) height / vm_height);
                    dispW = (int) Math.round(vm_width * scale);
                    dispH = (int) Math.round(vm_height * scale);
                    xmin = (width - dispW) / 2;
                    ymin = (height - dispH) / 2;
                    break;
                }
            }
            int xmax = xmin + dispW;
            int ymax = ymin + dispH;
            nativeMouseBounds(xmin, xmax, ymin, ymax);
        }
    }

    @Override
    public void setFullscreen() {
        nativeFullscreen();
        //TODO: sparc 没有 vga，因此我们需要看看是否能对 cg3 做类似调用
        if (LimboApplication.arch == Config.Arch.x86
                || LimboApplication.arch == Config.Arch.x86_64
                || LimboApplication.arch == Config.Arch.arm
                || LimboApplication.arch == Config.Arch.arm64
                || LimboApplication.arch == Config.Arch.ia64
                || LimboApplication.arch == Config.Arch.ia64w) {
            nativeRefreshScreen(1);
        }
    }

    @Override
    public void enableAaudio(int value) {
        nativeEnableAaudio(value, Config.aaudioLibName,
                FileUtils.getNativeLibSearchDir(LimboApplication.getInstance())
                        + "/" + Config.aaudioLibName);
    }

    //TODO: re-enable getting status from the vm
    /** 通过 QMP 获取 VM 状态。 */
    public String getVmState() {
        String res = QmpClient.sendCommand(QmpClient.getStateCommand());
        String state = "";
        if (res != null && !res.isEmpty()) {
            try {
                JSONObject resObj = new JSONObject(res);
                String resInfo = resObj.getString("return");
                JSONObject resInfoObj = new JSONObject(resInfo);
                state = resInfoObj.getString("status");
            } catch (JSONException e) {
                Log.e(TAG, "Failed to parse VM state", e);
            }
        }
        return state;
    }

    /**
     * 通过 QMP 更换或弹出可移动设备。
     *
     * @param drive     要更换的设备
     * @param imagePath 如果为 null 则弹出驱动器，否则使用该路径的磁盘文件
     */
    public boolean changeRemovableDevice(final MachineProperty drive, final String imagePath) {
        Context app = LimboApplication.getInstance();
        if (!LimboSettingsManager.getEnableQmp(app)) {
            ToastUtils.toastShort(app, app.getString(R.string.EnableQMPForChangingDrives));
            return false;
        }
        String dev = getDeviceName(drive);

        //XXX: 首先弹出之前的介质
        ejectdev(dev);

        // 如果没有介质，就没有其他事可做
        if (imagePath == null || imagePath.trim().isEmpty()) {
            return true;
        }

        //XXX: 我们编码 document file path 中的一些字符，
        // 以便 qemu 正确处理
        String imagePathConverted = FileUtils.encodeDocumentFilePath(imagePath);

        if (!FileUtils.fileValid(imagePathConverted)) {
            String msg = app.getString(R.string.CouldNotOpenDocFile) + " "
                    + FileUtils.getFullPathFromDocumentFilePath(imagePathConverted)
                    + "\n" + app.getString(R.string.PleaseReassingYourDiskFiles);
            ToastUtils.toastLong(app, msg);
            return false;
        }
        String response = changedev(dev, imagePathConverted);
        return response != null;
    }

    /**
     * 该函数是从原生代码调用的 c get_fd() 函数的透传。
     * 桥接到 Java 代码，因为这是从原生代码打开文件描述符的唯一方式。
     *
     * @param path 文件路径
     * @return FileUtils.get_fd() 的返回值
     */
    public int get_fd(String path) {
        return FileUtils.get_fd(path);
    }

    /**
     * 该函数是从原生代码调用的 c close_fd() 函数的透传。
     * 与上面的 get_fd 类似，但可能不需要。
     *
     * @param fd 要关闭的文件描述符
     * @return FileUtils.close_fd() 的返回值
     */
    public int close_fd(int fd) {
        return FileUtils.close_fd(fd);
    }

    @Override
    public String saveVM() {

        // 删除之前的任何状态文件
        File file = new File(getSaveStateName());
        if (file.exists()) {
            if (!file.delete()) {
                return LimboApplication.getInstance().getString(R.string.CannotDeletePreviousStateFile);
            }
        }

        if (Config.showToast)
            ToastUtils.toastShort(LimboApplication.getInstance(),
                    LimboApplication.getInstance().getString(R.string.PleaseWaitSavingVMState));

        // QEMU 10.x 不再从 QMP monitor 解析数字 "fd:" migration URI
        //（monitor_get_fd 只能找到通过 getfd 命令注册的命名 fd），
        // 因此使用 "file:" 方案，它直接打开状态文件路径。
        String uri = "file:" + getSaveStateName();
        QmpClient.sendCommand(QmpClient.getStopVMCommand());
        String command = QmpClient.getMigrateCommand(false, false, uri);
        String msg = QmpClient.sendCommand(command);
        if (msg != null) {
            return processMigrationResponse(msg);
        }
        return null;
    }

    @Override
    public void continueVM() {
        QmpClient.sendCommand(QmpClient.getContinueVMCommand());
    }

    @Override
    public MachineController.MachineStatus getSaveVMStatus() {
        String pauseState = "";
        String res = QmpClient.sendCommand(QmpClient.getQueryMigrationCommand());

        if (res != null && !res.isEmpty()) {
            try {
                JSONObject resObj = new JSONObject(res);
                String resInfo = resObj.getString("return");
                JSONObject resInfoObj = new JSONObject(resInfo);
                // 没有正在进行的迁移时，QEMU 会省略 "status" 成员
                //（状态 MIGRATION_STATUS_NONE）；不要因此抛异常，
                // 让 pauseState 保持空，以便轮询可以重试。
                if (resInfoObj.has("status"))
                    pauseState = resInfoObj.getString("status");
            } catch (JSONException e) {
                if (Config.debug)
                    Log.e(TAG, "Error while checking saving vm: " + e.getMessage());
            }
            if ("FAILED".equals(pauseState.toUpperCase(Locale.US))) {
                Log.e(TAG, "Error: " + res);
            }
        }
        String state = pauseState.toUpperCase(Locale.US);
        switch (state) {
            case "ACTIVE":
            case "SETUP":
                return MachineController.MachineStatus.Saving;
            case "COMPLETED":
                return MachineController.MachineStatus.SaveCompleted;
            case "FAILED":
            case "CANCELLED":
                return MachineController.MachineStatus.SaveFailed;
        }
        //TODO: proper error handling with user messages
        return MachineController.MachineStatus.Unknown;
    }

    /** 处理迁移响应，提取错误描述。 */
    private String processMigrationResponse(String response) {
        String errorStr = null;
        try {
            JSONObject object = new JSONObject(response);
            errorStr = object.getString("error");
        } catch (Exception ex) {
            if (Config.debug)
                ex.printStackTrace();
        }
        if (errorStr != null) {
            String descStr = null;

            try {
                JSONObject descObj = new JSONObject(errorStr);
                descStr = descObj.getString("desc");
            } catch (Exception ex) {
                if (Config.debug)
                    ex.printStackTrace();
            }
            return descStr;
        }
        return null;
    }

    /** 发送鼠标事件。 */
    public void sendMouseEvent(int button, int action, int relative, float x, float y) {
        //XXX: 确保鼠标移动在调整大小时不会触发 SDL 崩溃
        if (LimboSDLActivity.isResizing) {
            return;
        }

        nativeMouseEvent(button, action, relative, (int) x, (int) y);
    }

    /** 是否允许外部 QMP 连接。 */
    public boolean getQMPAllowExternal() {
        return LimboSettingsManager.getEnableExternalQMP(LimboApplication.getInstance());
    }
}