package pc_controller;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

public class PC_Controller {
    private static java.util.Queue<String> pendingCommands = new java.util.LinkedList<>();

    static HttpServer server;
    static boolean isPlaying = false;
    static String currentConnectionCode = String.format(java.util.Locale.US, "%06d", new java.util.Random().nextInt(1000000));

    static JFrame frame;
    static JTextArea logArea;
    static JLabel statusLabel;
    static JLabel connectionLabel;
    static JPanel connectionDot;

    static final Color BG_MAIN = new Color(0x12, 0x12, 0x12);
    static final Color BG_SURFACE = new Color(0x1E, 0x1E, 0x1E);
    static final Color BG_VARIANT = new Color(0x2C, 0x2C, 0x2C);
    static final Color COLOR_BORDER = new Color(0x33, 0x33, 0x33);
    static final Color COLOR_TEXT = new Color(0xFF, 0xFF, 0xFF);
    static final Color COLOR_SECOND = new Color(0xAA, 0xAA, 0xAA);
    static final Color COLOR_SUCCESS = new Color(0x4C, 0xAF, 0x50);
    static final Color COLOR_ERROR = new Color(0xF4, 0x43, 0x36);
    static final Color COLOR_INFO = new Color(0x21, 0x96, 0xF3);
    static final Color COLOR_POWER = new Color(0xC6, 0x28, 0x28);

    static final String MOBILE_APP_URL = "https://github.com/ThorsVinland/RemoteControl-Mobile/releases/latest";

    private static String cachedIp = getLocalIpAddress();
    static String cachedHostName = "Unknown-PC";

    // Connection tracking
    static String connectedClientIP = null;
    static long lastActivityTime = 0;

    static final int CONNECTED_TIMEOUT_MS = 15000; // 15 seconds timeout

    public static void main(String[] args) {
        // Setup modern FlatLaf dark theme
        try {
            com.formdev.flatlaf.FlatDarkLaf.setup();
        } catch(Exception e) {
            e.printStackTrace();
        }

        // Cache Hostname
        try {
            cachedHostName = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            // fallback
        }

        SwingUtilities.invokeLater(() -> {
            createAndShowGUI();
            startServer();
        });
    }

