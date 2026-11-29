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
package com.freshingair.limbo.machine;

import android.content.Context;
import android.os.Build;

import com.freshingair.limbo.main.BuildFeatures;
import com.freshingair.limbo.main.Config;
import com.freshingair.limbo.main.LimboApplication;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;

/**
 * A simple utility class to retrieved often long architecture attribute lists.
 *
 * <p>可选设备列表本身（名称 → QEMU 参数片段）存放在 APK 的 assets/devices/*.json 中，
 * 由 {@link DeviceOptions} 读取；这里只负责按当前架构与构建特性过滤出可用的选项名。
 */
public class ArchDefinitions {
    private static String TAG = "ArchDefinitions";

    public static ArrayList<String> getSoundcards(Context context) {
        return DeviceOptions.names(context, DeviceOptions.FILE_SOUNDCARDS);
    }

    public static ArrayList<String> getNetworkDevices(Context context) {
        return DeviceOptions.names(context, DeviceOptions.nicFile());
    }

    /**
     * QXL (qxl-vga) 是否存在于当前架构的 QEMU 引擎中。
     *
     * <p>上游 QEMU 只在 i386 机器配置里 `imply QXL`（hw/i386/Kconfig），
     * Limbo 通过 patches/qemu-arm-qxl.patch 给 arm-softmmu/aarch64-softmmu
     * 打开了 CONFIG_QXL（Makefile 的 fetch-qemu 负责应用），所以 x86/x86_64
     * 与 arm/arm64 都带 qxl 设备；IA-64 的 QEMU 以 --disable-spice 配置，
     * 没有 SPICE/QXL。
     */
    public static boolean isQxlAvailable() {
        return LimboApplication.arch == Config.Arch.x86
                || LimboApplication.arch == Config.Arch.x86_64
                || LimboApplication.arch == Config.Arch.arm
                || LimboApplication.arch == Config.Arch.arm64;
    }

    public static ArrayList<String> getVGAValues(Context context) {
        ArrayList<String> vgaValues = new ArrayList<>();
        for (String value : DeviceOptions.names(context, DeviceOptions.vgaFile())) {
            // QXL 需要 SPICE 支持；virtio-gpu-gl 需要 virglrenderer 与 GTK 后端。
            if ("qxl".equals(value) && !(isQxlAvailable() && BuildFeatures.spice())) {
                continue;
            }
            if ("virtio-gpu-gl-pci".equals(value)
                    && !(BuildFeatures.virgl() && BuildFeatures.gtk())) {
                continue;
            }
            vgaValues.add(value);
        }
        return vgaValues;
    }

    /**
     * Returns the system BIOS firmware files shipped under assets/roms that are
     * applicable to the current build architecture. Only genuine system
     * firmware is listed: VGA BIOS (vgabios-*.bin), PXE/EFI NIC option ROMs,
     * direct-kernel boot shims (linuxboot/multiboot/pvh/qboot) and firmware of
     * other architectures (OpenSBI, SLOF, PNOR, vof, openbios, ...) are
     * excluded, since they cannot be used as a machine's -bios.
     */
    public static ArrayList<String> getBiosFirmwareValues(Context context) {
        ArrayList<String> values = new ArrayList<>();
        switch (LimboApplication.arch) {
            case x86:
                // SeaBIOS 256K (QEMU 10.x default), legacy 128K SeaBIOS, and the
                // microvm machine firmware
                values.add("bios-256k.bin");
                values.add("bios.bin");
                values.add("bios-microvm.bin");

                addIfShipped(context, values, "edk2-i386-code.fd");
                break;
            case x86_64:
                // SeaBIOS 256K (QEMU 10.x default), legacy 128K SeaBIOS, and the
                // microvm machine firmware
                values.add("bios-256k.bin");
                values.add("bios.bin");
                values.add("bios-microvm.bin");

                addIfShipped(context, values, "edk2-x86_64-code.fd");
                break;
            case arm:
                values.add("ast27x0_bootrom.bin");
                // EDK2 ArmVirtQemu 构建的 32 位 ARM UEFI 固件
                addIfShipped(context, values, "edk2-arm-code.fd");
                break;
            case arm64:
                // Aspeed 27x0 boot ROM (ast2500/ast2600-evb and the Aspeed BMC
                // machines, which are the ARM boards selectable in the app)
                values.add("ast27x0_bootrom.bin");
                addIfShipped(context, values, "edk2-aarch64-gunyah.fd");
                addIfShipped(context, values, "edk2-aarch64-gzvm.fd");
                // 上游 EDK2 ArmVirtQemu 构建的 AArch64 UEFI 固件
                addIfShipped(context, values, "edk2-aarch64-code.fd");
                break;
            case ia64:
            case ia64w:
                values.add("ia64-firmware.bin");
                break;
        }
        return values;
    }

