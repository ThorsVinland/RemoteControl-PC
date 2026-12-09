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
    private static final java.util.Queue<String> pendingCommands = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final Object pollMonitor = new Object();
    private static volatile boolean serverStopping = false;
    private static volatile long activePollEpoch = 0;

    static void offerCommand(String cmd) {
        if (cmd == null) return;
        pendingCommands.offer(cmd);
        synchronized (pollMonitor) {
            pollMonitor.notifyAll();
        }
    }

    static HttpServer server;
    static boolean isPlaying = false;
    static String currentConnectionCode = String.format(java.util.Locale.US, "%06d", new java.util.Random().nextInt(1000000));

    static JFrame frame;
    static JLabel statusLabel;
    static JLabel connectionLabel;
    static JPanel connectionDot;
    static JLabel ipValueLabel;
    static JLabel pairingQrLabel;
    static JLabel codeLabel;
    static JProgressBar transferProgressBar;
    static JLabel transferStatusLabel;

    static volatile java.io.File pendingOutgoingFile = null;
    static volatile String pendingOutgoingFileId = null;

    private static final byte[] SPEEDTEST_PAYLOAD = new byte[65536];
    static {
        java.util.Arrays.fill(SPEEDTEST_PAYLOAD, (byte) 'A');
    }

    // Original dark palette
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
    static String connectedClientName = null;
    static long lastActivityTime = 0;
    static boolean requireCode = true;

    // Tabs
    static CardLayout cardLayout;
    static JPanel mainCards;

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
        UIManager.put("Button.arc", 12);
        UIManager.put("Component.arc", 12);
        UIManager.put("ProgressBar.arc", 12);
        UIManager.put("ScrollBar.width", 8);

        frame = new JFrame("Remote PC");
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setSize(540, 680);
        frame.setMinimumSize(new Dimension(480, 520));
        frame.getContentPane().setBackground(BG_MAIN);
        frame.setLayout(new BorderLayout());

        // Header
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.X_AXIS));
        header.setBackground(BG_SURFACE);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, COLOR_BORDER),
                new EmptyBorder(12, 14, 12, 14)
        ));

        JPanel titleInfoPanel = new JPanel();
        titleInfoPanel.setBackground(BG_SURFACE);
        titleInfoPanel.setLayout(new BoxLayout(titleInfoPanel, BoxLayout.Y_AXIS));
        titleInfoPanel.setAlignmentY(Component.CENTER_ALIGNMENT);
        JLabel title = new JLabel("Remote PC");
        title.setFont(new Font("Segoe UI", Font.BOLD, 14));
        title.setForeground(COLOR_TEXT);
        JLabel subtitle = new JLabel("HTTP :5000");
        subtitle.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        subtitle.setForeground(COLOR_SECOND);
        titleInfoPanel.add(title);
        titleInfoPanel.add(subtitle);

        JPanel statusBadge = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 4));
        statusBadge.setBackground(new Color(0x1B, 0x4B, 0x2B));
        statusBadge.putClientProperty("FlatLaf.style", "arc: 16");
        statusBadge.setAlignmentY(Component.CENTER_ALIGNMENT);
        statusBadge.setMaximumSize(new Dimension(96, 24));

        connectionDot = new JPanel();
        connectionDot.setPreferredSize(new Dimension(7, 7));
        connectionDot.setBackground(new Color(0x81, 0xC7, 0x84));
        connectionDot.putClientProperty("FlatLaf.style", "arc: 999");

        statusLabel = new JLabel("Running");
        statusLabel.setFont(new Font("Segoe UI", Font.BOLD, 11));
        statusLabel.setForeground(new Color(0x81, 0xC7, 0x84));
        statusBadge.add(connectionDot);
        statusBadge.add(statusLabel);

        header.add(titleInfoPanel);
        header.add(Box.createHorizontalStrut(12));
        header.add(statusBadge);
        header.add(Box.createHorizontalGlue());

        // Card Layout for Tabs
        cardLayout = new CardLayout();
        mainCards = new JPanel(cardLayout);
        mainCards.setBackground(BG_MAIN);

        // Tabs Row (3 tabs)
        JPanel tabsPanel = new JPanel(new GridLayout(1, 3));
        tabsPanel.setBackground(BG_MAIN);
        tabsPanel.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, COLOR_BORDER));

        JLabel dashTab = createTabLabel("Dashboard", true);
        JLabel transferTab = createTabLabel("Transfer & Sync", false);
        JLabel settingsTab = createTabLabel("Settings", false);

        tabsPanel.add(dashTab);
        tabsPanel.add(transferTab);
        tabsPanel.add(settingsTab);

        java.util.function.Consumer<JLabel> selectTab = active -> {
            for (JLabel tab : new JLabel[]{dashTab, transferTab, settingsTab}) {
                boolean isSel = tab == active;
                tab.setFont(new Font("Segoe UI", isSel ? Font.BOLD : Font.PLAIN, 12));
                tab.setForeground(isSel ? COLOR_INFO : COLOR_SECOND);
                tab.setBorder(isSel
                        ? BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 2, 0, COLOR_INFO), new EmptyBorder(10, 0, 10, 0))
                        : new EmptyBorder(10, 0, 10, 0));
            }
        };

        dashTab.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent evt) {
                cardLayout.show(mainCards, "DASHBOARD");
                selectTab.accept(dashTab);
            }
        });
        transferTab.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent evt) {
                cardLayout.show(mainCards, "TRANSFER");
                selectTab.accept(transferTab);
            }
        });
        settingsTab.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent evt) {
                cardLayout.show(mainCards, "SETTINGS");
                selectTab.accept(settingsTab);
            }
        });

        // ----------------------------------------------------
        // Dashboard Card
        // ----------------------------------------------------
        JPanel dashboardPanel = new ScrollablePanel();
        dashboardPanel.setLayout(new BoxLayout(dashboardPanel, BoxLayout.Y_AXIS));
        dashboardPanel.setBackground(BG_MAIN);
        dashboardPanel.setBorder(new EmptyBorder(14, 16, 16, 16));

        // 1. Info Grid
        JPanel infoGrid = new JPanel(new GridLayout(1, 3, 10, 0));
        infoGrid.setBackground(BG_MAIN);
        infoGrid.setMaximumSize(new Dimension(Integer.MAX_VALUE, 72));
        infoGrid.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel ipCard = createMiniCard("IP (Click Copy)", cachedIp, COLOR_SUCCESS);
        ipValueLabel = (JLabel) ipCard.getClientProperty("valueLabel");
        ipCard.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        ipCard.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent evt) {
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(cachedIp), null);
                log("📋 Copied PC IP: " + cachedIp);
            }
        });
        try {
            String hostname = InetAddress.getLocalHost().getHostName();
            infoGrid.add(createMiniCard("Device", hostname, COLOR_INFO));
            infoGrid.add(ipCard);
            infoGrid.add(createMiniCard("Port", "5000", COLOR_POWER));
        } catch (Exception e) {
            infoGrid.add(createMiniCard("Device", "Unknown", COLOR_ERROR));
            infoGrid.add(ipCard);
            infoGrid.add(createMiniCard("Port", "5000", COLOR_POWER));
        }

        // 2. Connected Device Bar
        JPanel lastConnPanel = new JPanel(new BorderLayout(10, 0));
        lastConnPanel.setBackground(BG_SURFACE);
        lastConnPanel.putClientProperty("FlatLaf.style", "arc: 14");
        lastConnPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        lastConnPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        lastConnPanel.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
            new EmptyBorder(10, 14, 10, 14)
        ));
        JLabel lastConnTitle = new JLabel("Connected Device");
        lastConnTitle.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        lastConnTitle.setForeground(COLOR_SECOND);

        connectionLabel = new JLabel("Waiting for phone...");
        connectionLabel.setFont(new Font("Segoe UI", Font.BOLD, 12));
        connectionLabel.setForeground(COLOR_TEXT);
        connectionLabel.setHorizontalAlignment(SwingConstants.RIGHT);

        lastConnPanel.add(lastConnTitle, BorderLayout.WEST);
        lastConnPanel.add(connectionLabel, BorderLayout.CENTER);

        // 3. Pairing Box
        JPanel pairingBox = new JPanel();
        pairingBox.setLayout(new BoxLayout(pairingBox, BoxLayout.Y_AXIS));
        pairingBox.setBackground(BG_SURFACE);
        pairingBox.putClientProperty("FlatLaf.style", "arc: 16");
        pairingBox.setMaximumSize(new Dimension(Integer.MAX_VALUE, 360));
        pairingBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        pairingBox.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
            new EmptyBorder(16, 18, 16, 18)
        ));

        JLabel pairTitle = new JLabel("Pair Phone", SwingConstants.CENTER);
        pairTitle.setFont(new Font("Segoe UI", Font.BOLD, 14));
        pairTitle.setForeground(COLOR_TEXT);
        pairTitle.setAlignmentX(Component.CENTER_ALIGNMENT);

        pairingQrLabel = new JLabel("Loading QR...");
        pairingQrLabel.setPreferredSize(new Dimension(136, 136));
        pairingQrLabel.setMaximumSize(new Dimension(136, 136));
        pairingQrLabel.setHorizontalAlignment(SwingConstants.CENTER);
        pairingQrLabel.setForeground(COLOR_SECOND);
        pairingQrLabel.setOpaque(true);
        pairingQrLabel.setBackground(Color.WHITE);
        pairingQrLabel.setBorder(BorderFactory.createLineBorder(COLOR_BORDER, 1));
        pairingQrLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel pairSubtitle = new JLabel("Pairing Code", SwingConstants.CENTER);
        pairSubtitle.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        pairSubtitle.setForeground(COLOR_SECOND);
        pairSubtitle.setAlignmentX(Component.CENTER_ALIGNMENT);

        String spacedCode = currentConnectionCode.replaceAll(".(?=.)", "$0 ");
        codeLabel = new JLabel(spacedCode, SwingConstants.CENTER);
        codeLabel.setFont(new Font("Consolas", Font.BOLD, 22));
        codeLabel.setForeground(COLOR_SUCCESS);
        codeLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        JPanel codeActions = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));
        codeActions.setBackground(BG_SURFACE);
        JButton copyCodeBtn = createSmallButton("Copy Code", BG_VARIANT);
        copyCodeBtn.addActionListener(e -> {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(currentConnectionCode), null);
            log("📋 Copied pairing code.");
        });
        JButton newCodeBtn = createSmallButton("New Code", BG_VARIANT);
        newCodeBtn.addActionListener(e -> {
            currentConnectionCode = String.format(java.util.Locale.US, "%06d", new java.util.Random().nextInt(1000000));
            codeLabel.setText(currentConnectionCode.replaceAll(".(?=.)", "$0 "));
            refreshPairingQR();
            log("🔄 Generated new pairing code: " + currentConnectionCode);
        });
        codeActions.add(copyCodeBtn);
        codeActions.add(newCodeBtn);

        pairingBox.add(pairTitle);
        pairingBox.add(Box.createVerticalStrut(12));
        pairingBox.add(pairingQrLabel);
        pairingBox.add(Box.createVerticalStrut(12));
        pairingBox.add(pairSubtitle);
        pairingBox.add(Box.createVerticalStrut(3));
        pairingBox.add(codeLabel);
        pairingBox.add(Box.createVerticalStrut(10));
        pairingBox.add(codeActions);

        JCheckBox requireCodeCheckbox = new JCheckBox("Require code", requireCode);
        requireCodeCheckbox.setBackground(BG_SURFACE);
        requireCodeCheckbox.setForeground(COLOR_SECOND);
        requireCodeCheckbox.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        requireCodeCheckbox.setFocusPainted(false);
        requireCodeCheckbox.addActionListener(e -> requireCode = requireCodeCheckbox.isSelected());
        requireCodeCheckbox.setAlignmentX(Component.CENTER_ALIGNMENT);
        pairingBox.add(Box.createVerticalStrut(10));
        pairingBox.add(requireCodeCheckbox);

        // Async QR Load + periodic IP monitor (handles switching to phone hotspot)
        refreshPairingQR();
        javax.swing.Timer ipMonitorTimer = new javax.swing.Timer(3000, e -> refreshNetworkInfo());
        ipMonitorTimer.start();

        dashboardPanel.add(infoGrid);
        dashboardPanel.add(Box.createVerticalStrut(12));
        dashboardPanel.add(lastConnPanel);
        dashboardPanel.add(Box.createVerticalStrut(12));
        dashboardPanel.add(pairingBox);

        JScrollPane dashboardScroll = new JScrollPane(dashboardPanel);
        dashboardScroll.setBorder(null);
        dashboardScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        dashboardScroll.getViewport().setBackground(BG_MAIN);
        dashboardScroll.getVerticalScrollBar().setUnitIncrement(16);

        mainCards.add(dashboardScroll, "DASHBOARD");

        // ----------------------------------------------------
        // Transfer & Sync Tab (Text Sync + File Transfer + Progress Bar)
        // ----------------------------------------------------
        JPanel transferPanel = new ScrollablePanel();
        transferPanel.setLayout(new BoxLayout(transferPanel, BoxLayout.Y_AXIS));
        transferPanel.setBackground(BG_MAIN);
        transferPanel.setBorder(new EmptyBorder(14, 16, 16, 16));

        // Clipboard Text Sync Card
        JPanel clipCard = new JPanel();
        clipCard.setLayout(new BoxLayout(clipCard, BoxLayout.Y_AXIS));
        clipCard.setBackground(BG_SURFACE);
        clipCard.putClientProperty("FlatLaf.style", "arc: 16");
        clipCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, 150));
        clipCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        clipCard.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
            new EmptyBorder(16, 16, 16, 16)
        ));

        JLabel clipCardTitle = new JLabel("Text Sync");
        clipCardTitle.setFont(new Font("Segoe UI", Font.BOLD, 14));
        clipCardTitle.setForeground(COLOR_TEXT);
        clipCardTitle.setBorder(new EmptyBorder(0, 0, 12, 0));
        clipCardTitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel clipGrid = new JPanel(new GridLayout(1, 2, 10, 0));
        clipGrid.setBackground(BG_SURFACE);
        clipGrid.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        clipGrid.setAlignmentX(Component.LEFT_ALIGNMENT);

        JButton sendTextBtn = createActionButton("Send Text", COLOR_INFO, Color.WHITE);
        sendTextBtn.addActionListener(e -> sendTextToPhone());

        JButton recvTextBtn = createActionButton("Receive Text", BG_VARIANT, COLOR_TEXT);
        recvTextBtn.addActionListener(e -> {
            offerCommand("PUSH_TEXT_TO_PC");
            log("📥 Requested text from phone clipboard...");
        });

        clipGrid.add(sendTextBtn);
        clipGrid.add(recvTextBtn);

        clipCard.add(clipCardTitle);
        clipCard.add(clipGrid);

        // File Transfer Card
        JPanel fileCard = new JPanel();
        fileCard.setLayout(new BoxLayout(fileCard, BoxLayout.Y_AXIS));
        fileCard.setBackground(BG_SURFACE);
        fileCard.putClientProperty("FlatLaf.style", "arc: 16");
        fileCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, 220));
        fileCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        fileCard.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
            new EmptyBorder(16, 16, 16, 16)
        ));

        JLabel fileCardTitle = new JLabel("File Transfer");
        fileCardTitle.setFont(new Font("Segoe UI", Font.BOLD, 14));
        fileCardTitle.setForeground(COLOR_TEXT);
        fileCardTitle.setBorder(new EmptyBorder(0, 0, 12, 0));
        fileCardTitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel fileBtns = new JPanel(new GridLayout(1, 2, 10, 0));
        fileBtns.setBackground(BG_SURFACE);
        fileBtns.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        fileBtns.setAlignmentX(Component.LEFT_ALIGNMENT);

        JButton sendFileBtn = createActionButton("Send File to Phone", COLOR_INFO, Color.WHITE);
        sendFileBtn.addActionListener(e -> chooseAndSendFileToPhone());

        JButton openFolderBtn = createActionButton("Open Saved Folder", BG_VARIANT, COLOR_TEXT);
        openFolderBtn.addActionListener(e -> openReceivedFolder());

        fileBtns.add(sendFileBtn);
        fileBtns.add(openFolderBtn);

        transferStatusLabel = new JLabel("");
        transferStatusLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        transferStatusLabel.setForeground(COLOR_SECOND);
        transferStatusLabel.setBorder(new EmptyBorder(12, 0, 6, 0));
        transferStatusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        transferStatusLabel.setVisible(false);

        transferProgressBar = new JProgressBar(0, 100);
        transferProgressBar.setValue(0);
        transferProgressBar.setStringPainted(true);
        transferProgressBar.setString("0%");
        transferProgressBar.setForeground(COLOR_SUCCESS);
        transferProgressBar.setBackground(BG_VARIANT);
        transferProgressBar.setPreferredSize(new Dimension(100, 22));
        transferProgressBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
        transferProgressBar.setAlignmentX(Component.LEFT_ALIGNMENT);
        transferProgressBar.setVisible(false);

        fileCard.add(fileCardTitle);
        fileCard.add(fileBtns);
        fileCard.add(transferStatusLabel);
        fileCard.add(transferProgressBar);

        transferPanel.add(clipCard);
        transferPanel.add(Box.createVerticalStrut(12));
        transferPanel.add(fileCard);

        JScrollPane transferScroll = new JScrollPane(transferPanel);
        transferScroll.setBorder(null);
        transferScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        transferScroll.getViewport().setBackground(BG_MAIN);
        transferScroll.getVerticalScrollBar().setUnitIncrement(16);

        mainCards.add(transferScroll, "TRANSFER");

        // ----------------------------------------------------
        // Settings Card
        // ----------------------------------------------------
        JPanel settingsPanel = new ScrollablePanel();
        settingsPanel.setLayout(new BoxLayout(settingsPanel, BoxLayout.Y_AXIS));
        settingsPanel.setBackground(BG_MAIN);
        settingsPanel.setBorder(new EmptyBorder(14, 16, 16, 16));

        JPanel mobileAppPanel = new JPanel();
        mobileAppPanel.setLayout(new BoxLayout(mobileAppPanel, BoxLayout.Y_AXIS));
        mobileAppPanel.setBackground(BG_SURFACE);
        mobileAppPanel.putClientProperty("FlatLaf.style", "arc: 16");
        mobileAppPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 360));
        mobileAppPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        mobileAppPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
                new EmptyBorder(18, 18, 18, 18)));

        JLabel mobileAppTitle = new JLabel("Mobile Application", SwingConstants.CENTER);
        mobileAppTitle.setFont(new Font("Segoe UI", Font.BOLD, 16));
        mobileAppTitle.setForeground(COLOR_TEXT);
        mobileAppTitle.setBorder(new EmptyBorder(0, 0, 16, 0));
        mobileAppTitle.setAlignmentX(Component.CENTER_ALIGNMENT);

        JLabel appQrLabel = new JLabel("Loading QR...");
        appQrLabel.setPreferredSize(new Dimension(150, 150));
        appQrLabel.setMaximumSize(new Dimension(150, 150));
        appQrLabel.setHorizontalAlignment(SwingConstants.CENTER);
        appQrLabel.setForeground(COLOR_SECOND);
        appQrLabel.setBorder(BorderFactory.createLineBorder(COLOR_BORDER, 1));
        appQrLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

        new Thread(() -> {
            try {
                String qrUrl = "https://api.qrserver.com/v1/create-qr-code/?size=150x150&margin=0&data="
                        + java.net.URLEncoder.encode(MOBILE_APP_URL, "UTF-8");
                java.awt.Image image = javax.imageio.ImageIO.read(new java.net.URL(qrUrl));
                SwingUtilities.invokeLater(() -> {
                    appQrLabel.setText("");
                    appQrLabel.setIcon(new ImageIcon(image));
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> appQrLabel.setText("QR Error"));
            }
        }).start();

        JTextField urlField = new JTextField(MOBILE_APP_URL);
        urlField.setEditable(false);
        urlField.setBackground(BG_MAIN);
        urlField.setForeground(COLOR_TEXT);
        urlField.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        urlField.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER),
                new EmptyBorder(8, 12, 8, 12)));
        urlField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        urlField.setAlignmentX(Component.CENTER_ALIGNMENT);

        JButton downloadBtn = createActionButton("Download Link", COLOR_INFO, Color.WHITE);
        downloadBtn.setMaximumSize(new Dimension(180, 40));
        downloadBtn.setAlignmentX(Component.CENTER_ALIGNMENT);
        downloadBtn.addActionListener(e -> {
            try {
                java.awt.Desktop.getDesktop().browse(new java.net.URI(MOBILE_APP_URL));
            } catch (Exception ex) {
                log("Error: " + ex.getMessage());
            }
        });

        mobileAppPanel.add(mobileAppTitle);
        mobileAppPanel.add(appQrLabel);
        mobileAppPanel.add(Box.createVerticalStrut(16));
        mobileAppPanel.add(urlField);
        mobileAppPanel.add(Box.createVerticalStrut(12));
        mobileAppPanel.add(downloadBtn);

        settingsPanel.add(mobileAppPanel);
        settingsPanel.add(Box.createVerticalStrut(14));

        // Received Files Folder Settings Card
        JPanel folderPanel = new JPanel();
        folderPanel.setLayout(new BoxLayout(folderPanel, BoxLayout.Y_AXIS));
        folderPanel.setBackground(BG_SURFACE);
        folderPanel.putClientProperty("FlatLaf.style", "arc: 16");
        folderPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 190));
        folderPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        folderPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
                new EmptyBorder(16, 16, 16, 16)));

        JLabel folderTitle = new JLabel("Received Files Folder");
        folderTitle.setFont(new Font("Segoe UI", Font.BOLD, 14));
        folderTitle.setForeground(COLOR_TEXT);
        folderTitle.setBorder(new EmptyBorder(0, 0, 10, 0));
        folderTitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        JTextField folderPathField = new JTextField(ConfigManager.getReceivedFolderPath());
        folderPathField.setEditable(false);
        folderPathField.setBackground(BG_MAIN);
        folderPathField.setForeground(COLOR_TEXT);
        folderPathField.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        folderPathField.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER),
                new EmptyBorder(8, 10, 8, 10)));
        folderPathField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        folderPathField.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel folderBtns = new JPanel(new GridLayout(1, 2, 10, 0));
        folderBtns.setBackground(BG_SURFACE);
        folderBtns.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        folderBtns.setAlignmentX(Component.LEFT_ALIGNMENT);

        JButton browseFolderBtn = createActionButton("Change Folder", COLOR_INFO, Color.WHITE);
        browseFolderBtn.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(getReceivedFolder());
            chooser.setDialogTitle("Select Received Files Folder");
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                java.io.File chosen = chooser.getSelectedFile();
                if (chosen != null) {
                    ConfigManager.setReceivedFolderPath(chosen.getAbsolutePath());
                    folderPathField.setText(ConfigManager.getReceivedFolderPath());
                    log("📁 Received folder updated: " + chosen.getAbsolutePath());
                }
            }
        });

        JButton resetFolderBtn = createActionButton("Reset Default", BG_VARIANT, COLOR_TEXT);
        resetFolderBtn.addActionListener(e -> {
            ConfigManager.setReceivedFolderPath(ConfigManager.getDefaultReceivedFolder());
            folderPathField.setText(ConfigManager.getReceivedFolderPath());
            log("📁 Received folder reset to default.");
        });

        folderBtns.add(browseFolderBtn);
        folderBtns.add(resetFolderBtn);

        folderPanel.add(folderTitle);
        folderPanel.add(folderPathField);
        folderPanel.add(Box.createVerticalStrut(10));
        folderPanel.add(folderBtns);

        settingsPanel.add(folderPanel);
        
        JScrollPane settingsScroll = new JScrollPane(settingsPanel);
        settingsScroll.setBorder(null);
        settingsScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        settingsScroll.getViewport().setBackground(BG_MAIN);
        settingsScroll.getVerticalScrollBar().setUnitIncrement(16);

        mainCards.add(settingsScroll, "SETTINGS");

        // Buttons Row
        JPanel buttonsRow = new JPanel(new BorderLayout());
        buttonsRow.setBackground(BG_SURFACE);
        buttonsRow.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, COLOR_BORDER),
                new EmptyBorder(10, 14, 10, 14)));

        JButton stopBtn = createActionButton("Stop Server", COLOR_POWER, Color.WHITE);
        stopBtn.setPreferredSize(new Dimension(0, 42));
        stopBtn.addActionListener(e -> showStyledConfirm("Exit", "Stop server and exit?", () -> stopServer()));

        buttonsRow.add(stopBtn, BorderLayout.CENTER);

        // Main Layout Assembly
        JPanel topWrapper = new JPanel();
        topWrapper.setLayout(new BoxLayout(topWrapper, BoxLayout.Y_AXIS));
        topWrapper.add(header);
        topWrapper.add(tabsPanel);

        frame.add(topWrapper, BorderLayout.NORTH);
        frame.add(mainCards, BorderLayout.CENTER);
        frame.add(buttonsRow, BorderLayout.SOUTH);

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

    static JLabel createTabLabel(String title, boolean active) {
        JLabel tab = new JLabel(title, SwingConstants.CENTER);
        tab.setFont(new Font("Segoe UI", active ? Font.BOLD : Font.PLAIN, 12));
        tab.setForeground(active ? COLOR_INFO : COLOR_SECOND);
        tab.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        tab.setBorder(active
                ? BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 2, 0, COLOR_INFO), new EmptyBorder(10, 0, 10, 0))
                : new EmptyBorder(10, 0, 10, 0));
        return tab;
    }

    static class ScrollablePanel extends JPanel implements Scrollable {
        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }
        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }
        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 64;
        }
        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }
        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    static JButton createActionButton(String text, Color bg, Color fg) {
        JButton btn = new JButton(text);
        btn.setBackground(bg);
        btn.setForeground(fg);
        btn.setFont(new Font("Segoe UI", Font.BOLD, 12));
        btn.setBorderPainted(false);
        btn.setFocusPainted(false);
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btn.putClientProperty("FlatLaf.style", "arc: 12");
        btn.setBorder(new EmptyBorder(8, 12, 8, 12));
        btn.setPreferredSize(new Dimension(140, 42));
        return btn;
    }

    static java.io.File getReceivedFolder() {
        java.io.File dir = new java.io.File(ConfigManager.getReceivedFolderPath());
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    static void updateTransferProgress(String status, int percent) {
        SwingUtilities.invokeLater(() -> {
            if (transferStatusLabel != null) {
                transferStatusLabel.setVisible(true);
                transferStatusLabel.setText(status);
            }
            if (transferProgressBar != null) {
                int clamped = Math.max(0, Math.min(100, percent));
                transferProgressBar.setVisible(true);
                transferProgressBar.setValue(clamped);
                transferProgressBar.setString(clamped + "%");
            }
        });
    }

    static void hideTransferProgress() {
        SwingUtilities.invokeLater(() -> {
            if (transferStatusLabel != null) {
                transferStatusLabel.setVisible(false);
                transferStatusLabel.setText("");
            }
            if (transferProgressBar != null) {
                transferProgressBar.setVisible(false);
                transferProgressBar.setValue(0);
                transferProgressBar.setString("0%");
            }
        });
    }

    static void sendTextToPhone() {
        try {
            java.awt.datatransfer.Clipboard cb = Toolkit.getDefaultToolkit().getSystemClipboard();
            String currentText = "";
            if (cb.isDataFlavorAvailable(java.awt.datatransfer.DataFlavor.stringFlavor)) {
                currentText = (String) cb.getData(java.awt.datatransfer.DataFlavor.stringFlavor);
            }
            JTextArea textArea = new JTextArea(currentText, 5, 28);
            textArea.setBackground(BG_VARIANT);
            textArea.setForeground(COLOR_TEXT);
            textArea.setCaretColor(COLOR_TEXT);
            textArea.setLineWrap(true);
            textArea.setWrapStyleWord(true);
            JScrollPane scroll = new JScrollPane(textArea);
            scroll.setBorder(BorderFactory.createLineBorder(COLOR_BORDER));
            int res = JOptionPane.showConfirmDialog(frame, scroll, "Send Text to Phone Clipboard", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (res == JOptionPane.OK_OPTION && !textArea.getText().isEmpty()) {
                cb.setContents(new java.awt.datatransfer.StringSelection(textArea.getText()), null);
                offerCommand("PULL_TEXT_FROM_PC");
                log("📤 Queued text push to phone (" + textArea.getText().length() + " chars)");
            }
        } catch (Exception ex) {
            log("❌ Send text error: " + ex.getMessage());
        }
    }

    static void chooseAndSendFileToPhone() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select File to Send to Phone");
        if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            java.io.File file = chooser.getSelectedFile();
            if (file != null && file.exists() && file.isFile()) {
                pendingOutgoingFile = file;
                pendingOutgoingFileId = String.valueOf(System.currentTimeMillis());
                offerCommand("PULL_FILE_FROM_PC");
                updateTransferProgress("Waiting for phone to download " + file.getName() + "...", 0);
                log("📤 File queued for phone: " + file.getName() + " (" + Math.max(1, file.length() / 1024) + " KB)");
            }
        }
    }

    static void openReceivedFolder() {
        try {
            java.awt.Desktop.getDesktop().open(getReceivedFolder());
        } catch (Exception ex) {
            log("❌ Could not open folder: " + ex.getMessage());
        }
    }

    // ============================================================
    //  Mini Card
    // ============================================================
    static JPanel createMiniCard(String title, String value, Color accentColor) {
        JPanel card = new JPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBackground(BG_SURFACE);
        card.putClientProperty("FlatLaf.style", "arc: 14");
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(COLOR_BORDER, 1, true),
                new EmptyBorder(8, 10, 8, 10)));

        JPanel accentBar = new JPanel();
        accentBar.setBackground(accentColor);
        accentBar.setPreferredSize(new Dimension(24, 3));
        accentBar.setMaximumSize(new Dimension(24, 3));
        accentBar.setAlignmentX(Component.LEFT_ALIGNMENT);
        accentBar.putClientProperty("FlatLaf.style", "arc: 999");

        JLabel titleLabel = new JLabel(title);
        titleLabel.setFont(new Font("Segoe UI", Font.PLAIN, 10));
        titleLabel.setForeground(COLOR_SECOND);
        titleLabel.setBorder(new EmptyBorder(5, 0, 2, 0));
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel valueLabel = new JLabel(value);
        valueLabel.setFont(new Font("Segoe UI", Font.BOLD, 12));
        valueLabel.setForeground(COLOR_TEXT);
        valueLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        valueLabel.setPreferredSize(new Dimension(120, 20));
        valueLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 20));

        card.add(accentBar);
        card.add(titleLabel);
        card.add(valueLabel);
        card.putClientProperty("valueLabel", valueLabel);
        return card;
    }

    static void refreshPairingQR() {
        if (pairingQrLabel == null) return;
        final String ipSnapshot = cachedIp;
        new Thread(() -> {
            try {
                String json = String.format(java.util.Locale.US, "{\"id\":\"%s\",\"ip\":\"%s\",\"port\":5000,\"name\":\"%s\",\"code\":\"%s\"}",
                        ConfigManager.getPcId(), ipSnapshot, cachedHostName, currentConnectionCode);
                String qrUrl = "https://api.qrserver.com/v1/create-qr-code/?size=120x120&margin=0&data="
                        + java.net.URLEncoder.encode(json, "UTF-8");
                java.net.URLConnection conn = new java.net.URL(qrUrl).openConnection();
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(4000);
                java.awt.Image image = javax.imageio.ImageIO.read(conn.getInputStream());
                if (image != null) {
                    SwingUtilities.invokeLater(() -> {
                        pairingQrLabel.setText("");
                        pairingQrLabel.setIcon(new ImageIcon(image));
                    });
                }
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    if (pairingQrLabel.getIcon() == null) {
                        pairingQrLabel.setText("QR Error");
                    }
                });
            }
        }).start();
    }

    static void refreshNetworkInfo() {
        String latestIp = getLocalIpAddress();
        if (latestIp != null && !latestIp.equals(cachedIp)) {
            cachedIp = latestIp;
            if (ipValueLabel != null) {
                ipValueLabel.setText(cachedIp);
            }
            log("🔄 Network IP updated: http://" + cachedIp + ":5000");
            refreshPairingQR();
        }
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
    //  Log (console only)
    // ============================================================
    static void log(String message) {
        String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        System.out.println("[" + time + "] " + message);
    }

    // ============================================================
    //  Update Connection Label
    // ============================================================
    static void updateConnection(String ip) {
        updateConnection(ip, null);
    }

    static void updateConnection(String ip, String phoneName) {
        if (ip != null) {
            if (!ip.equals(connectedClientIP)) {
                connectedClientName = (phoneName != null && !phoneName.isBlank()) ? phoneName.trim() : null;
            } else if (phoneName != null && !phoneName.isBlank()) {
                connectedClientName = phoneName.trim();
            }
            connectedClientIP = ip;
            lastActivityTime = System.currentTimeMillis();
        }
        SwingUtilities.invokeLater(() -> {
            if (ip == null) {
                connectionLabel.setText("Waiting for phone...");
                return;
            }
            String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
            String devicePart = (connectedClientName != null && !connectedClientName.isBlank())
                    ? connectedClientName + "  (" + ip + ")"
                    : ip;
            connectionLabel.setText("📱  " + devicePart + "  —  " + time);
        });
    }

    // ============================================================
    //  Stop Server
    // ============================================================
    static void stopServer() {
        log("Stopping server...");
        serverStopping = true;
        synchronized (pollMonitor) {
            pollMonitor.notifyAll();
        }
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
                
                sendResponse(exchange, 200, "PONG:" + pcName + ":" + pcId + ":" + status + ":" + requireCode);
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
                    String phoneName = extractField(body, "phoneName");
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

                    boolean isAuthorized = (!requireCode) || (code != null && normalizeDigits(code).equals(currentConnectionCode));
                    log("Connection attempt - provided code: " + code + ", expected: " + currentConnectionCode + ", isAuthorized: " + isAuthorized);

                    if (isAuthorized) {
                        String responseJson = "{\"status\":\"success\",\"pcId\":\"" + ConfigManager.getPcId() + "\"}";
                        sendResponse(exchange, 200, responseJson);
                        log("📱 Connected successfully with Phone: " + (phoneName != null ? phoneName : phoneId) + " (" + clientIP + ")");
                        updateConnection(clientIP, phoneName);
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
                    connectedClientName = null;
                    updateConnection(null, null);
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

                    try {
                        java.awt.Point mousePos = java.awt.MouseInfo.getPointerInfo().getLocation();
                        java.awt.Graphics2D g2d = screenshot.createGraphics();
                        g2d.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                        
                        int x = mousePos.x;
                        int y = mousePos.y;
                        
                        // Small standard cursor shape
                        int[] xPoints = {x, x, x + 4, x + 10};
                        int[] yPoints = {y, y + 15, y + 11, y + 11};
                        
                        g2d.setColor(Color.WHITE);
                        g2d.fillPolygon(xPoints, yPoints, 4);
                        g2d.setColor(Color.BLACK);
                        g2d.drawPolygon(xPoints, yPoints, 4);
                        
                        g2d.dispose();
                    } catch (Exception ignore) {}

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
                    java.util.List<Integer> keyCodes = new java.util.ArrayList<>();
                    java.util.regex.Matcher keyMatcher = java.util.regex.Pattern.compile("\"([^\"]*)\"").matcher(keysArrayStr);
                    while (keyMatcher.find()) {
                        String p = keyMatcher.group(1).trim();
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
            // server.createContext("/wakeup", exchange -> {
            //     addCorsHeaders(exchange);
            //     if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
            //         sendResponse(exchange, 204, "");
            //         return;
            //     }
            //     if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            //         sendResponse(exchange, 405, "Method Not Allowed");
            //         return;
            //     }
            //     try {
            //         String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            //         String mac = extractField(body, "mac");
            //         if (mac == null || mac.isEmpty()) {
            //             sendResponse(exchange, 400, "Missing mac address");
            //             return;
            //         }
            //         String cleanMac = mac.replace(":", "").replace("-", "");
            //         byte[] macBytes = new byte[6];
            //         for (int i = 0; i < 6; i++) {
            //             macBytes[i] = (byte) Integer.parseInt(cleanMac.substring(i * 2, i * 2 + 2), 16);
            //         }
            //
            //         byte[] packet = new byte[102];
            //         for (int i = 0; i < 6; i++) {
            //             packet[i] = (byte) 0xFF;
            //         }
            //         for (int i = 1; i <= 16; i++) {
            //             System.arraycopy(macBytes, 0, packet, i * 6, 6);
            //         }
            //
            //         java.net.DatagramSocket ds = new java.net.DatagramSocket();
            //         ds.setBroadcast(true);
            //         ds.send(new java.net.DatagramPacket(packet, packet.length,
            //                 java.net.InetAddress.getByName("255.255.255.255"), 9));
            //         ds.send(new java.net.DatagramPacket(packet, packet.length,
            //                 java.net.InetAddress.getByName("192.168.1.255"), 9));
            //         ds.close();
            //
            //         sendResponse(exchange, 200, "Wake signal sent to " + mac);
            //         log("⚡ WoL packet sent to " + mac);
            //     } catch (Exception e) {
            //         log("❌ WoL error: " + e.getMessage());
            //         sendResponse(exchange, 500, "WoL error: " + e.getMessage());
            //     }
            // });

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

            // POST /file/upload
            server.createContext("/file/upload", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                String rawName = exchange.getRequestHeaders().getFirst("X-File-Name");
                String fileName = "received_file";
                if (rawName != null && !rawName.isBlank()) {
                    try {
                        fileName = java.net.URLDecoder.decode(rawName, StandardCharsets.UTF_8);
                    } catch (Exception ignored) {
                        fileName = rawName;
                    }
                }
                fileName = new java.io.File(fileName).getName().replaceAll("[\\\\/:*?\"<>|]", "_");
                if (fileName.isBlank()) fileName = "received_file";

                long totalSize = -1;
                String sizeHeader = exchange.getRequestHeaders().getFirst("X-File-Size");
                if (sizeHeader == null) sizeHeader = exchange.getRequestHeaders().getFirst("Content-Length");
                if (sizeHeader != null) {
                    try { totalSize = Long.parseLong(sizeHeader.trim()); } catch (Exception ignored) {}
                }

                java.io.File outDir = getReceivedFolder();
                java.io.File outFile = new java.io.File(outDir, fileName);
                if (outFile.exists()) {
                    int dot = fileName.lastIndexOf('.');
                    String base = dot > 0 ? fileName.substring(0, dot) : fileName;
                    String ext = dot > 0 ? fileName.substring(dot) : "";
                    outFile = new java.io.File(outDir, base + "_" + System.currentTimeMillis() + ext);
                }

                try (InputStream is = exchange.getRequestBody();
                     java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                    byte[] buffer = new byte[65536];
                    long received = 0;
                    int read;
                    long lastUiUpdate = 0;
                    updateTransferProgress("Receiving " + outFile.getName() + "...", 0);
                    while ((read = is.read(buffer)) != -1) {
                        fos.write(buffer, 0, read);
                        received += read;
                        long now = System.currentTimeMillis();
                        if (now - lastUiUpdate > 80) {
                            lastUiUpdate = now;
                            int pct = totalSize > 0 ? (int) Math.min(99, (received * 100L) / totalSize) : 0;
                            updateTransferProgress("Receiving " + outFile.getName() + " (" + pct + "%)", pct);
                        }
                    }
                    hideTransferProgress();
                    log("📁 Received file: " + outFile.getAbsolutePath());
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    sendResponse(exchange, 200, "{\"status\":\"success\",\"file\":\"" + outFile.getName().replace("\"", "") + "\"}");
                } catch (Exception e) {
                    hideTransferProgress();
                    log("❌ File upload error: " + e.getMessage());
                    sendResponse(exchange, 500, "Upload failed: " + e.getMessage());
                }
            });

            // GET /file/pending
            server.createContext("/file/pending", exchange -> {
                addCorsHeaders(exchange);
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                java.io.File f = pendingOutgoingFile;
                String fid = pendingOutgoingFileId;
                if (f != null && f.exists() && fid != null) {
                    String safeName = f.getName().replace("\\", "\\\\").replace("\"", "\\\"");
                    sendResponse(exchange, 200, "{\"id\":\"" + fid + "\",\"name\":\"" + safeName + "\",\"size\":" + f.length() + "}");
                } else {
                    sendResponse(exchange, 200, "{\"id\":null}");
                }
            });

            // GET /file/download
            server.createContext("/file/download", exchange -> {
                addCorsHeaders(exchange);
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                java.io.File f = pendingOutgoingFile;
                if (f == null || !f.exists()) {
                    sendResponse(exchange, 404, "No pending file");
                    return;
                }
                long totalSize = f.length();
                exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
                exchange.getResponseHeaders().set("X-File-Name", java.net.URLEncoder.encode(f.getName(), StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(200, totalSize);
                try (java.io.FileInputStream fis = new java.io.FileInputStream(f);
                     OutputStream os = exchange.getResponseBody()) {
                    byte[] buffer = new byte[65536];
                    long sent = 0;
                    int read;
                    long lastUiUpdate = 0;
                    updateTransferProgress("Sending " + f.getName() + "...", 0);
                    while ((read = fis.read(buffer)) != -1) {
                        os.write(buffer, 0, read);
                        sent += read;
                        long now = System.currentTimeMillis();
                        if (now - lastUiUpdate > 80) {
                            lastUiUpdate = now;
                            int pct = totalSize > 0 ? (int) Math.min(99, (sent * 100L) / totalSize) : 0;
                            updateTransferProgress("Sending " + f.getName() + " (" + pct + "%)", pct);
                        }
                    }
                    os.flush();
                    pendingOutgoingFile = null;
                    pendingOutgoingFileId = null;
                    hideTransferProgress();
                    log("📤 Sent file to phone: " + f.getName());
                } catch (Exception e) {
                    hideTransferProgress();
                    log("❌ File download error: " + e.getMessage());
                }
            });

            // GET /speedtest
            server.createContext("/speedtest", exchange -> {
                addCorsHeaders(exchange);
                if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
                    sendResponse(exchange, 204, "");
                    return;
                }
                if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
                    sendResponse(exchange, 405, "Method Not Allowed");
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
                exchange.getResponseHeaders().set("Cache-Control", "no-store, no-cache");
                exchange.sendResponseHeaders(200, SPEEDTEST_PAYLOAD.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(SPEEDTEST_PAYLOAD);
                }
            });

            // ✅ CachedThreadPool لدعم stream و commands في نفس الوقت
            server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
            server.createContext("/poll", exchange -> {
                addCorsHeaders(exchange);
                exchange.getResponseHeaders().set("Cache-Control", "no-store, no-cache");
                if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                    String clientIP = exchange.getRemoteAddress().getAddress().getHostAddress();
                    if (clientIP.equals(connectedClientIP)) {
                        lastActivityTime = System.currentTimeMillis();
                    }

                    long waitMs = 0;
                    String query = exchange.getRequestURI().getQuery();
                    if (query != null && query.contains("wait=")) {
                        try {
                            String w = query.split("wait=")[1].split("&")[0];
                            waitMs = Math.max(0, Math.min(20000, Long.parseLong(w)));
                        } catch (Exception ignored) {
                        }
                    }

                    long myEpoch;
                    synchronized (pollMonitor) {
                        if (waitMs > 0) {
                            activePollEpoch++;
                            myEpoch = activePollEpoch;
                            pollMonitor.notifyAll();
                        } else {
                            myEpoch = activePollEpoch;
                        }
                    }

                    String cmd = pendingCommands.poll();
                    if (cmd == null && waitMs > 0) {
                        long deadline = System.currentTimeMillis() + waitMs;
                        synchronized (pollMonitor) {
                            while (!serverStopping && myEpoch == activePollEpoch) {
                                cmd = pendingCommands.poll();
                                if (cmd != null) break;
                                long remaining = deadline - System.currentTimeMillis();
                                if (remaining <= 0) break;
                                try {
                                    pollMonitor.wait(remaining);
                                } catch (InterruptedException ignored) {
                                    break;
                                }
                            }
                        }
                    }

                    if (clientIP.equals(connectedClientIP)) {
                        lastActivityTime = System.currentTimeMillis();
                    }
                    try {
                        sendResponse(exchange, 200, cmd == null ? "NONE" : cmd);
                    } catch (IOException sendErr) {
                        if (cmd != null) {
                            offerCommand(cmd);
                        }
                        throw sendErr;
                    }
                } else {
                    sendResponse(exchange, 405, "Method Not Allowed");
                }
            });
        server.start();

            refreshNetworkInfo();
            String ip = cachedIp;
            String name = cachedHostName;
            log("✅ Server started successfully.");
            log("🖥️  PC Name : " + name);
            log("🌐  Address : http://" + ip + ":5000");
            java.util.List<String> allIps = getAllLocalIpAddresses();
            if (allIps.size() > 1) {
                log("📡  All IPs : " + String.join(", ", allIps));
            }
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

    private static boolean isVirtualOrIgnoredInterface(NetworkInterface iface) {
        try {
            if (iface.isLoopback() || !iface.isUp() || iface.isVirtual()) {
                return true;
            }
            String combined = (iface.getName() + " " + iface.getDisplayName()).toLowerCase();
            String[] ignoredTokens = {
                "vbox", "virtualbox", "vmware", "wsl", "docker", "hyper",
                "vethernet", "virtual", "tap-", "tun", "wireguard", "zerotier",
                "hamachi", "bluetooth", "npcap", "loopback", "teredo", "isatap"
            };
            for (String token : ignoredTokens) {
                if (combined.contains(token)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            return true;
        }
        return false;
    }

    private static java.util.List<String> getAllLocalIpAddresses() {
        java.util.List<String> ips = new java.util.ArrayList<>();
        try {
            java.util.Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                if (isVirtualOrIgnoredInterface(iface)) {
                    continue;
                }
                java.util.Enumeration<InetAddress> addresses = iface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (!addr.isLoopbackAddress() && !addr.isLinkLocalAddress() && addr instanceof java.net.Inet4Address) {
                        ips.add(addr.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return ips;
    }

    private static String getLocalIpAddress() {
        String bestIp = null;
        int bestScore = -1;
        try {
            java.util.Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                if (isVirtualOrIgnoredInterface(iface)) {
                    continue;
                }
                String combined = (iface.getName() + " " + iface.getDisplayName()).toLowerCase();
                boolean isWifi = combined.contains("wi-fi") || combined.contains("wifi")
                        || combined.contains("wlan") || combined.contains("wireless");

                java.util.Enumeration<InetAddress> addresses = iface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (addr.isLoopbackAddress() || addr.isLinkLocalAddress() || !(addr instanceof java.net.Inet4Address)) {
                        continue;
                    }
                    String host = addr.getHostAddress();
                    int score = 1;
                    if (addr.isSiteLocalAddress()) score += 2;
                    if (host.startsWith("192.168.")) score += 2;
                    if (isWifi) score += 3;
                    if (score > bestScore) {
                        bestScore = score;
                        bestIp = host;
                    }
                }
            }
        } catch (Exception e) {
            // ignore
        }
        if (bestIp != null) {
            return bestIp;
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
            case "del":
                return KeyEvent.VK_DELETE;
            case "insert":
            case "ins":
                return KeyEvent.VK_INSERT;
            case "printscreen":
            case "prtsc":
                return KeyEvent.VK_PRINTSCREEN;
            case "capslock":
            case "caps":
                return KeyEvent.VK_CAPS_LOCK;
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
            case "pageup":
            case "pgup":
                return KeyEvent.VK_PAGE_UP;
            case "pagedown":
            case "pgdn":
                return KeyEvent.VK_PAGE_DOWN;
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
            case "`":
                return KeyEvent.VK_BACK_QUOTE;
            case "-":
                return KeyEvent.VK_MINUS;
            case "=":
                return KeyEvent.VK_EQUALS;
            case "[":
                return KeyEvent.VK_OPEN_BRACKET;
            case "]":
                return KeyEvent.VK_CLOSE_BRACKET;
            case "\\":
                return KeyEvent.VK_BACK_SLASH;
            case ";":
                return KeyEvent.VK_SEMICOLON;
            case "'":
                return KeyEvent.VK_QUOTE;
            case ",":
                return KeyEvent.VK_COMMA;
            case ".":
                return KeyEvent.VK_PERIOD;
            case "/":
                return KeyEvent.VK_SLASH;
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
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type, X-File-Name, X-File-Size");
        exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
    }
}
