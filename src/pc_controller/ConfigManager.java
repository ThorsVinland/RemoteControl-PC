package pc_controller;

import java.io.*;
import java.util.*;

public class ConfigManager {
    private static final String CONFIG_FILE = "pc_config.properties";
    private static final String PAIRED_FILE = "paired_devices.txt";

    private static String pcId = null;
    private static String receivedFolder = null;

    private static File getConfigFile() {
        String userHome = System.getProperty("user.home");
        File appDir = new File(userHome, ".remote_pc");
        if (!appDir.exists()) appDir.mkdirs();
        return new File(appDir, CONFIG_FILE);
    }

    public static String getDefaultReceivedFolder() {
        return System.getProperty("user.home") + File.separator + "Downloads" + File.separator + "RemotePC";
    }

    public static synchronized void loadConfig() {
        try {
            File f = getConfigFile();
            Properties props = new Properties();

            if (f.exists()) {
                try (FileInputStream in = new FileInputStream(f)) {
                    props.load(in);
                }
            }

            boolean changed = false;
            pcId = props.getProperty("pcId");
            if (pcId == null || pcId.isBlank()) {
                pcId = UUID.randomUUID().toString();
                props.setProperty("pcId", pcId);
                changed = true;
            }

            receivedFolder = props.getProperty("receivedFolder");
            if (receivedFolder == null || receivedFolder.isBlank()) {
                receivedFolder = getDefaultReceivedFolder();
                props.setProperty("receivedFolder", receivedFolder);
                changed = true;
            }

            if (changed || !f.exists()) {
                try (FileOutputStream out = new FileOutputStream(f)) {
                    props.store(out, "PC Controller Configuration");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            if (pcId == null) pcId = UUID.randomUUID().toString();
            if (receivedFolder == null) receivedFolder = getDefaultReceivedFolder();
        }
    }

    public static String getPcId() {
        if (pcId == null) {
            loadConfig();
        }
        return pcId;
    }

    public static String getReceivedFolderPath() {
        if (receivedFolder == null) {
            loadConfig();
        }
        return receivedFolder;
    }

    public static synchronized void setReceivedFolderPath(String path) {
        if (path == null || path.isBlank()) {
            path = getDefaultReceivedFolder();
        }
        receivedFolder = path.trim();
        try {
            File f = getConfigFile();
            Properties props = new Properties();
            if (f.exists()) {
                try (FileInputStream in = new FileInputStream(f)) {
                    props.load(in);
                }
            }
            if (pcId == null) pcId = getPcId();
            props.setProperty("pcId", pcId);
            props.setProperty("receivedFolder", receivedFolder);
            try (FileOutputStream out = new FileOutputStream(f)) {
                props.store(out, "PC Controller Configuration");
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
