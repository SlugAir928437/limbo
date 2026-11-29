package com.freshingair.limbo.machine;

import android.content.Context;
import android.util.Log;

import com.freshingair.limbo.main.Config;
import com.freshingair.limbo.main.LimboApplication;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 可选设备列表的 JSON 定义（存放在 APK 的 assets/devices 下）。
 *
 * <p>每个 JSON 是一个有序对象：{@code {"设备名": "选中该设备时追加到 QEMU 参数里的片段"}}。
 * 值为空字符串表示该选项不需要追加任何参数（例如 Default / None / ps2）。
 * 架构相关的列表（机型、CPU、网卡、显卡、USB 控制器）使用
 * {@code <名称>.<x86|arm|ia64>.json} 文件名区分。
 */
public final class DeviceOptions {
    private static final String TAG = "DeviceOptions";
    private static final String DIR = "devices/";

    public static final String FILE_DISPLAY = DIR + "display.json";
    public static final String FILE_KEYBOARD = DIR + "keyboard.json";
    public static final String FILE_MOUSE = DIR + "mouse.json";
    public static final String FILE_ACCELERATORS = DIR + "accelerators.json";
    public static final String FILE_BOOT_DEVICES = DIR + "boot_devices.json";
    public static final String FILE_SOUNDCARDS = DIR + "soundcards.json";

    private static final Map<String, LinkedHashMap<String, String>> CACHE = new LinkedHashMap<>();

    private DeviceOptions() {
    }

    /** 当前客户机架构对应的列表文件名后缀。 */
    public static String archSuffix() {
        Config.Arch arch = LimboApplication.arch;
        if (arch == Config.Arch.arm || arch == Config.Arch.arm64) {
            return "arm";
        }
        if (arch == Config.Arch.ia64 || arch == Config.Arch.ia64w) {
            return "ia64";
        }
        return "x86";
    }

    /** 例如 archFile("cpu") -> devices/cpu.x86.json。 */
    public static String archFile(String base) {
        return DIR + base + "." + archSuffix() + ".json";
    }

    public static String machineTypesFile() {
        return archFile("machine_types");
    }

    public static String cpuFile() {
        return archFile("cpu");
    }

    public static String nicFile() {
        return archFile("nic_cards");
    }

    public static String vgaFile() {
        return archFile("vga");
    }

    /**
     * USB 控制器列表：IA-64 分支缺少 xHCI 设备，因此单独一份；x86/arm 共用。
     */
    public static String usbControllerFile() {
        Config.Arch arch = LimboApplication.arch;
        boolean ia64 = arch == Config.Arch.ia64 || arch == Config.Arch.ia64w;
        return DIR + "usb_controllers." + (ia64 ? "ia64" : "x86") + ".json";
    }

    /** 读取并缓存一个列表文件，保持 JSON 中的键顺序。 */
    public static synchronized LinkedHashMap<String, String> load(Context context, String file) {
        LinkedHashMap<String, String> cached = CACHE.get(file);
        if (cached != null) {
            return cached;
        }
        LinkedHashMap<String, String> map = new LinkedHashMap<>();
        Context ctx = context != null ? context : LimboApplication.getInstance();
        if (ctx == null) {
            Log.w(TAG, "无法读取 " + file + "：Context 为空");
            return map;
        }
        try (InputStream in = ctx.getAssets().open(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            JSONObject object = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                map.put(key, object.optString(key, ""));
            }
        } catch (Exception e) {
            Log.e(TAG, "读取设备列表失败: " + file, e);
        }
        CACHE.put(file, map);
        return map;
    }

    /** 设备名列表（即 JSON 的键），顺序与文件一致。 */
    public static ArrayList<String> names(Context context, String file) {
        return new ArrayList<>(load(context, file).keySet());
    }

    /**
     * 返回选中设备对应的 QEMU 参数片段；找不到时返回 null。
     *
     * <p>兼容旧数据库里带本地化后缀的值（例如 {@code "usb-tablet （修复鼠标）"}）：
     * 精确匹配失败后，会尝试用 JSON 的某个键作为前缀来匹配。
     */
    public static String argsFor(Context context, String file, String name) {
        if (name == null) {
            return null;
        }
        LinkedHashMap<String, String> map = load(context, file);
        String value = map.get(name);
        if (value != null) {
            return value;
        }
        String bestKey = null;
        for (String key : map.keySet()) {
            if (key.isEmpty() || !name.startsWith(key)) {
                continue;
            }
            char next = name.length() > key.length() ? name.charAt(key.length()) : ' ';
            if (next != ' ' && next != '(' && next != '（') {
                continue;
            }
            if (bestKey == null || key.length() > bestKey.length()) {
                bestKey = key;
            }
        }
        return bestKey != null ? map.get(bestKey) : null;
    }
}