    /**
     * 按「APK 里是否真的打包了该固件」决定是否列出，而不是按 USE_EDK2
     * 构建开关（{@link BuildFeatures#edk2()}）判断。
     *
     * <p>EDK2 的 .fd 固件随仓库的 assets2/roms 一起打包，与主构建是否编译
     * EDK2 无关：默认 USE_EDK2=false 的构建会在 build-features.properties 里
     * 写入 edk2=false，但固件文件仍在 APK 的 assets/roms 中。若只看开关，
     * 这些已经存在的固件会被 BIOS 下拉框整体过滤掉，表现为「APK 里明明有
     * edk2 固件，Limbo 却识别不到」。
     */
    private static void addIfShipped(Context context, ArrayList<String> values, String name) {
        if (context == null) {
            if (BuildFeatures.edk2()) {
                values.add(name);
            }
            return;
        }
        try (InputStream ignored = context.getAssets().open("roms/" + name)) {
            values.add(name);
        } catch (IOException e) {
            // 固件未随 APK 打包，不提供该选项
        }
    }

    public static ArrayList<String> getKeyboardValues(Context context) {
        return DeviceOptions.names(context, DeviceOptions.FILE_KEYBOARD);
    }

    public static ArrayList<String> getMouseValues(Context context) {
        // 在 i8042=off (disableI8042==1) 的情况下不提供 ps2 鼠标选项
        boolean i8042Off = false;
        Machine machine = MachineController.getInstance().getMachine();
        if (machine != null) {
            i8042Off = machine.getDisableI8042() == 1;
        }
        boolean noPs2 = i8042Off
                || LimboApplication.arch == Config.Arch.ia64
                || LimboApplication.arch == Config.Arch.ia64w;

        ArrayList<String> arrList = new ArrayList<>();
        for (String value : DeviceOptions.names(context, DeviceOptions.FILE_MOUSE)) {
            if ("ps2".equals(value) && noPs2) {
                continue;
            }
            arrList.add(value);
        }
        return arrList;
    }

    /**
     * USB controller models offered in the Advanced section of the machine
     * editor.  The list is defined in assets/devices/usb_controllers.*.json and
     * reflects the controllers actually compiled into the engine for the
     * current architecture (the IA-64 fork lacks the xHCI devices and offers
     * usb-kbd instead).
     *
     * "None" adds no USB controller to the QEMU command line, preserving the
     * pre-feature behavior.
     */
    public static ArrayList<String> getUsbControllerValues() {
        return DeviceOptions.names(null, DeviceOptions.usbControllerFile());
    }

    /**
     * 把已保存机型里构建时未编译的显示后端退回一个可用的值。
     * 未启用 SDL 时退回 VNC（VNC 总是编进引擎）。
     */
    public static String resolveUI(String ui) {
        String fallback = Config.enable_SDL ? "SDL" : "VNC";
        if ("GTK".equals(ui) && !(BuildFeatures.gtk()
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)) {
            return fallback;
        }
        if ("SPICE".equals(ui) && !BuildFeatures.spice()) {
            return fallback;
        }
        if ("SDL".equals(ui) && !Config.enable_SDL) {
            return "VNC";
        }
        return ui;
    }

