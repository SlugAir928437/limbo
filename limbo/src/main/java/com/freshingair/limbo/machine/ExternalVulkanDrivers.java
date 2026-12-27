/*
 * 本文件属于 Limbo FA。
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 */
package com.freshingair.limbo.machine;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 外部 Vulkan 驱动（PanVK / Turnip）的导入与存储。
 *
 * <p>支持两种输入：
 * <ul>
 *   <li>驱动包（如 {@code *.adpkg.zip}）：ZIP 根目录（或子目录）里有
 *       {@code meta.json} 和一个 {@code .so}，{@code meta.json} 的
 *       {@code libraryName} 指定要加载的库；</li>
 *   <li>单个 {@code .so} 文件（按文件名识别 PanVK / Turnip）。</li>
 * </ul>
 *
 * <p>驱动会解压到应用私有目录 {@code filesDir/vulkan_drivers/<id>/}，
 * 运行时把该 {@code .so} 的绝对路径交给随包的 Khronos loader
 * （见 {@code VMExecutor#applyVulkanLoaderMode}）。
 */
public final class ExternalVulkanDrivers {
    private static final String TAG = "ExternalVulkanDrivers";
    private static final String DIR_NAME = "vulkan_drivers";
    private static final String META_FILE = "driver.json";
    private static final long MAX_PACKAGE_BYTES = 256L * 1024 * 1024;
    private static final long MAX_LIBRARY_BYTES = 192L * 1024 * 1024;
    private static final int MAX_META_BYTES = 1024 * 1024;

    public static final String TYPE_PANVK = "panvk";
    public static final String TYPE_TURNIP = "turnip";
    public static final String TYPE_VULKAN = "vulkan";

    /** 已导入驱动在应用私有目录中的元数据。 */
    public static final class Driver {
        public final String id;
        public final String name;
        public final String description;
        public final String author;
        public final String packageVersion;
        public final String vendor;
        public final String driverVersion;
        public final String libraryName;
        public final String type;
        public final String abi;
        public final int minApi;
        public final long size;
        public final long importedAt;

        Driver(String id, String name, String description, String author,
               String packageVersion, String vendor, String driverVersion,
               String libraryName, String type, String abi, int minApi,
               long size, long importedAt) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.author = author;
            this.packageVersion = packageVersion;
            this.vendor = vendor;
            this.driverVersion = driverVersion;
            this.libraryName = libraryName;
            this.type = type;
            this.abi = abi;
            this.minApi = minApi;
            this.size = size;
            this.importedAt = importedAt;
        }

        public String typeLabel() {
            switch (type) {
                case TYPE_PANVK:
                    return "PanVK";
                case TYPE_TURNIP:
                    return "Turnip";
                default:
                    return "Vulkan";
            }
        }

        /** 设置页下拉框里显示的文本。 */
        public String displayLabel() {
            StringBuilder sb = new StringBuilder();
            String typeText = typeLabel();
            if (name.toLowerCase(Locale.ROOT).contains(typeText.toLowerCase(Locale.ROOT))) {
                sb.append(name);
            } else {
                sb.append(typeText).append(" · ").append(name);
            }
            if (packageVersion != null && !packageVersion.isEmpty()
                    && !name.contains(packageVersion)) {
                sb.append(" (").append(packageVersion).append(')');
            }
            return sb.toString();
        }
    }

    private ExternalVulkanDrivers() {
    }

    /** 导入一个驱动包或单个 .so，返回保存后的驱动信息。 */
    public static Driver importFromUri(Context context, Uri uri) throws Exception {
        if (uri == null) {
            throw new IllegalArgumentException("未选择文件");
        }
        String displayName = queryDisplayName(context, uri);
        File temp = File.createTempFile("vulkan-driver-", ".pkg", context.getCacheDir());
        try {
            copyUriToFile(context, uri, temp);
            if (temp.length() == 0) {
                throw new IOException("文件为空");
            }
            byte[] header = readHeader(temp, 4);
            if (isElf(header)) {
                return importRawLibrary(context, temp, displayName);
            }
            if (isZip(header)) {
                return importZipPackage(context, temp);
            }
            throw new IOException("无法识别的驱动文件：需要 .adpkg.zip（含 meta.json 与 .so）或 .so");
        } finally {
            if (temp.exists() && !temp.delete()) {
                Log.w(TAG, "无法删除临时文件 " + temp);
            }
        }
    }

    /** 扫描应用私有目录里已导入的驱动，按导入时间倒序排列。 */
    public static List<Driver> list(Context context) {
        List<Driver> drivers = new ArrayList<>();
        File root = driversDir(context);
        File[] children = root.listFiles();
        if (children == null) {
            return drivers;
        }
        for (File child : children) {
            if (!child.isDirectory()) {
                continue;
            }
            Driver driver = readDriver(child);
            if (driver != null && new File(child, driver.libraryName).isFile()) {
                drivers.add(driver);
            }
        }
        Collections.sort(drivers, (a, b) -> {
            int cmp = Long.compare(b.importedAt, a.importedAt);
            if (cmp != 0) {
                return cmp;
            }
            return a.name.compareToIgnoreCase(b.name);
        });
        return drivers;
    }

    /** 按 id 查找驱动；不存在或库文件缺失时返回 null。 */
    public static Driver find(Context context, String id) {
        if (id == null || id.isEmpty()
                || id.contains("/") || id.contains("\\") || id.contains("..")) {
            return null;
        }
        File dir = new File(driversDir(context), id);
        if (!dir.isDirectory()) {
            return null;
        }
        Driver driver = readDriver(dir);
        if (driver == null || !new File(dir, driver.libraryName).isFile()) {
            return null;
        }
        return driver;
    }

    /** 返回驱动 .so 的绝对路径；找不到时返回 null。 */
    public static String getLibraryPath(Context context, String id) {
        Driver driver = find(context, id);
        if (driver == null) {
            return null;
        }
        return new File(new File(driversDir(context), id), driver.libraryName).getAbsolutePath();
    }

    private static File driversDir(Context context) {
        File dir = new File(context.getFilesDir(), DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) {
            Log.w(TAG, "无法创建驱动目录 " + dir);
        }
        return dir;
    }

    private static Driver importZipPackage(Context context, File archive) throws Exception {
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry metaEntry = findEntry(zip, "meta.json");
            JSONObject meta = new JSONObject();
            if (metaEntry != null) {
                meta = new JSONObject(readText(zip, metaEntry, MAX_META_BYTES));
            }
            String libraryName = meta.optString("libraryName", "").trim();
            ZipEntry libraryEntry = null;
            if (isSafeLibraryName(libraryName)) {
                libraryEntry = findLibraryEntry(zip, libraryName);
            }
            if (libraryEntry == null) {
                libraryEntry = findFirstLibrary(zip);
                if (libraryEntry != null) {
                    libraryName = baseName(libraryEntry.getName());
                }
            }
            if (libraryEntry == null) {
                throw new IOException("驱动包中没有找到 .so 库"
                        + (libraryName.isEmpty() ? "" : "（meta.json libraryName=" + libraryName + "）"));
            }
            if (!isSafeLibraryName(libraryName)) {
                throw new IOException("驱动库名不合法: " + libraryName);
            }
            long declaredSize = libraryEntry.getSize();
            if (declaredSize > MAX_LIBRARY_BYTES) {
                throw new IOException("驱动库过大: " + declaredSize + " 字节");
            }
            try (InputStream in = zip.getInputStream(libraryEntry)) {
                return install(context, meta, libraryName, in);
            }
        }
    }

    private static Driver importRawLibrary(Context context, File soFile, String displayName) throws Exception {
        String pickedName = displayName == null ? "" : baseName(displayName);
        String libraryName = isSafeLibraryName(pickedName) ? pickedName : "libvulkan_external.so";
        JSONObject meta = new JSONObject();
        meta.put("schemaVersion", 1);
        meta.put("name", pickedName.isEmpty() ? libraryName : pickedName);
        meta.put("libraryName", libraryName);
        meta.put("description", "Imported from " + (displayName == null ? libraryName : displayName));
        try (InputStream in = new FileInputStream(soFile)) {
            return install(context, meta, libraryName, in);
        }
    }

    private static Driver install(Context context, JSONObject meta, String libraryName,
                                  InputStream libraryStream) throws Exception {
        File root = driversDir(context);
        String id = makeId(meta, libraryName);
        File tempDir = new File(root, ".import-" + UUID.randomUUID());
        if (!tempDir.mkdirs()) {
            throw new IOException("无法创建驱动目录");
        }
        try {
            File tempLibrary = new File(tempDir, libraryName);
            String abi = copyAndValidateElf(libraryStream, tempLibrary);
            validateAbi(abi);

            int minApi = meta.optInt("minApi", 0);
            if (minApi > Build.VERSION.SDK_INT) {
                throw new IOException("驱动要求 Android API " + minApi
                        + "，当前设备为 " + Build.VERSION.SDK_INT);
            }

            String name = meta.optString("name", "").trim();
            if (name.isEmpty()) {
                name = libraryName;
            }
            String description = meta.optString("description", "");
            String author = meta.optString("author", "");
            String packageVersion = meta.optString("packageVersion", "");
            String vendor = meta.optString("vendor", "");
            String driverVersion = meta.optString("driverVersion", "");
            String type = classify(libraryName, name, description, author, vendor, driverVersion);
            long size = tempLibrary.length();
            long importedAt = System.currentTimeMillis();

            JSONObject out = new JSONObject();
            out.put("schemaVersion", meta.optInt("schemaVersion", 1));
            out.put("id", id);
            out.put("name", name);
            out.put("description", description);
            out.put("author", author);
            out.put("packageVersion", packageVersion);
            out.put("vendor", vendor);
            out.put("driverVersion", driverVersion);
            out.put("libraryName", libraryName);
            out.put("type", type);
            out.put("abi", abi);
            out.put("minApi", minApi);
            out.put("size", size);
            out.put("importedAt", importedAt);
            writeText(new File(tempDir, META_FILE), out.toString(2));

            File target = new File(root, id);
            if (target.exists() && !deleteRecursively(target)) {
                throw new IOException("无法替换已有驱动 " + id);
            }
            if (!tempDir.renameTo(target)) {
                throw new IOException("无法保存驱动到 " + target);
            }
            Driver driver = readDriver(target);
            if (driver == null) {
                throw new IOException("保存驱动元数据失败");
            }
            return driver;
        } finally {
            if (tempDir.exists()) {
                deleteRecursively(tempDir);
            }
        }
    }

    private static String copyAndValidateElf(InputStream in, File target) throws IOException {
        byte[] header = new byte[64];
        int headerRead = readFully(in, header, 0, header.length);
        if (headerRead < 20 || !isElf(header)) {
            throw new IOException("驱动库不是有效的 ELF .so 文件");
        }
        if (header[4] != 2) {
            throw new IOException("仅支持 64 位 ELF 驱动库");
        }
        int machine = (header[18] & 0xff) | ((header[19] & 0xff) << 8);
        String abi = abiName(machine);
        if (abi == null) {
            throw new IOException("不支持的驱动架构（ELF machine=" + machine + "）");
        }
        try (FileOutputStream out = new FileOutputStream(target)) {
            long total = 0;
            out.write(header, 0, headerRead);
            total += headerRead;
            byte[] buffer = new byte[32768];
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_LIBRARY_BYTES) {
                    throw new IOException("驱动库过大（超过 " + MAX_LIBRARY_BYTES + " 字节）");
                }
                out.write(buffer, 0, read);
            }
            out.flush();
        }
        return abi;
    }

    private static void validateAbi(String abi) throws IOException {
        String[] supported = Build.SUPPORTED_ABIS;
        if (supported != null) {
            for (String item : supported) {
                if (abi.equals(item)) {
                    return;
                }
            }
        }
        throw new IOException("驱动架构 " + abi + " 与当前设备不兼容");
    }

    /** 从 ELF machine 得到 Android ABI 名；未知时返回 null。 */
    private static String abiName(int machine) {
        switch (machine) {
            case 183:
                return "arm64-v8a";
            case 62:
                return "x86_64";
            case 40:
                return "armeabi-v7a";
            case 3:
                return "x86";
            default:
                return null;
        }
    }

    private static String classify(String libraryName, String name, String description,
                                   String author, String vendor, String driverVersion) {
        String lib = libraryName == null ? "" : libraryName.toLowerCase(Locale.ROOT);
        if (lib.contains("panvk") || lib.contains("panfrost")) {
            return TYPE_PANVK;
        }
        if (lib.contains("turnip") || lib.contains("freedreno")) {
            return TYPE_TURNIP;
        }
        String haystack = ((name == null ? "" : name) + " "
                + (description == null ? "" : description) + " "
                + (author == null ? "" : author) + " "
                + (vendor == null ? "" : vendor) + " "
                + (driverVersion == null ? "" : driverVersion)).toLowerCase(Locale.ROOT);
        if (haystack.contains("panvk") || haystack.contains("panfrost")) {
            return TYPE_PANVK;
        }
        if (haystack.contains("turnip") || haystack.contains("freedreno")) {
            return TYPE_TURNIP;
        }
        return TYPE_VULKAN;
    }

    private static String makeId(JSONObject meta, String libraryName) throws Exception {
        String key = libraryName + "|" + meta.optString("name", "") + "|"
                + meta.optString("packageVersion", "") + "|"
                + meta.optString("driverVersion", "") + "|"
                + meta.optString("vendor", "");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(key.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < 8 && i < hash.length; i++) {
            hex.append(String.format(Locale.ROOT, "%02x", hash[i] & 0xff));
        }
        return hex.toString();
    }

    private static Driver readDriver(File dir) {
        File metaFile = new File(dir, META_FILE);
        if (!metaFile.isFile()) {
            return null;
        }
        try {
            JSONObject object = new JSONObject(readText(metaFile, MAX_META_BYTES));
            String id = object.optString("id", dir.getName());
            String libraryName = object.optString("libraryName", "");
            if (!isSafeLibraryName(libraryName)) {
                return null;
            }
            return new Driver(
                    id,
                    object.optString("name", libraryName),
                    object.optString("description", ""),
                    object.optString("author", ""),
                    object.optString("packageVersion", ""),
                    object.optString("vendor", ""),
                    object.optString("driverVersion", ""),
                    libraryName,
                    object.optString("type", TYPE_VULKAN),
                    object.optString("abi", ""),
                    object.optInt("minApi", 0),
                    object.optLong("size", 0),
                    object.optLong("importedAt", 0));
        } catch (Exception e) {
            Log.w(TAG, "读取驱动元数据失败: " + metaFile, e);
            return null;
        }
    }

    private static void copyUriToFile(Context context, Uri uri, File target) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(target)) {
            if (in == null) {
                throw new IOException("无法打开所选文件");
            }
            byte[] buffer = new byte[32768];
            int read;
            long total = 0;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_PACKAGE_BYTES) {
                    throw new IOException("驱动文件过大（超过 " + MAX_PACKAGE_BYTES + " 字节）");
                }
                out.write(buffer, 0, read);
            }
            out.flush();
        }
    }

    private static String queryDisplayName(Context context, Uri uri) {
        try (Cursor cursor = context.getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "查询文件名失败: " + uri, e);
        }
        String segment = uri.getLastPathSegment();
        return segment == null ? "" : segment;
    }

    private static ZipEntry findEntry(ZipFile zip, String name) {
        ZipEntry exact = zip.getEntry(name);
        if (exact != null && !exact.isDirectory()) {
            return exact;
        }
        return findBestEntry(zip, entry -> entry.getName().equals(name)
                || baseName(entry.getName()).equals(name));
    }

    private static ZipEntry findLibraryEntry(ZipFile zip, String libraryName) {
        return findBestEntry(zip, entry -> baseName(entry.getName()).equals(libraryName));
    }

    private static ZipEntry findFirstLibrary(ZipFile zip) {
        ZipEntry prefixed = findBestEntry(zip, entry -> {
            String base = baseName(entry.getName()).toLowerCase(Locale.ROOT);
            return base.startsWith("libvulkan") && base.endsWith(".so");
        });
        if (prefixed != null) {
            return prefixed;
        }
        return findBestEntry(zip, entry -> entry.getName().toLowerCase(Locale.ROOT).endsWith(".so"));
    }

    private interface EntryFilter {
        boolean accept(ZipEntry entry);
    }

    /** 挑路径层级最浅的匹配条目，避免误选到示例/子目录里的同名库。 */
    private static ZipEntry findBestEntry(ZipFile zip, EntryFilter filter) {
        ZipEntry best = null;
        int bestDepth = Integer.MAX_VALUE;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory() || !filter.accept(entry)) {
                continue;
            }
            String name = entry.getName();
            int depth = 0;
            for (int i = 0; i < name.length(); i++) {
                if (name.charAt(i) == '/') {
                    depth++;
                }
            }
            if (depth < bestDepth) {
                best = entry;
                bestDepth = depth;
            }
        }
        return best;
    }

    private static String readText(ZipFile zip, ZipEntry entry, int maxBytes) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            return readText(in, maxBytes);
        }
    }

    private static String readText(File file, int maxBytes) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return readText(in, maxBytes);
        }
    }

    private static String readText(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (out.size() + read > maxBytes) {
                throw new IOException("文本文件过大");
            }
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeText(File file, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    private static byte[] readHeader(File file, int length) throws IOException {
        byte[] header = new byte[length];
        try (InputStream in = new FileInputStream(file)) {
            int read = readFully(in, header, 0, length);
            if (read == length) {
                return header;
            }
        }
        return new byte[0];
    }

    private static int readFully(InputStream in, byte[] buffer, int offset, int length) throws IOException {
        int total = 0;
        while (total < length) {
            int read = in.read(buffer, offset + total, length - total);
            if (read == -1) {
                break;
            }
            total += read;
        }
        return total;
    }

    private static boolean isElf(byte[] header) {
        return header != null && header.length >= 4
                && header[0] == 0x7f && header[1] == 'E'
                && header[2] == 'L' && header[3] == 'F';
    }

    private static boolean isZip(byte[] header) {
        return header != null && header.length >= 4
                && header[0] == 'P' && header[1] == 'K'
                && (header[2] == 3 || header[2] == 5 || header[2] == 7);
    }

    private static String baseName(String path) {
        if (path == null) {
            return "";
        }
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private static boolean isSafeLibraryName(String name) {
        if (name == null) {
            return false;
        }
        String trimmed = name.trim();
        if (trimmed.length() <= 3 || !trimmed.endsWith(".so") || trimmed.startsWith(".")) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static boolean deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return true;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        return file.delete();
    }
}
