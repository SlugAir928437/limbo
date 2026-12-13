package com.freshingair.limbo.machine;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import com.freshingair.limbo.main.BuildFeatures;
import com.freshingair.limbo.main.Config;
import com.freshingair.limbo.main.LimboApplication;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 可选设备列表的 JSON 定义（存放在 APK 的 assets/devices 下）。
 *
 * <p>每个 JSON 是一个有序对象，键为下拉框里显示的名称。值可以是：
 * <ul>
 *   <li>字符串：选中该项时追加到 QEMU 命令行里的参数片段（旧格式）；</li>
 *   <li>对象：完整描述，支持
 *     <ul>
 *       <li>{@code args}：QEMU 参数片段；</li>
 *       <li>{@code arch}：可用架构列表（{@code x86}/{@code x86_64}/{@code arm}/
 *           {@code arm64}/{@code ia64}/{@code ia64w}，{@code *} 或缺省表示全部）；</li>
 *       <li>{@code features}：需要的构建特性（{@code sdl}/{@code gtk}/{@code spice}/
 *           {@code agl}/{@code kvm}/{@code gunyah}/{@code gzvm}/{@code henge}/
 *           {@code virgl}/{@code venus}）；</li>
 *       <li>{@code minSdk}：最低 Android API 级别；</li>
 *       <li>{@code mode}：保存到数据库里的值（加速器用）；</li>
 *       <li>{@code append}：条件后缀表 {@code {条件: 追加片段}}，满足条件时把片段
 *           追加到 {@code args} 末尾。条件以 {@code !} 取反；{@code always} 表示
 *           无条件追加；{@code arch=<x86|...>} 按客户机架构匹配；其余条件名对应
 *           运行期设置或构建特性（{@code disableI8042}、{@code enableNvram}、
 *           {@code disableTSC}、{@code mttcg}、{@code venus} 等）。片段里的
 *           {@code {nvram}} 会替换为当前 NVRAM 路径。</li>
 *       <li>{@code appendon}：加速器专用后缀表，数组元素为 {@code {目标: 追加片段}}，
 *           选中该加速器时把片段追加到目标选项的 {@code args} 末尾（目前支持
 *           {@code machine}），例如 {@code "appendon": [{"machine":
 *           ",gic-version=3,secure=off"}]}。</li>
 *     </ul>
 *   </li>
 * </ul>
 *
 * <p>架构相关的列表（机型、CPU、网卡、显卡、USB 控制器）使用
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

    private static final Map<String, LinkedHashMap<String, Option>> CACHE = new LinkedHashMap<>();

    private DeviceOptions() {
    }

    /** JSON 中的一个可选项：参数片段 + 可用条件 + 末尾追加规则。 */
    public static final class Option {
        public final String name;
        public final String args;
        public final String mode;
        public final List<String> arch;
        public final List<String> features;
        public final int minSdk;
        public final Map<String, String> append;
        public final Map<String, String> appendOn;

        Option(String name, String args, String mode, List<String> arch,
               List<String> features, int minSdk, Map<String, String> append,
               Map<String, String> appendOn) {
            this.name = name;
            this.args = args;
            this.mode = mode;
            this.arch = arch;
            this.features = features;
            this.minSdk = minSdk;
            this.append = append;
            this.appendOn = appendOn;
        }

        /** 当前客户机架构是否在可用列表里（空列表或 {@code *} 表示全部）。 */
        public boolean matchesArch(Config.Arch current) {
            if (arch == null || arch.isEmpty() || arch.contains("*")) {
                return true;
            }
            return current != null && arch.contains(current.name());
        }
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
    public static synchronized LinkedHashMap<String, Option> loadOptions(Context context, String file) {
        LinkedHashMap<String, Option> cached = CACHE.get(file);
        if (cached != null) {
            return cached;
        }
        LinkedHashMap<String, Option> map = new LinkedHashMap<>();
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
                map.put(key, parseOption(key, object.opt(key)));
            }
        } catch (Exception e) {
            Log.e(TAG, "读取设备列表失败: " + file, e);
        }
        CACHE.put(file, map);
        return map;
    }

    private static Option parseOption(String key, Object value) {
        if (!(value instanceof JSONObject)) {
            String args = value == null ? "" : String.valueOf(value);
            return new Option(key, args, null, new ArrayList<String>(),
                    new ArrayList<String>(), 0, new LinkedHashMap<String, String>(),
                    new LinkedHashMap<String, String>());
        }
        JSONObject object = (JSONObject) value;
        String args = object.optString("args", "");
        String mode = object.has("mode") ? object.optString("mode", null) : null;
        List<String> arch = readStringList(object, "arch");
        List<String> features = readStringList(object, "features");
        if (features.isEmpty() && object.has("feature")) {
            String feature = object.optString("feature", "");
            if (!feature.isEmpty()) {
                features.add(feature);
            }
        }
        int minSdk = object.optInt("minSdk", 0);
        LinkedHashMap<String, String> append = new LinkedHashMap<>();
        JSONObject appendObject = object.optJSONObject("append");
        if (appendObject != null) {
            Iterator<String> appendKeys = appendObject.keys();
            while (appendKeys.hasNext()) {
                String condition = appendKeys.next();
                append.put(condition, appendObject.optString(condition, ""));
            }
        }
        LinkedHashMap<String, String> appendOn = new LinkedHashMap<>();
        JSONArray appendOnArray = object.optJSONArray("appendon");
        if (appendOnArray != null) {
            for (int i = 0; i < appendOnArray.length(); i++) {
                JSONObject target = appendOnArray.optJSONObject(i);
                if (target == null) {
                    continue;
                }
                Iterator<String> targetKeys = target.keys();
                while (targetKeys.hasNext()) {
                    String name = targetKeys.next();
                    appendOn.put(name, target.optString(name, ""));
                }
            }
        }
        return new Option(key, args, mode, arch, features, minSdk, append, appendOn);
    }

    private static List<String> readStringList(JSONObject object, String field) {
        ArrayList<String> list = new ArrayList<>();
        JSONArray array = object.optJSONArray(field);
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, "");
                if (!value.isEmpty()) {
                    list.add(value);
                }
            }
        }
        return list;
    }

    /** 设备名列表（即 JSON 的键），顺序与文件一致。 */
    public static ArrayList<String> names(Context context, String file) {
        return new ArrayList<>(loadOptions(context, file).keySet());
    }

    /** 查找选中项（兼容旧数据库里带本地化后缀的值）；找不到时返回 null。 */
    public static Option entryFor(Context context, String file, String name) {
        if (name == null) {
            return null;
        }
        LinkedHashMap<String, Option> map = loadOptions(context, file);
        Option value = map.get(name);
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

    /**
     * 返回选中设备对应的 QEMU 参数片段；找不到时返回 null。
     *
     * <p>兼容旧数据库里带本地化后缀的值（例如 {@code "usb-tablet （修复鼠标）"}）：
     * 精确匹配失败后，会尝试用 JSON 的某个键作为前缀来匹配。
     */
    public static String argsFor(Context context, String file, String name) {
        Option option = entryFor(context, file, name);
        return option != null ? option.args : null;
    }

    /** 当前架构下该选项是否出现在可用列表里（只看 arch，不看构建特性）。 */
    public static boolean isArchAvailable(Context context, String file, String name) {
        Option option = entryFor(context, file, name);
        return option != null && option.matchesArch(LimboApplication.arch);
    }

    /** 按 JSON 里的 arch / features / minSdk 判断选项在当前构建中是否可用。 */
    public static boolean isAvailable(Option option, Config.Arch arch) {
        if (option == null || !option.matchesArch(arch)) {
            return false;
        }
        if (option.minSdk > 0 && Build.VERSION.SDK_INT < option.minSdk) {
            return false;
        }
        for (String feature : option.features) {
            if (!featureEnabled(feature)) {
                return false;
            }
        }
        return true;
    }

    /** 把 JSON 里的条件后缀追加到选中项的参数末尾。 */
    public static String appendFor(Context context, String file, String name) {
        return appendFor(entryFor(context, file, name));
    }

    public static String appendFor(Option option) {
        if (option == null || option.append.isEmpty()) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, String> entry : option.append.entrySet()) {
            if (conditionMatches(entry.getKey())) {
                result.append(fillPlaceholders(entry.getValue()));
            }
        }
        return result.toString();
    }

    /** 读取选项声明的 appendon 后缀，例如加速器的 {@code machine} 后缀。 */
    public static String appendOnFor(Context context, String file, String name, String target) {
        return appendOnFor(entryFor(context, file, name), target);
    }

    public static String appendOnFor(Option option, String target) {
        if (option == null || option.appendOn.isEmpty()) {
            return "";
        }
        String suffix = option.appendOn.get(target);
        return suffix == null ? "" : fillPlaceholders(suffix);
    }

    /**
     * 条件名 → 运行期设置/构建特性；支持 {@code !} 取反、{@code &} 组合，
     * 以及 {@code arch=<x86|x86_64|arm|arm64|ia64|ia64w>} 架构条件。
     */
    private static boolean conditionMatches(String condition) {
        if (condition == null || condition.isEmpty()) {
            return false;
        }
        for (String part : condition.split("&")) {
            if (!singleConditionMatches(part.trim())) {
                return false;
            }
        }
        return true;
    }

    private static boolean singleConditionMatches(String condition) {
        boolean negate = condition.startsWith("!");
        String name = negate ? condition.substring(1) : condition;
        boolean value;
        Machine machine = MachineController.getInstance().getMachine();
        if (name.startsWith("arch=")) {
            String expected = name.substring("arch=".length());
            value = LimboApplication.arch != null && expected.equals(LimboApplication.arch.name());
        } else {
            switch (name) {
                case "always":
                case "*":
                    value = true;
                    break;
                case "disableI8042":
                    value = machine != null && machine.getDisableI8042() == 1;
                    break;
                case "enableNvram":
                    value = machine != null && machine.getEnableNvram() == 1;
                    break;
                case "disableTSC":
                    value = machine != null && machine.getDisableTSC() == 1;
                    break;
                case "mttcg":
                    value = machine != null && machine.getEnableMTTCG() != 0;
                    break;
                default:
                    value = featureEnabled(name);
                    break;
            }
        }
        return negate != value;
    }

    private static boolean featureEnabled(String feature) {
        if (feature == null || feature.isEmpty()) {
            return true;
        }
        switch (feature) {
            case "sdl":
                return Config.enable_SDL;
            case "gtk":
                return BuildFeatures.gtk();
            case "spice":
                return BuildFeatures.spice();
            case "agl":
                return Config.enableAgl;
            case "kvm":
                return Config.enableKVM;
            case "gunyah":
                return Config.enableGunyah;
            case "gzvm":
                return Config.enableGZVM;
            case "henge":
                return Config.enableHenge;
            case "virgl":
                return BuildFeatures.virgl();
            case "venus":
                return BuildFeatures.virglVenus();
            default:
                // 未知特性不阻塞，交给 QEMU 引擎自行处理
                return true;
        }
    }

    private static String fillPlaceholders(String suffix) {
        if (suffix == null) {
            return "";
        }
        if (!suffix.contains("{nvram}")) {
            return suffix;
        }
        Machine machine = MachineController.getInstance().getMachine();
        String path = machine != null ? machine.getNvramPath() : null;
        if (path == null || path.trim().isEmpty()) {
            path = LimboApplication.getNvramFile();
        }
        return suffix.replace("{nvram}", path);
    }
}