    public static ArrayList<String> getUIValues() {
        ArrayList<String> arrList = new ArrayList<>();
        for (String ui : DeviceOptions.names(null, DeviceOptions.FILE_DISPLAY)) {
            switch (ui) {
                case "VNC":
                    arrList.add(ui);
                    break;
                case "SPICE":
                    // The QEMU engine must be built with CONFIG_SPICE; the IA-64
                    // fork is configured with --disable-spice, so the option is
                    // hidden there to avoid starting a VM with an unknown -spice.
                    if (BuildFeatures.spice() && LimboApplication.arch != Config.Arch.ia64
                            && LimboApplication.arch != Config.Arch.ia64w) {
                        arrList.add(ui);
                    }
                    break;
                case "SDL":
                    if (Config.enable_SDL) {
                        arrList.add(ui);
                    }
                    break;
                case "GTK":
                    // gtk4android is cross-compiled against API 31 and depends on
                    // AMotionEvent_fromJava/AKeyEvent_fromJava, only exported by
                    // libandroid.so on API 31+.
                    if (BuildFeatures.gtk() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        arrList.add(ui);
                    }
                    break;
                case "AGL":
                    // AGL 由 QEMU "-display agl" 渲染到应用自己的 Surface，
                    // 仅 ARM/ARM64 的引擎后端可用。
                    if (Config.enableAgl && (LimboApplication.arch == Config.Arch.arm
                            || LimboApplication.arch == Config.Arch.arm64)) {
                        arrList.add(ui);
                    }
                    break;
                default:
                    arrList.add(ui);
                    break;
            }
        }
        return arrList;
    }

    public static ArrayList<String> getMachineValues(Context context) {
        ArrayList<String> machinesList = new ArrayList<>();
        machinesList.add("None");
        machinesList.add("New");
        return machinesList;
    }

    public static ArrayList<String> getCpuValues(Context context) {
        return DeviceOptions.names(context, DeviceOptions.cpuFile());
    }

    public static ArrayList<String> getMachineTypeValues(Context context) {
        return DeviceOptions.names(context, DeviceOptions.machineTypesFile());
    }

    /**
     * 加速器选项（显示名 → QEMU 参数定义在 assets/devices/accelerators.json）。
     * 是否提供 KVM / Gunyah / GZVM 仍由构建开关与客户机架构决定。
     */
    public static ArrayList<String> getAccelValues() {
        Config.Arch arch = LimboApplication.arch;
        boolean pciArch = arch == Config.Arch.x86 || arch == Config.Arch.x86_64
                || arch == Config.Arch.arm || arch == Config.Arch.arm64;
        boolean armArch = arch == Config.Arch.arm || arch == Config.Arch.arm64;

        ArrayList<String> values = new ArrayList<>();
        for (String label : DeviceOptions.names(null, DeviceOptions.FILE_ACCELERATORS)) {
            switch (label) {
                case "TCG":
                    values.add(label);
                    break;
                case "KVM":
                    if (Config.enableKVM && pciArch) {
                        values.add(label);
                    }
                    break;
                case "Gunyah":
                    if (Config.enableGunyah && armArch) {
                        values.add(label);
                    }
                    break;
                case "Gzvm":
                    if (Config.enableGZVM && armArch) {
                        values.add(label);
                    }
                    break;
                case "Henge":
                    // 同架构用户态翻译器：只有 arm64 客户机才能用（宿主即 ARM64）。
                    if (Config.enableHenge && arch == Config.Arch.arm64) {
                        values.add(label);
                    }
                    break;
                default:
                    break;
            }
        }
        // JSON 缺失/损坏时至少保留 TCG，避免下拉框为空导致崩溃
        if (values.isEmpty()) {
            values.add("TCG");
        }
        return values;
    }

    /** JSON 中的加速器显示名转换为数据库里保存的 Machine.ACCEL_* 值。 */
    public static String accelModeFor(String label) {
        return label == null ? null : label.toLowerCase(Locale.US);
    }

    /** Machine.ACCEL_* 值转换为 assets/devices/accelerators.json 中的键。 */
    public static String accelLabelFor(String mode) {
        if (Machine.ACCEL_KVM.equals(mode)) {
            return "KVM";
        }
        if (Machine.ACCEL_GUNYAH.equals(mode)) {
            return "Gunyah";
        }
        if (Machine.ACCEL_GZVM.equals(mode)) {
            return "Gzvm";
        }
        if (Machine.ACCEL_HENGE.equals(mode)) {
            return "Henge";
        }
        return "TCG";
    }

    /** 启动设备选项（Floppy 仅在构建启用了模拟软驱时提供）。 */
    public static ArrayList<String> getBootDeviceValues(Context context) {
        ArrayList<String> values = new ArrayList<>();
        for (String device : DeviceOptions.names(context, DeviceOptions.FILE_BOOT_DEVICES)) {
            if ("Floppy".equals(device) && !Config.enableEmulatedFloppy) {
                continue;
            }
            values.add(device);
        }
        return values;
    }
}
