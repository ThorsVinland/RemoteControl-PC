package pc_controller;

import java.io.*;
import java.util.*;

public class ConfigManager {
    private static final String CONFIG_FILE = "pc_config.properties";
    private static final String PAIRED_FILE = "paired_devices.txt";
    
    private static String pcId = null;
    public static void loadConfig() {
        try {
            String userHome = System.getProperty("user.home");
            File appDir = new File(userHome, ".remote_pc");
            if (!appDir.exists()) appDir.mkdirs();
            File f = new File(appDir, CONFIG_FILE);
            
            if (!f.exists()) {
                pcId = UUID.randomUUID().toString();
                Properties props = new Properties();
                props.setProperty("pcId", pcId);
                try (FileOutputStream out = new FileOutputStream(f)) {
                    props.store(out, "PC Controller Configuration");
                }
            } else {
                Properties props = new Properties();
                try (FileInputStream in = new FileInputStream(f)) {
                    props.load(in);
                    pcId = props.getProperty("pcId");
                    if (pcId == null) {
                        pcId = UUID.randomUUID().toString();
                        props.setProperty("pcId", pcId);
                        try (FileOutputStream out = new FileOutputStream(f)) {
                            props.store(out, "PC Controller Configuration");
                        }
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            pcId = UUID.randomUUID().toString(); // Fallback
        }
    }
    
    public static String getPcId() {
        if (pcId == null) {
            loadConfig();
        }
        return pcId;
    }
}
