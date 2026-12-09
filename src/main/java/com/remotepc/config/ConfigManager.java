package com.remotepc.config;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Properties;
import java.util.UUID;

public final class ConfigManager {
    private static final String CONFIG_DIR = ".remote_pc";
    private static final String CONFIG_FILE = "pc_config.properties";

    private static final Properties props = new Properties();
    private static boolean loaded = false;

    private ConfigManager() {}

    private static File getConfigFile() {
        File appDir = new File(System.getProperty("user.home"), CONFIG_DIR);
        if (!appDir.exists()) {
            appDir.mkdirs();
        }
        return new File(appDir, CONFIG_FILE);
    }

    public static synchronized void loadConfig() {
        if (loaded) return;
        File file = getConfigFile();
        if (file.exists()) {
            try (FileInputStream in = new FileInputStream(file)) {
                props.load(in);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        boolean changed = false;
        if (props.getProperty("pcId") == null || props.getProperty("pcId").isBlank()) {
            props.setProperty("pcId", UUID.randomUUID().toString());
            changed = true;
        }
        if (props.getProperty("themeId") == null) {
            props.setProperty("themeId", "midnight_teal");
            changed = true;
        }
        if (props.getProperty("darkMode") == null) {
            props.setProperty("darkMode", "true");
            changed = true;
        }
        if (props.getProperty("requireCode") == null) {
            props.setProperty("requireCode", "true");
            changed = true;
        }
        if (props.getProperty("receivedFolder") == null || props.getProperty("receivedFolder").isBlank()) {
            props.setProperty("receivedFolder", getDefaultReceivedFolder());
            changed = true;
        }

        loaded = true;
        if (changed) {
            saveConfig();
        }
    }

    public static String getDefaultReceivedFolder() {
        File downloads = new File(System.getProperty("user.home"), "Downloads");
        File remotePc = new File(downloads, "RemotePC");
        if (!remotePc.exists()) {
            remotePc.mkdirs();
        }
        return remotePc.getAbsolutePath();
    }

    public static String getReceivedFolderPath() {
        loadConfig();
        String path = props.getProperty("receivedFolder");
        if (path == null || path.isBlank()) {
            path = getDefaultReceivedFolder();
            setReceivedFolderPath(path);
        }
        File dir = new File(path);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir.getAbsolutePath();
    }

    public static void setReceivedFolderPath(String path) {
        loadConfig();
        if (path != null && !path.isBlank()) {
            props.setProperty("receivedFolder", path);
            saveConfig();
        }
    }

    private static synchronized void saveConfig() {
        try (FileOutputStream out = new FileOutputStream(getConfigFile())) {
            props.store(out, "PC Controller Configuration");
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static String getPcId() {
        loadConfig();
        return props.getProperty("pcId");
    }

    public static String getThemeId() {
        loadConfig();
        return props.getProperty("themeId", "midnight_teal");
    }

    public static void setThemeId(String themeId) {
        loadConfig();
        props.setProperty("themeId", themeId);
        saveConfig();
    }

    public static boolean isDarkMode() {
        loadConfig();
        return Boolean.parseBoolean(props.getProperty("darkMode", "true"));
    }

    public static void setDarkMode(boolean darkMode) {
        loadConfig();
        props.setProperty("darkMode", Boolean.toString(darkMode));
        saveConfig();
    }

    public static boolean isRequireCode() {
        loadConfig();
        return Boolean.parseBoolean(props.getProperty("requireCode", "true"));
    }

    public static void setRequireCode(boolean requireCode) {
        loadConfig();
        props.setProperty("requireCode", Boolean.toString(requireCode));
        saveConfig();
    }
}
