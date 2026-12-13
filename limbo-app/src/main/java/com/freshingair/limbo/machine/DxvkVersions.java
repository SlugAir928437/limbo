/*
 * 本文件属于 Limbo FA。
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 */
package com.freshingair.limbo.machine;

/**
 * vmvga 3D 后端可选的 DXVK 版本。
 *
 * <p>候选值必须和 jni/Makefile 里 {@code DXVK_VERSIONS} 构建出来的版本对得上：
 * 运行时由 {@code -device vmvga,dxvk-version=<版本>} 传给 QEMU，QEMU 去加载
 * {@code libdxvk_d3d9_<版本数字>.so}（3.0.1 -> libdxvk_d3d9_301.so）。
 * APK 里没有那个版本时，QEMU 会打一行提示后退回默认构建 libdxvk_d3d9.so，
 * 也就是 Makefile 里 {@code DXVK_DEFAULT_VERSION} 那一份。
 *
 * <p>默认 2.7.1（和 Makefile 里 {@code DXVK_VERSIONS} 的第一项一致）。3.0.1
 * 同样带 native（SDL2 WSI）构建，构建阶段会为它换用 dxvk-3.0.1-*.patch；
 * 两份都随 APK 分发，可在设置里切换。
 */
public final class DxvkVersions {
    /** 不指定版本，直接用引擎里的默认构建。 */
    public static final String AUTO = "auto";

    /** 未设置时的默认选择。 */
    public static final String DEFAULT = "2.7.1";

    /** 下拉框顺序。 */
    public static final String[] OPTIONS = {
            "2.7.1",
            "3.0.1",
    };

    private DxvkVersions() {
    }

    /** 版本号去掉点/横线，得到 native 库名后缀：3.0.1 -> 301。 */
    public static String sonameSuffix(String version) {
        if (version == null) {
            return "";
        }
        StringBuilder suffix = new StringBuilder();
        for (int i = 0; i < version.length(); i++) {
            char c = version.charAt(i);
            if (c == '.' || c == '-' || c == '_') {
                continue;
            }
            if (!Character.isDigit(c)) {
                return "";
            }
            suffix.append(c);
        }
        return suffix.toString();
    }

    /** 是否需要往 vmvga 参数里补 dxvk-version（auto/空串不需要）。 */
    public static boolean isExplicit(String version) {
        return version != null && !version.isEmpty()
                && !AUTO.equalsIgnoreCase(version);
    }
}
