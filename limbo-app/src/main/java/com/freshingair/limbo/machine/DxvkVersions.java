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
 * {@code libdxvk_d3d9_<版本数字>.so}（1.10.3 -> libdxvk_d3d9_1103.so）。
 * APK 里没有那个版本时，QEMU 会打一行提示后退回默认构建 libdxvk_d3d9.so，
 * 也就是 Makefile 里 {@code DXVK_DEFAULT_VERSION} 那一份。
 *
 * <p>默认 2.7.1（和 Makefile 里 {@code DXVK_TAG} 的默认值一致，也是唯一能直接
 * 用 NDK 编出 ELF 版本的一份）。1.10.3 也列在下拉框里，但上游没有 native
 * （SDL2 WSI）构建，想真的编出这个版本得把 dxvk-native 的 WSI 移植回去；在那
 * 之前构建阶段会跳过它，选中它时运行时退回默认构建。
 */
public final class DxvkVersions {
    /** 不指定版本，直接用引擎里的默认构建。 */
    public static final String AUTO = "auto";

    /** 未设置时的默认选择。 */
    public static final String DEFAULT = "2.7.1";

    /** 下拉框顺序。 */
    public static final String[] OPTIONS = {
            "2.7.1",
            "1.10.3",
    };

    private DxvkVersions() {
    }

    /** 版本号去掉点/横线，得到 native 库名后缀：1.10.3 -> 1103。 */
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