    // ============================================================
    //  GUI
    // ============================================================
    static void createAndShowGUI() {
        UIManager.put("TabbedPane.background", BG_SURFACE);
        UIManager.put("TabbedPane.foreground", COLOR_TEXT);
        UIManager.put("TabbedPane.contentAreaColor", BG_MAIN);
        UIManager.put("TabbedPane.selected", BG_VARIANT);

        frame = new JFrame("Remote PC — Server");
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setSize(700, 600);
        frame.setMinimumSize(new Dimension(600, 500));
        frame.getContentPane().setBackground(BG_MAIN);
        frame.setLayout(new BorderLayout());

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(BG_SURFACE);
        header.setBorder(new EmptyBorder(16, 20, 16, 20));

        JLabel title = new JLabel("Remote PC");
        title.setFont(new Font("Segoe UI", Font.BOLD, 22));
        title.setForeground(COLOR_TEXT);

        JLabel subtitle = new JLabel("HTTP Server — PORT 5000");
        subtitle.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        subtitle.setForeground(COLOR_SECOND);

        JPanel titlePanel = new JPanel();
        titlePanel.setBackground(BG_SURFACE);
        titlePanel.setLayout(new BoxLayout(titlePanel, BoxLayout.Y_AXIS));
        titlePanel.add(title);
        titlePanel.add(Box.createVerticalStrut(2));
        titlePanel.add(subtitle);

        JPanel statusPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        statusPanel.setBackground(BG_SURFACE);

        connectionDot = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g;
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(getBackground());
                g2.fillOval(0, 0, getWidth(), getHeight());
            }
        };
        connectionDot.setPreferredSize(new Dimension(12, 12));
        connectionDot.setBackground(COLOR_SUCCESS);
        connectionDot.setOpaque(false);

        statusLabel = new JLabel("Running");
        statusLabel.setFont(new Font("Segoe UI", Font.BOLD, 14));
        statusLabel.setForeground(COLOR_SUCCESS);

        statusPanel.add(connectionDot);
        statusPanel.add(statusLabel);
        header.add(titlePanel, BorderLayout.WEST);
        header.add(statusPanel, BorderLayout.EAST);

        JSeparator sep1 = new JSeparator();
        sep1.setForeground(COLOR_BORDER);
        sep1.setBackground(COLOR_BORDER);

        JPanel infoPanel = new JPanel(new GridLayout(1, 3, 12, 0));
        infoPanel.setBackground(BG_MAIN);
        infoPanel.setBorder(new EmptyBorder(16, 20, 12, 20));

        try {
            String hostname = InetAddress.getLocalHost().getHostName();
            String ip = cachedIp;
            infoPanel.add(createInfoCard("🖥️  PC Name", hostname, COLOR_INFO));
            infoPanel.add(createInfoCard("🌐  IP Address", ip, COLOR_INFO));
            infoPanel.add(createInfoCard("🔌  Port", "5000", COLOR_SUCCESS));
        } catch (Exception e) {
            infoPanel.add(createInfoCard("🖥️  PC Name", "Unknown", COLOR_ERROR));
            infoPanel.add(createInfoCard("🌐  IP Address", cachedIp, COLOR_ERROR));
            infoPanel.add(createInfoCard("🔌  Port", "5000", COLOR_SUCCESS));
        }

        JPanel connPanel = new JPanel(new BorderLayout());
        connPanel.setBackground(BG_SURFACE);
        connPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
                new EmptyBorder(12, 16, 12, 16)));

        JLabel connTitle = new JLabel("Last Connection");
        connTitle.setFont(new Font("Segoe UI", Font.BOLD, 12));
        connTitle.setForeground(COLOR_SECOND);

        connectionLabel = new JLabel("No connections yet");
        connectionLabel.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        connectionLabel.setForeground(COLOR_TEXT);

        connPanel.add(connTitle, BorderLayout.NORTH);
        connPanel.add(connectionLabel, BorderLayout.CENTER);

        JPanel connWrapper = new JPanel(new BorderLayout());
        connWrapper.setBackground(BG_MAIN);
        connWrapper.setBorder(new EmptyBorder(0, 20, 12, 20));
        connWrapper.add(connPanel);

        JPanel logHeader = new JPanel(new BorderLayout());
        logHeader.setBackground(BG_MAIN);
        logHeader.setBorder(new EmptyBorder(0, 20, 8, 20));

        JLabel logTitle = new JLabel("Activity Log");
        logTitle.setFont(new Font("Segoe UI", Font.BOLD, 14));
        logTitle.setForeground(COLOR_TEXT);

        JButton clearBtn = createSmallButton("Clear", BG_VARIANT);
        clearBtn.addActionListener(e -> logArea.setText(""));

        logHeader.add(logTitle, BorderLayout.WEST);
        logHeader.add(clearBtn, BorderLayout.EAST);

        logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setBackground(BG_SURFACE);
        logArea.setForeground(COLOR_TEXT);
        logArea.setFont(new Font("Consolas", Font.PLAIN, 13));
        logArea.setBorder(new EmptyBorder(12, 12, 12, 12));
        logArea.setLineWrap(true);
        logArea.setWrapStyleWord(true);
        logArea.setCaretColor(COLOR_TEXT);

        JScrollPane scrollPane = new JScrollPane(logArea);
        scrollPane.setBorder(BorderFactory.createLineBorder(COLOR_BORDER, 1));
        scrollPane.setBackground(BG_SURFACE);
        scrollPane.getViewport().setBackground(BG_SURFACE);
        scrollPane.getVerticalScrollBar().setBackground(BG_VARIANT);

        JPanel logWrapper = new JPanel(new BorderLayout());
        logWrapper.setBackground(BG_MAIN);
        logWrapper.setBorder(new EmptyBorder(0, 20, 0, 20));
        logWrapper.add(scrollPane);

        JPanel footer = new JPanel(new BorderLayout());
        footer.setBackground(BG_SURFACE);
        footer.setBorder(new EmptyBorder(12, 20, 12, 20));

        JLabel footerInfo = new JLabel("Server is running and waiting for connections...");
        footerInfo.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        footerInfo.setForeground(COLOR_SECOND);

        JButton stopBtn = createSmallButton("⏹ Stop Server", COLOR_POWER);
        stopBtn.setForeground(Color.WHITE);
        stopBtn.addActionListener(e -> showStyledConfirm(
                "⏹ Stop Server",
                "Are you sure you want to stop the server?",
                () -> stopServer()));

        footer.add(footerInfo, BorderLayout.WEST);
        footer.add(stopBtn, BorderLayout.EAST);

        JPanel topSection = new JPanel();
        topSection.setLayout(new BoxLayout(topSection, BoxLayout.Y_AXIS));
        topSection.setBackground(BG_MAIN);
        topSection.add(header);
        topSection.add(sep1);
        topSection.add(infoPanel);
        topSection.add(connWrapper);
        topSection.add(logHeader);

        JSeparator sep2 = new JSeparator();
        sep2.setForeground(COLOR_BORDER);
        sep2.setBackground(COLOR_BORDER);

        JPanel footerWrapper = new JPanel(new BorderLayout());
        footerWrapper.add(sep2, BorderLayout.NORTH);
        footerWrapper.add(footer, BorderLayout.CENTER);
        footerWrapper.setBackground(BG_SURFACE);

        // Create tabbed pane to separate Server and Settings/About
        JTabbedPane tabbedPane = new JTabbedPane();
        tabbedPane.setBackground(BG_MAIN);
        tabbedPane.setForeground(COLOR_TEXT);
        tabbedPane.setFocusable(false);
        tabbedPane.setFont(new Font("Segoe UI", Font.BOLD, 13));

        // Server Tab
        JPanel serverTab = new JPanel(new BorderLayout());
        serverTab.setBackground(BG_MAIN);
        serverTab.add(topSection, BorderLayout.NORTH);
        serverTab.add(logWrapper, BorderLayout.CENTER);
        serverTab.add(footerWrapper, BorderLayout.SOUTH);

        // Pairing Tab
        JPanel pairingTab = new JPanel(new BorderLayout());
        pairingTab.setBackground(BG_MAIN);
        pairingTab.setBorder(new EmptyBorder(20, 20, 20, 20));

        JPanel pairingPanel = new JPanel(new BorderLayout());
        pairingPanel.setBackground(BG_SURFACE);
        pairingPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
                new EmptyBorder(16, 20, 16, 20)));

        JLabel pairingTitle = new JLabel("Connect Mobile Phone");
        pairingTitle.setFont(new Font("Segoe UI", Font.BOLD, 18));
        pairingTitle.setForeground(COLOR_TEXT);

        JLabel pairingDesc = new JLabel("Scan this QR code from the mobile app to pair with this PC.");
        pairingDesc.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        pairingDesc.setForeground(COLOR_SECOND);
        pairingDesc.setBorder(new EmptyBorder(4, 0, 16, 0));

        JPanel pairingHeader = new JPanel(new BorderLayout());
        pairingHeader.setBackground(BG_SURFACE);
        pairingHeader.add(pairingTitle, BorderLayout.NORTH);
        pairingHeader.add(pairingDesc, BorderLayout.CENTER);

        JPanel pairingQrPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 20));
        pairingQrPanel.setBackground(BG_SURFACE);
        JLabel pairingQrLabel = new JLabel("Loading QR Code...");
        pairingQrLabel.setPreferredSize(new Dimension(200, 200));
        pairingQrLabel.setHorizontalAlignment(SwingConstants.CENTER);
        pairingQrLabel.setForeground(COLOR_SECOND);
        pairingQrLabel.setBorder(BorderFactory.createLineBorder(COLOR_BORDER, 1));
        pairingQrPanel.add(pairingQrLabel);

        JLabel codeLabel = new JLabel("Pairing Code: " + currentConnectionCode);
        codeLabel.setFont(new Font("Consolas", Font.BOLD, 22));
        codeLabel.setForeground(COLOR_SUCCESS);
        codeLabel.setHorizontalAlignment(SwingConstants.CENTER);
        codeLabel.setBorder(new EmptyBorder(10, 0, 10, 0));

        // Generate Pairing QR Code
        new Thread(() -> {
            try {
                String ipStr = cachedIp;
                String nameStr = cachedHostName;
                String pcId = ConfigManager.getPcId();
                String json = String.format(java.util.Locale.US, "{\"id\":\"%s\",\"ip\":\"%s\",\"port\":5000,\"name\":\"%s\",\"code\":\"%s\"}", 
                        pcId, ipStr, nameStr, currentConnectionCode);
                String qrUrl = "https://api.qrserver.com/v1/create-qr-code/?size=200x200&margin=1&data="
                        + java.net.URLEncoder.encode(json, "UTF-8");
                java.net.URLConnection conn = new java.net.URL(qrUrl).openConnection();
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                java.awt.Image image = javax.imageio.ImageIO.read(conn.getInputStream());
                SwingUtilities.invokeLater(() -> {
                    pairingQrLabel.setText("");
                    pairingQrLabel.setIcon(new ImageIcon(image));
                });
            } catch (Exception e) {
                e.printStackTrace();
                SwingUtilities.invokeLater(() -> {
                    pairingQrLabel.setText("QR Code unavailable");
                });
            }
        }).start();

        pairingPanel.add(pairingHeader, BorderLayout.NORTH);
        pairingPanel.add(pairingQrPanel, BorderLayout.CENTER);
        pairingPanel.add(codeLabel, BorderLayout.SOUTH);

        JPanel pairingTopSection = new JPanel(new BorderLayout());
        pairingTopSection.setBackground(BG_MAIN);
        pairingTopSection.add(pairingPanel, BorderLayout.NORTH);
        pairingTab.add(pairingTopSection, BorderLayout.CENTER);

        // Settings / About Tab
        JPanel aboutTab = new JPanel(new BorderLayout());
        aboutTab.setBackground(BG_MAIN);
        aboutTab.setBorder(new EmptyBorder(20, 20, 20, 20));

        JPanel mobileAppPanel = new JPanel(new BorderLayout());
        mobileAppPanel.setBackground(BG_SURFACE);
        mobileAppPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
                new EmptyBorder(16, 20, 16, 20)));

        JLabel mobileAppTitle = new JLabel("Mobile Application");
        mobileAppTitle.setFont(new Font("Segoe UI", Font.BOLD, 18));
        mobileAppTitle.setForeground(COLOR_TEXT);

        JLabel mobileAppDesc = new JLabel("Scan the QR code or open the link to download the Android companion app.");
        mobileAppDesc.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        mobileAppDesc.setForeground(COLOR_SECOND);
        mobileAppDesc.setBorder(new EmptyBorder(4, 0, 16, 0));

        JPanel mobileAppHeader = new JPanel(new BorderLayout());
        mobileAppHeader.setBackground(BG_SURFACE);
        mobileAppHeader.add(mobileAppTitle, BorderLayout.NORTH);
        mobileAppHeader.add(mobileAppDesc, BorderLayout.CENTER);

        JPanel qrPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 20));
        qrPanel.setBackground(BG_SURFACE);
        JLabel qrLabel = new JLabel("Loading QR Code...");
        qrLabel.setPreferredSize(new Dimension(200, 200));
        qrLabel.setHorizontalAlignment(SwingConstants.CENTER);
        qrLabel.setForeground(COLOR_SECOND);
        qrLabel.setBorder(BorderFactory.createLineBorder(COLOR_BORDER, 1));
        qrPanel.add(qrLabel);

        // Async load QR Code using API (no external jar dependency required)
        new Thread(() -> {
            try {
                String qrUrl = "https://api.qrserver.com/v1/create-qr-code/?size=200x200&margin=1&data="
                        + java.net.URLEncoder.encode(MOBILE_APP_URL, "UTF-8");
                java.awt.Image image = javax.imageio.ImageIO.read(new java.net.URL(qrUrl));
                SwingUtilities.invokeLater(() -> {
                    qrLabel.setText("");
                    qrLabel.setIcon(new ImageIcon(image));
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    qrLabel.setText("QR Code unavailable");
                });
            }
        }).start();

        JTextField urlField = new JTextField(MOBILE_APP_URL);
        urlField.setEditable(false);
        urlField.setBackground(BG_MAIN);
        urlField.setForeground(COLOR_TEXT);
        urlField.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        urlField.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER),
                new EmptyBorder(8, 12, 8, 12)));
        urlField.setCursor(Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR));

        urlField.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                        new java.awt.datatransfer.StringSelection(MOBILE_APP_URL), null);
                JOptionPane.showMessageDialog(frame, "Download link copied to clipboard", "Copied", JOptionPane.INFORMATION_MESSAGE);
            }
        });

        JButton downloadBtn = createSmallButton("Download Mobile App", COLOR_INFO);
        downloadBtn.setForeground(Color.WHITE);
        downloadBtn.addActionListener(e -> {
            try {
                java.awt.Desktop.getDesktop().browse(new java.net.URI(MOBILE_APP_URL));
            } catch (Exception ex) {
                log("❌ Failed to open browser: " + ex.getMessage());
            }
        });

        JPanel linkPanel = new JPanel(new BorderLayout(12, 0));
        linkPanel.setBackground(BG_SURFACE);
        linkPanel.setBorder(new EmptyBorder(12, 0, 0, 0));
        linkPanel.add(urlField, BorderLayout.CENTER);
        linkPanel.add(downloadBtn, BorderLayout.EAST);

        mobileAppPanel.add(mobileAppHeader, BorderLayout.NORTH);
        mobileAppPanel.add(qrPanel, BorderLayout.CENTER);
        mobileAppPanel.add(linkPanel, BorderLayout.SOUTH);

        JPanel aboutTopSection = new JPanel(new BorderLayout());
        aboutTopSection.setBackground(BG_MAIN);
        aboutTopSection.add(mobileAppPanel, BorderLayout.NORTH);

        aboutTab.add(aboutTopSection, BorderLayout.CENTER);

        tabbedPane.addTab("Server Console", serverTab);
        tabbedPane.addTab("Pairing", pairingTab);
        tabbedPane.addTab("Settings / About", aboutTab);

        frame.add(tabbedPane, BorderLayout.CENTER);

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                showStyledConfirm("Exit", "Stop server and exit?", () -> stopServer());
            }
        });

        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    // ============================================================
    //  Styled Confirm Dialog
    // ============================================================
    static void showStyledConfirm(String title, String message, Runnable onConfirm) {
        JDialog dialog = new JDialog(frame, title, true);
        dialog.setUndecorated(true);
        dialog.setSize(380, 200);
        dialog.setLocationRelativeTo(frame);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(BG_SURFACE);
        root.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
                new EmptyBorder(24, 24, 20, 24)));

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(new Font("Segoe UI", Font.BOLD, 17));
        titleLabel.setForeground(COLOR_TEXT);
        titleLabel.setHorizontalAlignment(SwingConstants.CENTER);

        JLabel msgLabel = new JLabel("<html><center>" + message + "</center></html>");
        msgLabel.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        msgLabel.setForeground(COLOR_SECOND);
        msgLabel.setHorizontalAlignment(SwingConstants.CENTER);
        msgLabel.setBorder(new EmptyBorder(10, 0, 20, 0));

        JPanel btnPanel = new JPanel(new GridLayout(1, 2, 10, 0));
        btnPanel.setBackground(BG_SURFACE);

        JButton cancelBtn = new JButton("Cancel");
        cancelBtn.setBackground(BG_VARIANT);
        cancelBtn.setForeground(COLOR_SECOND);
        cancelBtn.setFont(new Font("Segoe UI", Font.BOLD, 13));
        cancelBtn.setBorderPainted(false);
        cancelBtn.setFocusPainted(false);
        cancelBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        cancelBtn.setPreferredSize(new Dimension(0, 44));
        cancelBtn.addActionListener(e -> dialog.dispose());

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setBackground(COLOR_POWER);
        confirmBtn.setForeground(Color.WHITE);
        confirmBtn.setFont(new Font("Segoe UI", Font.BOLD, 13));
        confirmBtn.setBorderPainted(false);
        confirmBtn.setFocusPainted(false);
        confirmBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        confirmBtn.setPreferredSize(new Dimension(0, 44));
        confirmBtn.addActionListener(e -> {
            dialog.dispose();
            onConfirm.run();
        });

        btnPanel.add(cancelBtn);
        btnPanel.add(confirmBtn);

        JPanel center = new JPanel(new BorderLayout());
        center.setBackground(BG_SURFACE);
        center.add(msgLabel, BorderLayout.CENTER);

        root.add(titleLabel, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(btnPanel, BorderLayout.SOUTH);

        dialog.add(root);
        dialog.setVisible(true);
    }

    // ============================================================
    //  Info Card
    // ============================================================
    static JPanel createInfoCard(String title, String value, Color accentColor) {
        JPanel card = new JPanel(new BorderLayout(0, 6));
        card.setBackground(BG_SURFACE);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
                new EmptyBorder(12, 14, 12, 14)));

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        titleLabel.setForeground(COLOR_SECOND);

        JLabel valueLabel = new JLabel(value);
        valueLabel.setFont(new Font("Segoe UI", Font.BOLD, 15));
        valueLabel.setForeground(accentColor);

        card.add(titleLabel, BorderLayout.NORTH);
        card.add(valueLabel, BorderLayout.CENTER);
        return card;
    }

    // ============================================================
    //  Small Button
    // ============================================================
    static JButton createSmallButton(String text, Color bg) {
        JButton btn = new JButton(text);
        btn.setBackground(bg);
        btn.setForeground(COLOR_TEXT);
        btn.setFont(new Font("Segoe UI", Font.BOLD, 12));
        btn.setBorderPainted(false);
        btn.setFocusPainted(false);
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btn.setBorder(new EmptyBorder(8, 16, 8, 16));
        return btn;
    }

    // ============================================================
    //  Log
    // ============================================================
    static void log(String message) {
        SwingUtilities.invokeLater(() -> {
            String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
            logArea.append("[" + time + "] " + message + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    // ============================================================
    //  Update Connection Label
    // ============================================================
    static void updateConnection(String ip) {
        if (ip != null) {
            connectedClientIP = ip;
            lastActivityTime = System.currentTimeMillis();
        }
        SwingUtilities.invokeLater(() -> {
            String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
            connectionLabel.setText("📶  " + (ip == null ? "None" : ip) + "  —  " + time);
        });
    }

    // ============================================================
    //  Stop Server
    // ============================================================
    static void stopServer() {
        log("Stopping server...");
        SwingUtilities.invokeLater(() -> {
            statusLabel.setText("Stopped");
            statusLabel.setForeground(COLOR_ERROR);
            connectionDot.setBackground(COLOR_ERROR);
        });
        new Thread(() -> {
            try {
                Thread.sleep(300);
            } catch (Exception ignored) {
            }
            if (server != null) {
                server.stop(0);
            }
            System.exit(0);
        }).start();
    }

    // ============================================================
    //  Start HTTP Server
    // ============================================================
    static void startServer() {
        try {
            server = HttpServer.create(new InetSocketAddress(5000), 0);

            // GET /ping
            server.createContext("/ping", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                String pcName = cachedHostName;
                String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                String pcId = ConfigManager.getPcId();
                
                boolean isBusy = connectedClientIP != null && !connectedClientIP.equals(clientIP) && (System.currentTimeMillis() - lastActivityTime < CONNECTED_TIMEOUT_MS);
                String status = isBusy ? "BUSY" : "AVAILABLE";
                
                sendResponse(exchange, 200, "PONG:" + pcName + ":" + pcId + ":" + status);
                // We keep ping silent in logs since it's used for discovery
            });

            // POST /connect
            server.createContext("/connect", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String phoneId = extractField(body, "phoneId");
                    String code = extractField(body, "code");
                    String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();

                    if (phoneId == null || phoneId.isEmpty()) {
                        sendResponse(exchange, 400, "Missing phoneId");
                        return;
                    }

                    boolean isBusy = connectedClientIP != null && !connectedClientIP.equals(clientIP) && (System.currentTimeMillis() - lastActivityTime < CONNECTED_TIMEOUT_MS);
                    if (isBusy) {
                        sendResponse(exchange, 403, "Connected to another device");
                        return;
                    }

                    boolean isAuthorized = (code != null && normalizeDigits(code).equals(currentConnectionCode));
                    log("Connection attempt - provided code: " + code + ", expected: " + currentConnectionCode + ", isAuthorized: " + isAuthorized);

                    if (isAuthorized) {
                        String responseJson = "{\"status\":\"success\",\"pcId\":\"" + ConfigManager.getPcId() + "\"}";
                        sendResponse(exchange, 200, responseJson);
                        log("📱 Connected successfully with Phone: " + phoneId + " (" + clientIP + ")");
                        updateConnection(clientIP);
                    } else {
                        String failReason = "Unauthorized. Provided: '" + code + "', Expected: '" + currentConnectionCode + "'";
                        sendResponse(exchange, 401, failReason);
                        log("⚠️ " + failReason + " from " + clientIP);
                    }
                } catch (Exception e) {
                    sendResponse(exchange, 500, "Error: " + e.getMessage());
                }
            });

            // POST /command
            server.createContext("/command", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                InputStream is = exchange.getRequestBody();
                String body = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                String command = extractCommand(body);
                String ctrlStr = extractField(body, "isCtrlActive");
                boolean isCtrlActive = "true".equalsIgnoreCase(ctrlStr);
                String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();

                if (command == null || command.isEmpty()) {
                    sendResponse(exchange, 400, "Missing command");
                    return;
                }
                log("⚡ [" + clientIP + "] → " + command + (isCtrlActive ? " (Ctrl ON)" : ""));
                updateConnection(clientIP);
                String result = handleCommand(command.toLowerCase(), isCtrlActive);
                log("   ↳ " + result);
                sendResponse(exchange, 200, result);
            });

            // GET /disconnect
            server.createContext("/disconnect", exchange -> {
                addCorsHeaders(exchange);
                String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                if (clientIP.equals(connectedClientIP)) {
                    connectedClientIP = null;
                }
                sendResponse(exchange, 200, "Disconnected successfully.");
                log("🔌 [" + clientIP + "] disconnected.");
            });

            // POST /killserver
            server.createContext("/killserver", exchange -> {
                addCorsHeaders(exchange);
                String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                sendResponse(exchange, 200, "Server is shutting down...");
                log("⛔ Kill command from " + clientIP);
                new Thread(() -> {
                    try {
                        Thread.sleep(500);
                    } catch (Exception ignored) {
                    }
                    stopServer();
                }).start();
            });

            // GET /screenshot
            server.createContext("/screenshot", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    Robot robot = new Robot();
                    Rectangle screenRect = new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
                    BufferedImage screenshot = robot.createScreenCapture(screenRect);

                    String query = exchange.getRequestURI().getQuery();
                    float quality = 0.5f;
                    if (query != null && query.contains("quality=")) {
                        try {
                            String qStr = query.split("quality=")[1].split("&")[0];
                            quality = Float.parseFloat(qStr) / 100f;
                        } catch (Exception ignored) {
                        }
                    }

                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    javax.imageio.ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
                    ImageWriteParam param = writer.getDefaultWriteParam();
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(quality);
                    writer.setOutput(ImageIO.createImageOutputStream(baos));
                    writer.write(null, new IIOImage(screenshot, null, null), param);
                    writer.dispose();

                    byte[] imageBytes = baos.toByteArray();
                    exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
                    exchange.getResponseHeaders().add("Content-Type", "image/jpeg");
                    exchange.getResponseHeaders().add("Cache-Control", "no-cache");
                    exchange.sendResponseHeaders(200, imageBytes.length);
                    OutputStream os = exchange.getResponseBody();
                    os.write(imageBytes);
                    os.close();
                    log("📸 Screenshot sent (" + imageBytes.length / 1024 + " KB)");
                } catch (Exception e) {
                    log("❌ Screenshot error: " + e.getMessage());
                    sendResponse(exchange, 500, "Screenshot error: " + e.getMessage());
                }
            });

            // POST /movemouse
            server.createContext("/movemouse", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                    String xValue = extractField(body, "x");
                    String yValue = extractField(body, "y");
                    if (xValue == null || yValue == null) {
                        sendResponse(exchange, 400, "Missing x or y");
                        return;
                    }

                    double x = Double.parseDouble(xValue);
                    double y = Double.parseDouble(yValue);
                    Dimension screenSize = Toolkit.getDefaultToolkit().getScreenSize();
                    int mouseX = (x <= 1.0 && y <= 1.0)
                            ? (int) Math.round(x * screenSize.width)
                            : (int) Math.round(x);
                    int mouseY = (x <= 1.0 && y <= 1.0)
                            ? (int) Math.round(y * screenSize.height)
                            : (int) Math.round(y);

                    Robot robot = new Robot();
                    robot.mouseMove(mouseX, mouseY);

                    sendResponse(exchange, 200, "Mouse moved.");
                    log("🖱️ [" + clientIP + "] moveMouse -> x=" + mouseX + ", y=" + mouseY);
                    updateConnection(clientIP);
                } catch (Exception e) {
                    log("❌ Move mouse error: " + e.getMessage());
                    sendResponse(exchange, 500, "Move mouse error: " + e.getMessage());
                }
            });

            // POST /clickmouse
            server.createContext("/clickmouse", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                    String button = extractField(body, "button");
                    int mask;
                    if ("right".equalsIgnoreCase(button)) {
                        mask = InputEvent.BUTTON3_DOWN_MASK;
                    } else if ("middle".equalsIgnoreCase(button)) {
                        mask = InputEvent.BUTTON2_DOWN_MASK;
                    } else {
                        mask = InputEvent.BUTTON1_DOWN_MASK;
                    }
                    Robot robot = new Robot();
                    robot.mousePress(mask);
                    robot.mouseRelease(mask);
                    sendResponse(exchange, 200, "Mouse clicked.");
                    log("🖱️ [" + clientIP + "] clickMouse -> button=" + (button != null ? button : "left"));
                    updateConnection(clientIP);
                } catch (Exception e) {
                    log("❌ Click mouse error: " + e.getMessage());
                    sendResponse(exchange, 500, "Click mouse error: " + e.getMessage());
                }
            });

            // POST /doubleclick
            server.createContext("/doubleclick", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                    String button = extractField(body, "button");
                    Robot robot = new Robot();
                    int mask;
                    if ("right".equalsIgnoreCase(button)) {
                        mask = InputEvent.BUTTON3_DOWN_MASK;
                    } else if ("middle".equalsIgnoreCase(button)) {
                        mask = InputEvent.BUTTON2_DOWN_MASK;
                    } else {
                        mask = InputEvent.BUTTON1_DOWN_MASK;
                    }
                    robot.mousePress(mask);
                    robot.mouseRelease(mask);
                    Thread.sleep(50);
                    robot.mousePress(mask);
                    robot.mouseRelease(mask);
                    sendResponse(exchange, 200, "Double clicked.");
                    log("🖱️ [" + clientIP + "] doubleClick -> button=" + (button != null ? button : "left"));
                    updateConnection(clientIP);
                } catch (Exception e) {
                    log("❌ Double click error: " + e.getMessage());
                    sendResponse(exchange, 500, "Double click error: " + e.getMessage());
                }
            });

            // POST /scroll
            server.createContext("/scroll", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                    String amountValue = extractField(body, "amount");
                    if (amountValue == null) {
                        sendResponse(exchange, 400, "Missing amount");
                        return;
                    }
                    int amount = (int) Math.round(Double.parseDouble(amountValue));
                    Robot robot = new Robot();
                    robot.mouseWheel(amount);
                    sendResponse(exchange, 200, "Scrolled.");
                    log("🖱️ [" + clientIP + "] scroll -> amount=" + amount);
                    updateConnection(clientIP);
                } catch (Exception e) {
                    log("❌ Scroll error: " + e.getMessage());
                    sendResponse(exchange, 500, "Scroll error: " + e.getMessage());
                }
            });

            // POST /typetext
            server.createContext("/typetext", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                    String text = extractField(body, "text");
                    if (text == null) {
                        sendResponse(exchange, 400, "Missing text");
                        return;
                    }
                    Robot robot = new Robot();
                    for (char c : text.toCharArray()) {
                        int keyCode = KeyEvent.getExtendedKeyCodeForChar(c);
                        if (keyCode == KeyEvent.VK_UNDEFINED) {
                            continue;
                        }
                        robot.keyPress(keyCode);
                        robot.keyRelease(keyCode);
                    }
                    sendResponse(exchange, 200, "Typed text.");
                    log("⌨️ [" + clientIP + "] typeText -> \"" + text + "\"");
                    updateConnection(clientIP);
                } catch (Exception e) {
                    log("❌ Type text error: " + e.getMessage());
                    sendResponse(exchange, 500, "Type text error: " + e.getMessage());
                }
            });

            // POST /presskey
            server.createContext("/presskey", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                    String key = extractField(body, "key");
                    String ctrlStr = extractField(body, "isCtrlActive");
                    boolean isCtrlActive = "true".equalsIgnoreCase(ctrlStr);

                    int keyCode = getKeyCode(key);
                    if (keyCode == -1) {
                        sendResponse(exchange, 400, "Unknown key: " + key);
                        return;
                    }
                    Robot robot = new Robot();
                    if (isCtrlActive) {
                        robot.keyPress(KeyEvent.VK_CONTROL);
                    }
                    robot.keyPress(keyCode);
                    robot.keyRelease(keyCode);
                    if (isCtrlActive) {
                        robot.keyRelease(KeyEvent.VK_CONTROL);
                    }

                    sendResponse(exchange, 200, "Key pressed: " + key);
                    log("⌨️ [" + clientIP + "] pressKey -> key=" + key + (isCtrlActive ? " + Ctrl" : ""));
                    updateConnection(clientIP);
                } catch (Exception e) {
                    log("❌ Press key error: " + e.getMessage());
                    sendResponse(exchange, 500, "Press key error: " + e.getMessage());
                }
            });

            // GET /listapps
            server.createContext("/listapps", exchange -> {
                addCorsHeaders(exchange);
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();

                StringBuilder jsonBuilder = new StringBuilder();
                jsonBuilder.append("[");

                class App {

                    String id, name, path;

                    App(String i, String n, String p) {
                        id = i;
                        name = n;
                        path = p;
                    }
                }

                App[] appsToCheck = {
                    new App("chrome", "Google Chrome", "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe"),
                    new App("chrome_x86", "Google Chrome", "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe"),
                    new App("msedge", "Microsoft Edge", "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe"),
                    new App("notepad", "Notepad", "C:\\Windows\\System32\\notepad.exe"),
                    new App("notepadpp", "Notepad++", "C:\\Program Files\\Notepad++\\notepad++.exe"),
                    new App("calculator", "Calculator", "C:\\Windows\\System32\\calc.exe"),
                    new App("explorer", "File Explorer", "C:\\Windows\\explorer.exe"),
                    new App("vlc", "VLC Media Player", "C:\\Program Files\\VideoLAN\\VLC\\vlc.exe"),
                    new App("cmd", "Command Prompt", "C:\\Windows\\System32\\cmd.exe")
                };

                boolean first = true;
                java.util.Set<String> addedNames = new java.util.HashSet<>();

                for (App app : appsToCheck) {
                    if (addedNames.contains(app.name)) {
                        continue;
                    }
                    java.io.File file = new java.io.File(app.path);
                    if (file.exists()) {
                        String iconBase64 = null;
                        try {
                            javax.swing.Icon icon = javax.swing.filechooser.FileSystemView.getFileSystemView().getSystemIcon(file);
                            if (icon != null) {
                                java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                                        icon.getIconWidth(), icon.getIconHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
                                java.awt.Graphics2D g = image.createGraphics();
                                icon.paintIcon(null, g, 0, 0);
                                g.dispose();
                                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                                javax.imageio.ImageIO.write(image, "png", baos);
                                iconBase64 = "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(baos.toByteArray());
                            }
                        } catch (Exception e) {
                        }

                        if (!first) {
                            jsonBuilder.append(",");
                        }
                        first = false;
                        jsonBuilder.append("{\"id\":\"").append(app.id)
                                .append("\",\"name\":\"").append(app.name)
                                .append("\",\"iconUrl\":");
                        if (iconBase64 != null) {
                            jsonBuilder.append("\"").append(iconBase64).append("\"}");
                        } else {
                            jsonBuilder.append("null}");
                        }
                        addedNames.add(app.name);
                    }
                }
                jsonBuilder.append("]");

                sendResponse(exchange, 200, jsonBuilder.toString());
                log("📦 [" + clientIP + "] requested apps list.");
                updateConnection(clientIP);
            });

            // GET /playbackstate
            server.createContext("/playbackstate", exchange -> {
                addCorsHeaders(exchange);
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                sendResponse(exchange, 200, isPlaying ? "playing" : "paused");
                log("🔍 [" + clientIP + "] requested playback state: " + (isPlaying ? "playing" : "paused"));
            });

            // POST /shortcut
            server.createContext("/shortcut", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();

                    // Simple JSON array extraction for "keys": ["ctrl", "win", "right"]
                    int startIdx = body.indexOf("\"keys\"");
                    if (startIdx == -1) {
                        sendResponse(exchange, 400, "Missing keys array");
                        return;
                    }
                    startIdx = body.indexOf("[", startIdx);
                    int endIdx = body.indexOf("]", startIdx);
                    if (startIdx == -1 || endIdx == -1) {
                        sendResponse(exchange, 400, "Invalid keys array format");
                        return;
                    }

                    String keysArrayStr = body.substring(startIdx + 1, endIdx);
                    String[] parts = keysArrayStr.split(",");
                    java.util.List<Integer> keyCodes = new java.util.ArrayList<>();

                    for (String p : parts) {
                        p = p.trim().replace("\"", "");
                        if (!p.isEmpty()) {
                            int code = getKeyCode(p);
                            if (code != -1) {
                                keyCodes.add(code);
                            }
                        }
                    }

                    Robot robot = new Robot();
                    for (int code : keyCodes) {
                        robot.keyPress(code);
                    }
                    for (int i = keyCodes.size() - 1; i >= 0; i--) {
                        robot.keyRelease(keyCodes.get(i));
                    }

                    sendResponse(exchange, 200, "Shortcut executed.");
                    log("⌨️ [" + clientIP + "] shortcut -> " + keysArrayStr);
                    updateConnection(clientIP);
                } catch (Exception e) {
                    log("❌ Shortcut error: " + e.getMessage());
                    sendResponse(exchange, 500, "Shortcut error: " + e.getMessage());
                }
            });

            // POST /mouse
            server.createContext("/mouse", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String action = extractField(body, "action");
                    Robot robot = new Robot();
                    Dimension screenSize = Toolkit.getDefaultToolkit().getScreenSize();

                    switch (action != null ? action : "") {
                        case "move": {
                            double px = Double.parseDouble(extractField(body, "x"));
                            double py = Double.parseDouble(extractField(body, "y"));
                            robot.mouseMove((int) (px * screenSize.width), (int) (py * screenSize.height));
                            sendResponse(exchange, 200, "Mouse moved.");
                            break;
                        }
                        case "click": {
                            String button = extractField(body, "button");
                            int mask;
                            if ("right".equals(button)) {
                                mask = InputEvent.BUTTON3_DOWN_MASK;
                            } else if ("middle".equals(button)) {
                                mask = InputEvent.BUTTON2_DOWN_MASK;
                            } else {
                                mask = InputEvent.BUTTON1_DOWN_MASK;
                            }
                            robot.mousePress(mask);
                            robot.mouseRelease(mask);
                            sendResponse(exchange, 200, "Mouse clicked.");
                            log("🖱️ Mouse " + button + " click");
                            break;
                        }
                        case "doubleclick": {
                            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
                            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
                            Thread.sleep(50);
                            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
                            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
                            sendResponse(exchange, 200, "Double clicked.");
                            log("🖱️ Double click");
                            break;
                        }
                        case "scroll": {
                            String dir = extractField(body, "direction");
                            robot.mouseWheel("down".equals(dir) ? 3 : -3);
                            sendResponse(exchange, 200, "Scrolled " + dir);
                            break;
                        }
                        default:
                            sendResponse(exchange, 400, "Unknown action: " + action);
                    }
                } catch (Exception e) {
                    log("❌ Mouse error: " + e.getMessage());
                    sendResponse(exchange, 500, "Mouse error: " + e.getMessage());
                }
            });

            // POST /keyboard
            server.createContext("/keyboard", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String action = extractField(body, "action");
                    Robot robot = new Robot();

                    switch (action != null ? action : "") {
                        case "type": {
                            String text = extractField(body, "text");
                            if (text != null) {
                                for (char c : text.toCharArray()) {
                                    robot.keyPress((int) c);
                                    robot.keyRelease((int) c);
                                }
                            }
                            sendResponse(exchange, 200, "Typed: " + text);
                            log("⌨️ Typed text");
                            break;
                        }
                        case "key": {
                            String key = extractField(body, "key");
                            int keyCode = getKeyCode(key);
                            if (keyCode != -1) {
                                robot.keyPress(keyCode);
                                robot.keyRelease(keyCode);
                                sendResponse(exchange, 200, "Key pressed: " + key);
                                log("⌨️ Key: " + key);
                            } else {
                                sendResponse(exchange, 400, "Unknown key: " + key);
                            }
                            break;
                        }
                        default:
                            sendResponse(exchange, 400, "Unknown action: " + action);
                    }
                } catch (Exception e) {
                    log("❌ Keyboard error: " + e.getMessage());
                    sendResponse(exchange, 500, "Keyboard error: " + e.getMessage());
                }
            });

            // GET /screensize
            server.createContext("/screensize", exchange -> {
                addCorsHeaders(exchange);
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                Dimension size = Toolkit.getDefaultToolkit().getScreenSize();
                String json = "{\"width\":" + size.width + ",\"height\":" + size.height + "}";
                sendResponse(exchange, 200, json);
                log("📐 Screen size requested -> " + size.width + "x" + size.height);
            });

            // GET /macaddress
            server.createContext("/macaddress", exchange -> {
                addCorsHeaders(exchange);
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    InetAddress localHost = InetAddress.getLocalHost();
                    NetworkInterface ni = NetworkInterface.getByInetAddress(localHost);
                    byte[] mac = ni.getHardwareAddress();
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < mac.length; i++) {
                        sb.append(String.format("%02X", mac[i]));
                        if (i < mac.length - 1) {
                            sb.append(":");
                        }
                    }
                    sendResponse(exchange, 200, sb.toString());
                    log("📡 MAC Address sent: " + sb);
                } catch (Exception e) {
                    log("❌ MAC Address error: " + e.getMessage());
                    sendResponse(exchange, 500, "Error: " + e.getMessage());
                }
            });

            // POST /wakeup
            server.createContext("/wakeup", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String mac = extractField(body, "mac");
                    if (mac == null || mac.isEmpty()) {
                        sendResponse(exchange, 400, "Missing mac address");
                        return;
                    }
                    String cleanMac = mac.replace(":", "").replace("-", "");
                    byte[] macBytes = new byte[6];
                    for (int i = 0; i < 6; i++) {
                        macBytes[i] = (byte) Integer.parseInt(cleanMac.substring(i * 2, i * 2 + 2), 16);
                    }

                    byte[] packet = new byte[102];
                    for (int i = 0; i < 6; i++) {
                        packet[i] = (byte) 0xFF;
                    }
                    for (int i = 1; i <= 16; i++) {
                        System.arraycopy(macBytes, 0, packet, i * 6, 6);
                    }

                    java.net.DatagramSocket ds = new java.net.DatagramSocket();
                    ds.setBroadcast(true);
                    ds.send(new java.net.DatagramPacket(packet, packet.length,
                            java.net.InetAddress.getByName("255.255.255.255"), 9));
                    ds.send(new java.net.DatagramPacket(packet, packet.length,
                            java.net.InetAddress.getByName("192.168.1.255"), 9));
                    ds.close();

                    sendResponse(exchange, 200, "Wake signal sent to " + mac);
                    log("⚡ WoL packet sent to " + mac);
                } catch (Exception e) {
                    log("❌ WoL error: " + e.getMessage());
                    sendResponse(exchange, 500, "WoL error: " + e.getMessage());
                }
            });

            // ============================================================
            //  GET /stream → MJPEG Stream مستمر (محسّن)
            // ============================================================
            server.createContext("/stream", exchange -> {
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    addCorsHeaders(exchange);
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }

                String boundary = "frame";
                exchange.getResponseHeaders().add("Content-Type",
                        "multipart/x-mixed-replace; boundary=" + boundary);
                exchange.getResponseHeaders().add("Cache-Control", "no-cache");
                exchange.getResponseHeaders().add("Connection", "keep-alive");
                exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
                exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
                exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");
                exchange.sendResponseHeaders(200, 0);

                OutputStream os = exchange.getResponseBody();

                String query = exchange.getRequestURI().getQuery();
                float quality = 0.4f;
                if (query != null && query.contains("quality=")) {
                    try {
                        String qStr = query.split("quality=")[1].split("&")[0];
                        quality = Float.parseFloat(qStr) / 100f;
                    } catch (Exception ignored) {
                    }
                }

                final float finalQuality = quality;
                final int streamWidth = 1280;
                final int streamHeight = 720;

                Robot streamRobot;
                try {
                    streamRobot = new Robot();
                } catch (AWTException e) {
                    log("❌ Cannot create Robot: " + e.getMessage());
                    try {
                        os.close();
                    } catch (Exception ignored) {
                    }
                    return;
                }

                Dimension screenSize = Toolkit.getDefaultToolkit().getScreenSize();
                Rectangle screenRect = new Rectangle(screenSize);
                String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                log("📺 Stream started for " + clientIP);

                // ✅ إنشاء هذه الـ objects مرة واحدة خارج الـ loop
                javax.imageio.ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
                ImageWriteParam param = writer.getDefaultWriteParam();
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(finalQuality);

                BufferedImage resized = new BufferedImage(streamWidth, streamHeight, BufferedImage.TYPE_INT_RGB);
                Graphics2D g2d = resized.createGraphics();
                g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BILINEAR);

                try {
                    while (true) {
                        long frameStart = System.currentTimeMillis();

                        // التقاط الشاشة
                        BufferedImage fullScreen = streamRobot.createScreenCapture(screenRect);

                        // تصغير — نفس الـ Graphics2D بدون إنشاء جديد
                        g2d.drawImage(fullScreen, 0, 0, streamWidth, streamHeight, null);

                        // رسم مؤشر الفأرة بحجم صغير
                        try {
                            PointerInfo pointerInfo = MouseInfo.getPointerInfo();
                            if (pointerInfo != null) {
                                Point mouse = pointerInfo.getLocation();
                                int mx = (int) (mouse.x * ((float) streamWidth / screenRect.width));
                                int my = (int) (mouse.y * ((float) streamHeight / screenRect.height));
                                
                                // رسم سهم صغير (مثلث)
                                int[] xPoints = {mx, mx, mx + 8};
                                int[] yPoints = {my, my + 12, my + 8};
                                
                                g2d.setColor(Color.WHITE);
                                g2d.fillPolygon(xPoints, yPoints, 3);
                                g2d.setColor(Color.BLACK);
                                g2d.setStroke(new BasicStroke(1));
                                g2d.drawPolygon(xPoints, yPoints, 3);
                            }
                        } catch (Exception ignored) {
                        }

                        // ضغط — نفس الـ writer بدون إنشاء جديد
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        writer.setOutput(ImageIO.createImageOutputStream(baos));
                        writer.write(null, new IIOImage(resized, null, null), param);
                        writer.reset();

                        byte[] imageBytes = baos.toByteArray();

                        String frameHeader
                                = "--" + boundary + "\r\n"
                                + "Content-Type: image/jpeg\r\n"
                                + "Content-Length: " + imageBytes.length + "\r\n\r\n";

                        os.write(frameHeader.getBytes(StandardCharsets.UTF_8));
                        os.write(imageBytes);
                        os.write("\r\n".getBytes(StandardCharsets.UTF_8));
                        os.flush();

                        long frameTime = System.currentTimeMillis() - frameStart;
                        long sleep = (1000 / 20) - frameTime;
                        if (sleep > 0) {
                            Thread.sleep(sleep);
                        }
                    }
                } catch (Exception e) {
                    log("📺 Stream ended for " + clientIP + " (" + e.getMessage() + ")");
                } finally {
                    g2d.dispose();
                    writer.dispose();
                    try {
                        os.close();
                    } catch (Exception ignored) {
                    }
                }
            });

            // GET /clipboard/get
            server.createContext("/clipboard/get", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String clipboardText = "";
                    java.awt.datatransfer.Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
                    if (clipboard.isDataFlavorAvailable(java.awt.datatransfer.DataFlavor.stringFlavor)) {
                        clipboardText = (String) clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor);
                    }
                    sendResponse(exchange, 200, clipboardText);
                } catch (Exception e) {
                    log("❌ Clipboard get error: " + e.getMessage());
                    sendResponse(exchange, 500, "Clipboard error: " + e.getMessage());
                }
            });

            // POST /clipboard/set
            server.createContext("/clipboard/set", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String text = body;
                    
                    // Fallback for old JSON payload
                    if (body.trim().startsWith("{") && body.contains("\"text\"")) {
                        text = extractField(body, "text");
                        if (text == null) text = body;
                    }
                    
                    java.awt.datatransfer.StringSelection selection = new java.awt.datatransfer.StringSelection(text);
                    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, null);
                    sendResponse(exchange, 200, "Clipboard updated");
                } catch (Exception e) {
                    log("❌ Clipboard set error: " + e.getMessage());
                    sendResponse(exchange, 500, "Clipboard set error: " + e.getMessage());
                }
            });

            // GET /clipboard/get-image
            server.createContext("/clipboard/get-image", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    java.awt.datatransfer.Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
                    String jsonResponse;

                    if (clipboard.isDataFlavorAvailable(java.awt.datatransfer.DataFlavor.imageFlavor)) {
                        java.awt.Image img = (java.awt.Image) clipboard.getData(java.awt.datatransfer.DataFlavor.imageFlavor);

                        BufferedImage bufferedImage = new BufferedImage(
                                img.getWidth(null), img.getHeight(null), BufferedImage.TYPE_INT_ARGB);
                        Graphics2D g2d = bufferedImage.createGraphics();
                        g2d.drawImage(img, 0, 0, null);
                        g2d.dispose();

                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        ImageIO.write(bufferedImage, "png", baos);
                        String base64 = java.util.Base64.getEncoder().encodeToString(baos.toByteArray());

                        jsonResponse = "{\"image\":\"" + base64 + "\"}";
                        log("📋 Clipboard image sent (" + baos.size() / 1024 + " KB)");
                    } else {
                        jsonResponse = "{\"image\":null}";
                    }

                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    sendResponse(exchange, 200, jsonResponse);
                } catch (Exception e) {
                    log("❌ Clipboard get-image error: " + e.getMessage());
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    sendResponse(exchange, 200, "{\"image\":null}");
                }
            });

            // POST /clipboard/set-image
            server.createContext("/clipboard/set-image", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    String base64Image = body;
                    
                    // Fallback to JSON if old client is used
                    if (body.trim().startsWith("{")) {
                        base64Image = extractField(body, "image");
                    }
                    
                    if (base64Image == null || base64Image.trim().isEmpty()) {
                        sendResponse(exchange, 400, "Missing image data");
                        return;
                    }

                    byte[] imageBytes = java.util.Base64.getDecoder().decode(base64Image.trim());
                    BufferedImage originalImage = ImageIO.read(new java.io.ByteArrayInputStream(imageBytes));

                    if (originalImage == null) {
                        sendResponse(exchange, 400, "Invalid image data format");
                        return;
                    }

                    // Convert to standard RGB to ensure Windows Clipboard accepts it properly
                    // ImageIO often returns types that Windows Clipboard fails to parse silently
                    BufferedImage bufferedImage = new BufferedImage(
                            originalImage.getWidth(), originalImage.getHeight(), BufferedImage.TYPE_INT_RGB);
                    Graphics2D g2d = bufferedImage.createGraphics();
                    g2d.drawImage(originalImage, 0, 0, null);
                    g2d.dispose();

                    TransferableImage transferableImage = new TransferableImage(bufferedImage);
                    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(transferableImage, null);

                    sendResponse(exchange, 200, "Clipboard image updated");
                    log("📋 Clipboard image received (" + imageBytes.length / 1024 + " KB)");
                } catch (Exception e) {
                    log("❌ Clipboard set-image error: " + e.getMessage());
                    sendResponse(exchange, 500, "Clipboard set-image error: " + e.getMessage());
                }
            });

            // ✅ CachedThreadPool لدعم stream و commands في نفس الوقت
            server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
                    server.createContext("/poll", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                if (clientIP.equals(connectedClientIP)) {
                    lastActivityTime = System.currentTimeMillis();
                }
                String cmd = pendingCommands.poll();
                if (cmd == null) {
                    sendResponse(exchange, 200, "NONE");
                } else {
                    sendResponse(exchange, 200, cmd);
                }
            } else {
                sendResponse(exchange, 405, "Method Not Allowed");
            }
        });
        server.start();

            String ip = InetAddress.getLocalHost().getHostAddress();
            String name = InetAddress.getLocalHost().getHostName();
            log("✅ Server started successfully.");
            log("🖥️  PC Name : " + name);
            log("🌐  Address : http://" + ip + ":5000");
            log("─────────────────────────────────");
            log("Waiting for connections...");

        } catch (Exception e) {
            log("❌ Fatal error: " + e.getMessage());
            SwingUtilities.invokeLater(() -> {
                statusLabel.setText("Error");
                statusLabel.setForeground(COLOR_ERROR);
                connectionDot.setBackground(COLOR_ERROR);
            });
        }
    }

    // ============================================================
    //  Handle Commands
    // ============================================================
    private static String handleCommand(String command, boolean isCtrlActive) {
        try {
            switch (command) {
                case "poweroff":
                    Runtime.getRuntime().exec("shutdown /s /t 0");
                    return "PC is shutting down...";
                case "restart":
                    Runtime.getRuntime().exec("shutdown /r /t 0");
                    return "PC is restarting...";
                case "hibernate":
                    Runtime.getRuntime().exec("shutdown /h");
                    return "PC is hibernating...";
                case "lock":
                    Runtime.getRuntime().exec("rundll32 user32.dll,LockWorkStation");
                    return "PC is locked.";
                case "notepad":
                    Runtime.getRuntime().exec("notepad");
                    return "Notepad opened.";
                case "notepadpp":
                    try {
                        Runtime.getRuntime().exec("C:\\Program Files\\Notepad++\\notepad++.exe");
                        return "Notepad++ opened.";
                    } catch (Exception ex) {
                        try {
                            Runtime.getRuntime().exec("C:\\Program Files (x86)\\Notepad++\\notepad++.exe");
                            return "Notepad++ opened.";
                        } catch (Exception ignored) {
                            return "Notepad++ not found.";
                        }
                    }
                case "calculator":
                    Runtime.getRuntime().exec("calc");
                    return "Calculator opened.";
                case "chrome":
                    Runtime.getRuntime().exec("cmd /c start chrome");
                    return "Chrome opened.";
                case "msedge":
                    Runtime.getRuntime().exec("cmd /c start msedge");
                    return "Edge opened.";
                case "explorer":
                    Runtime.getRuntime().exec("explorer");
                    return "Explorer opened.";
                case "spotify":
                    Runtime.getRuntime().exec("cmd /c start spotify");
                    return "Spotify opened.";
                case "volumeup":
                    sendMediaKey("AF");
                    return "Volume increased.";
                case "volumedown":
                    sendMediaKey("AE");
                    return "Volume decreased.";
                case "mute":
                    sendMediaKey("AD");
                    return "Volume muted/unmuted.";
                case "playpause":
                    isPlaying = !isPlaying;
                    sendMediaKey("B3");
                    return "Play/Pause toggled.";
                case "next":
                    sendMediaKey("B0");
                    return "Next track.";
                case "previous":
                    sendMediaKey("B1");
                    return "Previous track.";
                case "arrowup": {
                    Robot r = new Robot();
                    if (isCtrlActive) {
                        r.keyPress(KeyEvent.VK_CONTROL);
                    }
                    r.keyPress(KeyEvent.VK_UP);
                    r.keyRelease(KeyEvent.VK_UP);
                    if (isCtrlActive) {
                        r.keyRelease(KeyEvent.VK_CONTROL);
                    }
                    return "Arrow Up pressed.";
                }
                case "arrowdown": {
                    Robot r = new Robot();
                    if (isCtrlActive) {
                        r.keyPress(KeyEvent.VK_CONTROL);
                    }
                    r.keyPress(KeyEvent.VK_DOWN);
                    r.keyRelease(KeyEvent.VK_DOWN);
                    if (isCtrlActive) {
                        r.keyRelease(KeyEvent.VK_CONTROL);
                    }
                    return "Arrow Down pressed.";
                }
                case "arrowleft": {
                    Robot r = new Robot();
                    if (isCtrlActive) {
                        r.keyPress(KeyEvent.VK_CONTROL);
                    }
                    r.keyPress(KeyEvent.VK_LEFT);
                    r.keyRelease(KeyEvent.VK_LEFT);
                    if (isCtrlActive) {
                        r.keyRelease(KeyEvent.VK_CONTROL);
                    }
                    return "Arrow Left pressed.";
                }
                case "arrowright": {
                    Robot r = new Robot();
                    if (isCtrlActive) {
                        r.keyPress(KeyEvent.VK_CONTROL);
                    }
                    r.keyPress(KeyEvent.VK_RIGHT);
                    r.keyRelease(KeyEvent.VK_RIGHT);
                    if (isCtrlActive) {
                        r.keyRelease(KeyEvent.VK_CONTROL);
                    }
                    return "Arrow Right pressed.";
                }
                case "enter": {
                    Robot r = new Robot();
                    if (isCtrlActive) {
                        r.keyPress(KeyEvent.VK_CONTROL);
                    }
                    r.keyPress(KeyEvent.VK_ENTER);
                    r.keyRelease(KeyEvent.VK_ENTER);
                    if (isCtrlActive) {
                        r.keyRelease(KeyEvent.VK_CONTROL);
                    }
                    return "Enter pressed.";
                }
                case "escape": {
                    Robot r = new Robot();
                    if (isCtrlActive) {
                        r.keyPress(KeyEvent.VK_CONTROL);
                    }
                    r.keyPress(KeyEvent.VK_ESCAPE);
                    r.keyRelease(KeyEvent.VK_ESCAPE);
                    if (isCtrlActive) {
                        r.keyRelease(KeyEvent.VK_CONTROL);
                    }
                    return "Escape pressed.";
                }
                case "space": {
                    Robot r = new Robot();
                    if (isCtrlActive) {
                        r.keyPress(KeyEvent.VK_CONTROL);
                    }
                    r.keyPress(KeyEvent.VK_SPACE);
                    r.keyRelease(KeyEvent.VK_SPACE);
                    if (isCtrlActive) {
                        r.keyRelease(KeyEvent.VK_CONTROL);
                    }
                    return "Space pressed.";
                }
                case "ctrl": {
                    Robot r = new Robot();
                    r.keyPress(KeyEvent.VK_CONTROL);
                    r.keyRelease(KeyEvent.VK_CONTROL);
                    return "Ctrl pressed.";
                }
                default:
                    return "Unknown command: " + command;
            }
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    // ============================================================
    //  Helpers
    // ============================================================
    private static String extractCommand(String json) {
        return extractField(json, "command");
    }

    private static String extractField(String json, String fieldName) {
        try {
            String regex = "\"" + fieldName + "\"\\s*:\\s*(?:\"([^\"]*)\"|([^\",}]+))";
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(json);
            if (m.find()) {
                if (m.group(1) != null) return m.group(1).trim();
                if (m.group(2) != null) return m.group(2).trim();
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    private static String getLocalIpAddress() {
        try {
            java.util.Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                String name = iface.getName().toLowerCase();
                if (iface.isLoopback() || !iface.isUp() || iface.isVirtual() 
                    || name.contains("vbox") || name.contains("vmware") || name.contains("wsl") 
                    || name.contains("docker") || name.contains("hyper")) {
                    continue;
                }
                java.util.Enumeration<InetAddress> addresses = iface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof java.net.Inet4Address) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception e) {
            // ignore
        }
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "127.0.0.1";
        }
    }

    private static String normalizeDigits(String str) {
        if (str == null) return null;
        StringBuilder sb = new StringBuilder();
        for (char c : str.toCharArray()) {
            if (c >= '\u0660' && c <= '\u0669') {
                sb.append((char) (c - '\u0660' + '0'));
            } else if (c >= '\u06F0' && c <= '\u06F9') {
                sb.append((char) (c - '\u06F0' + '0'));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int getKeyCode(String key) {
        if (key == null || key.isEmpty()) {
            return -1;
        }
        switch (key.toLowerCase()) {
            case "backspace":
                return KeyEvent.VK_BACK_SPACE;
            case "delete":
                return KeyEvent.VK_DELETE;
            case "enter":
                return KeyEvent.VK_ENTER;
            case "escape":
            case "esc":
                return KeyEvent.VK_ESCAPE;
            case "tab":
                return KeyEvent.VK_TAB;
            case "space":
                return KeyEvent.VK_SPACE;
            case "up":
                return KeyEvent.VK_UP;
            case "down":
                return KeyEvent.VK_DOWN;
            case "left":
                return KeyEvent.VK_LEFT;
            case "right":
                return KeyEvent.VK_RIGHT;
            case "home":
                return KeyEvent.VK_HOME;
            case "end":
                return KeyEvent.VK_END;
            case "ctrl":
            case "control":
                return KeyEvent.VK_CONTROL;
            case "alt":
                return KeyEvent.VK_ALT;
            case "shift":
                return KeyEvent.VK_SHIFT;
            case "win":
            case "windows":
                return KeyEvent.VK_WINDOWS;
            case "f1":
                return KeyEvent.VK_F1;
            case "f2":
                return KeyEvent.VK_F2;
            case "f3":
                return KeyEvent.VK_F3;
            case "f4":
                return KeyEvent.VK_F4;
            case "f5":
                return KeyEvent.VK_F5;
            case "f6":
                return KeyEvent.VK_F6;
            case "f7":
                return KeyEvent.VK_F7;
            case "f8":
                return KeyEvent.VK_F8;
            case "f9":
                return KeyEvent.VK_F9;
            case "f10":
                return KeyEvent.VK_F10;
            case "f11":
                return KeyEvent.VK_F11;
            case "f12":
                return KeyEvent.VK_F12;
            default:
                if (key.length() == 1) {
                    return KeyEvent.getExtendedKeyCodeForChar(key.toUpperCase().charAt(0));
                }
                return -1;
        }
    }

    private static void sendMediaKey(String hexCode) {
        try {
            java.io.File vbs = new java.io.File(System.getProperty("java.io.tmpdir"), "mediakey_" + hexCode + ".vbs");
            if (!vbs.exists()) {
                java.nio.file.Files.write(vbs.toPath(), ("Set WshShell = CreateObject(\"WScript.Shell\")\r\nWshShell.SendKeys(chr(&h" + hexCode + "))").getBytes(StandardCharsets.UTF_8));
            }
            Process p = Runtime.getRuntime().exec(new String[]{"wscript", vbs.getAbsolutePath()});
            p.waitFor();
        } catch (Exception e) {
            log("❌ Error sending media key: " + e.getMessage());
        }
    }

    private static void sendResponse(HttpExchange exchange, int statusCode, String response) throws IOException {
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0) {
            exchange.sendResponseHeaders(statusCode, -1);
        } else {
            exchange.sendResponseHeaders(statusCode, bytes.length);
            OutputStream os = exchange.getResponseBody();
            os.write(bytes);
            os.close();
        }
    }

    private static void addCorsHeaders(HttpExchange exchange) {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");
        exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
    }
}
