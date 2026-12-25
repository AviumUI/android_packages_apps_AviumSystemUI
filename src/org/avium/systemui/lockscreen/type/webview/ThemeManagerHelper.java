/*
 * Copyright (C) 2025-2026 The AviumUI Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.avium.systemui.lockscreen.type.webview;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class ThemeManagerHelper {
    private static final String THEME_DIR = "lockscreen_themes";
    private static final String CURRENT_THEME_LINK = "current";
    private static final long MAX_UNCOMPRESSED_BYTES = 50L * 1024L * 1024L;
    private static final int MAX_ZIP_ENTRIES = 500;

    private File mThemeBaseDir;
    private File mCurrentThemeDir;
    private final ConcurrentHashMap<String, byte[]> mResourceCache;

    public ThemeManagerHelper(File filesDir) {
        mThemeBaseDir = new File(filesDir, THEME_DIR);
        mCurrentThemeDir = new File(mThemeBaseDir, CURRENT_THEME_LINK);
        mResourceCache = new ConcurrentHashMap<>();
        initThemeDirectory();
    }

    private void initThemeDirectory() {
        if (!mThemeBaseDir.exists()) {
            mThemeBaseDir.mkdirs();
        }
    }

    public File getCurrentThemeDir() {
        return mCurrentThemeDir;
    }

    public Map<String, byte[]> getResourceCache() {
        return mResourceCache;
    }

    public void cacheThemeResources() {
        if (!mCurrentThemeDir.exists()) {
            mResourceCache.clear();
            return;
        }
        Map<String, byte[]> freshCache = new HashMap<>();
        long[] totalBytes = new long[] {0L};
        cacheDirectory(mCurrentThemeDir, "", freshCache, totalBytes);
        mResourceCache.keySet().retainAll(freshCache.keySet());
        mResourceCache.putAll(freshCache);
    }

    private int cacheDirectory(File dir, String relativePath,
            Map<String, byte[]> target, long[] totalBytes) {
        File[] files = dir.listFiles();
        if (files == null) return 0;

        int count = 0;
        for (File file : files) {
            if (target.size() >= MAX_ZIP_ENTRIES) {
                break;
            }
            String path = relativePath.isEmpty() ? file.getName() : relativePath + "/" + file.getName();
            if (file.isDirectory()) {
                count += cacheDirectory(file, path, target, totalBytes);
            } else {
                long len = file.length();
                if (len < 0 || totalBytes[0] + len > MAX_UNCOMPRESSED_BYTES) {
                    continue;
                }
                try (FileInputStream fis = new FileInputStream(file)) {
                    byte[] data = new byte[(int) len];
                    int offset = 0;
                    int read;
                    while (offset < data.length
                            && (read = fis.read(data, offset, data.length - offset)) > 0) {
                        offset += read;
                    }
                    target.put(path, data);
                    totalBytes[0] += data.length;
                    count++;
                } catch (IOException e) {
                }
            }
        }
        return count;
    }

    private static boolean isValidThemeName(String themeName) {
        if (themeName == null || themeName.isEmpty() || ".".equals(themeName)) {
            return false;
        }
        return !themeName.contains("/") && !themeName.contains("\\") && !themeName.contains("..");
    }

    public boolean processThemeZip(String zipPath, String themeName) {
        if (zipPath == null || zipPath.isEmpty() || !isValidThemeName(themeName)) {
            return false;
        }
        File savedZipFile = new File(mThemeBaseDir, "theme_" + themeName + ".zip");
        File themeDir = new File(mThemeBaseDir, themeName);
        File tempThemeDir = new File(mThemeBaseDir, themeName + "_temp_" + System.currentTimeMillis());

        try {
            String baseCanonical = mThemeBaseDir.getCanonicalPath() + File.separator;
            if (!themeDir.getCanonicalPath().startsWith(baseCanonical)
                    || !tempThemeDir.getCanonicalPath().startsWith(baseCanonical)
                    || !savedZipFile.getCanonicalPath().startsWith(baseCanonical)) {
                return false;
            }

            File zipFile = new File(zipPath);
            if (!zipFile.isFile()) {
                return false;
            }

            try (FileInputStream fis = new FileInputStream(zipFile);
                    FileOutputStream fos = new FileOutputStream(savedZipFile)) {
                byte[] buffer = new byte[8192];
                int len;
                while ((len = fis.read(buffer)) > 0) {
                    fos.write(buffer, 0, len);
                }
            }

            tempThemeDir.mkdirs();
            String destDirCanonical = tempThemeDir.getCanonicalPath() + File.separator;

            try (ZipFile zip = new ZipFile(savedZipFile)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                int entryCount = 0;
                long totalBytes = 0L;
                while (entries.hasMoreElements()) {
                    entryCount++;
                    if (entryCount > MAX_ZIP_ENTRIES) {
                        throw new IOException("Theme zip exceeds maximum entry limit");
                    }
                    ZipEntry entry = entries.nextElement();
                    if (entry.getSize() > MAX_UNCOMPRESSED_BYTES) {
                        throw new IOException("Theme zip entry exceeds uncompressed size limit");
                    }
                    String entryName = entry.getName();
                    File outFile = new File(tempThemeDir, entryName);
                    String outCanonical = outFile.getCanonicalPath();
                    if (!outCanonical.startsWith(destDirCanonical)
                            && !outCanonical.equals(tempThemeDir.getCanonicalPath())) {
                        throw new IOException("Theme zip path traversal rejected");
                    }

                    if (entry.isDirectory()) {
                        outFile.mkdirs();
                    } else {
                        File parent = outFile.getParentFile();
                        if (parent != null) {
                            parent.mkdirs();
                        }
                        try (InputStream is = zip.getInputStream(entry);
                                FileOutputStream entryFos = new FileOutputStream(outFile)) {
                            byte[] buf = new byte[4096];
                            int l;
                            while ((l = is.read(buf)) > 0) {
                                totalBytes += l;
                                if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                                    throw new IOException("Theme zip exceeds uncompressed size limit");
                                }
                                entryFos.write(buf, 0, l);
                            }
                        }
                    }
                }
            }

            File indexFile = new File(tempThemeDir, "index.html");
            if (!indexFile.exists()) {
                deleteDirectory(tempThemeDir);
                return false;
            }

            if (themeDir.exists()) {
                deleteDirectory(themeDir);
            }
            if (!tempThemeDir.renameTo(themeDir)) {
                deleteDirectory(tempThemeDir);
                return false;
            }

            File currentLink = new File(mThemeBaseDir, CURRENT_THEME_LINK);
            if (currentLink.exists() || java.nio.file.Files.isSymbolicLink(currentLink.toPath())) {
                deleteDirectory(currentLink);
            }

            try {
                java.nio.file.Files.createSymbolicLink(currentLink.toPath(), themeDir.toPath());
            } catch (Exception e) {
                return false;
            }

            return true;

        } catch (Exception e) {
            if (tempThemeDir.exists()) {
                deleteDirectory(tempThemeDir);
            }
            return false;
        } finally {
            if (savedZipFile.exists()) {
                savedZipFile.delete();
            }
        }
    }

    private boolean deleteDirectory(File dir) {
        if (dir.isDirectory() && !java.nio.file.Files.isSymbolicLink(dir.toPath())) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File file : files) {
                    deleteDirectory(file);
                }
            }
        }
        return dir.delete();
    }
}
