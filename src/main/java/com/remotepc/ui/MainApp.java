package com.remotepc.ui;

import atlantafx.base.controls.ToggleSwitch;
import com.remotepc.config.ConfigManager;
import com.remotepc.network.NetworkUtils;
import com.remotepc.server.RemoteServer;
import com.remotepc.theme.AppTheme;
import com.remotepc.util.QrGenerator;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Screen;
import javafx.stage.Stage;
import org.kordamp.ikonli.feather.Feather;
import org.kordamp.ikonli.javafx.FontIcon;

import java.awt.Desktop;
import java.io.File;
import java.net.URI;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class MainApp extends Application {

    private static final String MOBILE_APP_URL = "https://github.com/ThorsVinland/RemoteControl-Mobile/releases/latest";
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final RemoteServer server = new RemoteServer();

    private Stage primaryStage;
    private BorderPane rootPane;
    private String activeThemeId;
    private boolean darkMode;
    private AppTheme.ColorPalette palette;

    // Header & status widgets
    private Circle statusDot;
    private Label statusPillLabel;
    private Button themeModeBtn;
    private Button footerToggleBtn;

    // Tab views
    private Button tabDashboardBtn;
    private Button tabToolsBtn;
    private Button tabSettingsBtn;
    private StackPane contentStack;
    private ScrollPane dashboardView;
    private ScrollPane toolsView;
    private ScrollPane settingsView;

    // Dashboard dynamic widgets
    private Label ipCardValue;
    private Label connectionValueLabel;
    private Circle connectionBannerDot;
    private ImageView pairingQrView;
    private Label pairingCodeLabel;
    private ToggleSwitch requireCodeDashSwitch;
    private ToggleSwitch requireCodeSettingsSwitch;

    // Transfer & Tools dynamic widgets
    private VBox transferProgressBox;
    private Label transferStatusLabel;
    private Label transferPercentLabel;
    private ProgressBar transferProgressBar;
    private VBox interfacesListBox;

    // Settings dynamic widgets
    private ToggleSwitch darkModeSwitch;
    private VBox presetsContainer;
    private TextField folderPathField;
    private ImageView downloadQrView;

    // Icon references that recolor on theme changes
    private FontIcon brandIcon;
    private FontIcon deviceCardIcon;
    private FontIcon ipCardIcon;
    private FontIcon portCardIcon;

    private volatile String currentIp = "Detecting...";
    private volatile List<NetworkUtils.InterfaceInfo> cachedInterfaces = Collections.emptyList();
    private ScheduledExecutorService networkScheduler;

    @Override
    public void start(Stage stage) {
        this.primaryStage = stage;
        ConfigManager.loadConfig();
        this.activeThemeId = ConfigManager.getThemeId();
        this.darkMode = ConfigManager.isDarkMode();

        rootPane = new BorderPane();
        rootPane.getStyleClass().add("app-root");

        buildHeader();
        buildCenter();
        buildFooter();

        Rectangle2D visualBounds = Screen.getPrimary().getVisualBounds();
        double windowWidth = Math.min(540, Math.max(460, visualBounds.getWidth() - 32));
        double windowHeight = Math.min(680, Math.max(520, visualBounds.getHeight() - 48));

        Scene scene = new Scene(rootPane, windowWidth, windowHeight);
        scene.getStylesheets().add(getClass().getResource("/styles/app.css").toExternalForm());

        applyTheme();

        stage.setTitle("Remote PC");
        stage.setMinWidth(460);
        stage.setMinHeight(480);
        stage.setMaxHeight(visualBounds.getHeight());
        stage.setScene(scene);
        stage.centerOnScreen();
        stage.setOnCloseRequest(event -> {
            event.consume();
            confirmExit();
        });
        stage.show();

        wireServerListeners();
        startServerAsync();
        startBackgroundNetworkMonitor();
        loadDownloadQrAsync();
    }

    private void buildHeader() {
        HBox header = new HBox(10);
        header.getStyleClass().add("header-bar");
        header.setAlignment(Pos.CENTER_LEFT);

        StackPane brandBadge = new StackPane();
        brandBadge.getStyleClass().add("brand-badge");
        brandIcon = icon(Feather.MONITOR, 17);
        brandBadge.getChildren().add(brandIcon);

        VBox titleBox = new VBox(1);
        Label title = new Label("Remote PC");
        title.getStyleClass().add("app-title");
        Label subtitle = new Label("HTTP :" + RemoteServer.PORT);
        subtitle.getStyleClass().add("app-subtitle");
        titleBox.getChildren().addAll(title, subtitle);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        statusDot = new Circle(4.5);
        statusPillLabel = new Label("Starting");
        statusPillLabel.getStyleClass().add("status-pill-text");
        HBox statusPill = new HBox(6, statusDot, statusPillLabel);
        statusPill.getStyleClass().add("status-pill");
        statusPill.setAlignment(Pos.CENTER);

        themeModeBtn = new Button();
        themeModeBtn.getStyleClass().add("icon-circle-btn");
        themeModeBtn.setTooltip(new Tooltip("Toggle Dark / Light Mode"));
        themeModeBtn.setOnAction(e -> toggleDarkMode());

        header.getChildren().addAll(brandBadge, titleBox, spacer, statusPill, themeModeBtn);

        tabDashboardBtn = createTabButton("Dashboard", Feather.ACTIVITY);
        tabToolsBtn = createTabButton("Transfer & Sync", Feather.CLIPBOARD);
        tabSettingsBtn = createTabButton("Settings", Feather.SETTINGS);

        HBox.setHgrow(tabDashboardBtn, Priority.ALWAYS);
        HBox.setHgrow(tabToolsBtn, Priority.ALWAYS);
        HBox.setHgrow(tabSettingsBtn, Priority.ALWAYS);
        tabDashboardBtn.setMaxWidth(Double.MAX_VALUE);
        tabToolsBtn.setMaxWidth(Double.MAX_VALUE);
        tabSettingsBtn.setMaxWidth(Double.MAX_VALUE);

        HBox tabsBar = new HBox(4, tabDashboardBtn, tabToolsBtn, tabSettingsBtn);
        tabsBar.getStyleClass().add("segmented-bar");

        StackPane tabsWrapper = new StackPane(tabsBar);
        tabsWrapper.setPadding(new Insets(8, 14, 2, 14));

        VBox topWrapper = new VBox(0, header, tabsWrapper);
        rootPane.setTop(topWrapper);
    }

    private Button createTabButton(String text, Feather iconCode) {
        Button btn = new Button(text, icon(iconCode, 13));
        btn.setGraphicTextGap(6);
        btn.getStyleClass().add("tab-pill");
        btn.setOnAction(e -> switchTab(btn));
        return btn;
    }

    private void buildCenter() {
        dashboardView = wrapScroll(buildDashboardContent());
        toolsView = wrapScroll(buildToolsContent());
        settingsView = wrapScroll(buildSettingsContent());

        contentStack = new StackPane(dashboardView, toolsView, settingsView);
        rootPane.setCenter(contentStack);
        switchTab(tabDashboardBtn);
    }

    private ScrollPane wrapScroll(Node content) {
        ScrollPane sp = new ScrollPane(content);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("scroll-clean");
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return sp;
    }

    private VBox buildDashboardContent() {
        VBox root = new VBox(12);
        root.setPadding(new Insets(12, 16, 16, 16));

        // 1. Info Grid (Device / IP / Port)
        deviceCardIcon = icon(Feather.MONITOR, 14);
        ipCardIcon = icon(Feather.WIFI, 14);
        portCardIcon = icon(Feather.SERVER, 14);

        VBox deviceCard = createMiniCard("DEVICE", NetworkUtils.getHostName(), deviceCardIcon, null);

        ipCardValue = new Label(currentIp);
        ipCardValue.getStyleClass().add("card-value");
        VBox ipCard = createMiniCard("LOCAL IP", currentIp, ipCardIcon, ipCardValue);
        Tooltip.install(ipCard, new Tooltip("Click to copy IP"));
        ipCard.setCursor(Cursor.HAND);
        ipCard.setOnMouseClicked(e -> copyToClipboard(currentIp, "IP copied to clipboard"));

        VBox portCard = createMiniCard("PORT", String.valueOf(RemoteServer.PORT), portCardIcon, null);

        GridPane infoGrid = new GridPane();
        infoGrid.setHgap(10);
        for (int i = 0; i < 3; i++) {
            ColumnConstraints col = new ColumnConstraints();
            col.setPercentWidth(33.33);
            infoGrid.getColumnConstraints().add(col);
        }
        infoGrid.add(deviceCard, 0, 0);
        infoGrid.add(ipCard, 1, 0);
        infoGrid.add(portCard, 2, 0);

        // 2. Active Connection Card (shows phone name + IP)
        HBox connCard = new HBox(10);
        connCard.getStyleClass().add("card");
        connCard.setAlignment(Pos.CENTER_LEFT);
        connCard.setPadding(new Insets(12, 14, 12, 14));

        connectionBannerDot = new Circle(4.5);
        Label connTitle = new Label("Connected Device");
        connTitle.getStyleClass().add("muted-text");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        connectionValueLabel = new Label("Waiting for phone...");
        connectionValueLabel.getStyleClass().add("card-value");
        connCard.getChildren().addAll(connectionBannerDot, connTitle, spacer, connectionValueLabel);

        // 3. Pair Phone Card
        VBox pairingCard = new VBox(10);
        pairingCard.getStyleClass().add("card");
        pairingCard.setAlignment(Pos.CENTER);

        HBox pairHeader = new HBox(8, icon(Feather.SMARTPHONE, 14), new Label("PAIR PHONE") {{
            getStyleClass().add("section-label");
        }});
        pairHeader.setAlignment(Pos.CENTER_LEFT);
        pairHeader.setMaxWidth(Double.MAX_VALUE);

        pairingQrView = new ImageView();
        pairingQrView.setFitWidth(140);
        pairingQrView.setFitHeight(140);
        pairingQrView.setPreserveRatio(true);
        StackPane qrFrame = new StackPane(pairingQrView);
        qrFrame.getStyleClass().add("qr-frame");
        qrFrame.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);

        pairingCodeLabel = new Label(formatSpacedCode(server.getCurrentConnectionCode()));
        pairingCodeLabel.getStyleClass().add("pairing-code-text");
        StackPane codeBox = new StackPane(pairingCodeLabel);
        codeBox.getStyleClass().add("pairing-code-box");
        codeBox.setMaxWidth(Region.USE_PREF_SIZE);

        Button copyCodeBtn = new Button("Copy Code", icon(Feather.COPY, 12));
        copyCodeBtn.getStyleClass().add("secondary-btn");
        copyCodeBtn.setOnAction(e -> copyToClipboard(server.getCurrentConnectionCode(), "Pairing code copied"));

        Button refreshCodeBtn = new Button("New Code", icon(Feather.REFRESH_CW, 12));
        refreshCodeBtn.getStyleClass().add("secondary-btn");
        refreshCodeBtn.setOnAction(e -> {
            String nextCode = server.regeneratePairingCode();
            pairingCodeLabel.setText(formatSpacedCode(nextCode));
            refreshPairingQrAsync();
        });

        HBox codeActions = new HBox(10, copyCodeBtn, refreshCodeBtn);
        codeActions.setAlignment(Pos.CENTER);

        requireCodeDashSwitch = new ToggleSwitch("Require pairing code");
        requireCodeDashSwitch.setSelected(server.isRequireCode());
        requireCodeDashSwitch.selectedProperty().addListener((obs, oldVal, newVal) -> syncRequireCode(newVal));

        pairingCard.getChildren().addAll(
                pairHeader, qrFrame, codeBox, codeActions, requireCodeDashSwitch
        );

        root.getChildren().addAll(infoGrid, connCard, pairingCard);
        return root;
    }

    private VBox buildToolsContent() {
        VBox root = new VBox(12);
        root.setPadding(new Insets(12, 16, 16, 16));

        // Text Sync Card (Send Text & Receive Text only)
        VBox clipCard = new VBox(10);
        clipCard.getStyleClass().add("card");

        HBox clipHeader = new HBox(8, icon(Feather.CLIPBOARD, 14), new Label("TEXT SYNC") {{
            getStyleClass().add("section-label");
        }});
        clipHeader.setAlignment(Pos.CENTER_LEFT);

        Button sendTextBtn = new Button("Send Text", icon(Feather.UPLOAD, 14));
        sendTextBtn.getStyleClass().add("primary-btn");
        sendTextBtn.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(sendTextBtn, Priority.ALWAYS);
        sendTextBtn.setOnAction(e -> showSendTextDialog());

        Button recvTextBtn = new Button("Receive Text", icon(Feather.DOWNLOAD, 14));
        recvTextBtn.getStyleClass().add("secondary-btn");
        recvTextBtn.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(recvTextBtn, Priority.ALWAYS);
        recvTextBtn.setOnAction(e -> server.queueRequestTextFromPhone());

        HBox clipButtons = new HBox(10, sendTextBtn, recvTextBtn);
        clipCard.getChildren().addAll(clipHeader, clipButtons);

        // File Transfer Card (Send File & Open Saved Folder + auto-hiding progress)
        VBox fileCard = new VBox(10);
        fileCard.getStyleClass().add("card");

        HBox fileHeader = new HBox(8, icon(Feather.FILE, 14), new Label("FILE TRANSFER") {{
            getStyleClass().add("section-label");
        }});
        fileHeader.setAlignment(Pos.CENTER_LEFT);

        Button sendFileBtn = new Button("Send File to Phone", icon(Feather.SEND, 14));
        sendFileBtn.getStyleClass().add("primary-btn");
        sendFileBtn.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(sendFileBtn, Priority.ALWAYS);
        sendFileBtn.setOnAction(e -> chooseAndSendFile());

        Button openFolderBtn = new Button("Open Saved Folder", icon(Feather.FOLDER, 14));
        openFolderBtn.getStyleClass().add("secondary-btn");
        openFolderBtn.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(openFolderBtn, Priority.ALWAYS);
        openFolderBtn.setOnAction(e -> openReceivedFolder());

        HBox fileButtons = new HBox(10, sendFileBtn, openFolderBtn);

        transferStatusLabel = new Label("");
        transferStatusLabel.getStyleClass().add("muted-text");
        transferPercentLabel = new Label("0%");
        transferPercentLabel.getStyleClass().add("card-value");
        Region progSpacer = new Region();
        HBox.setHgrow(progSpacer, Priority.ALWAYS);
        HBox progHeader = new HBox(8, transferStatusLabel, progSpacer, transferPercentLabel);
        progHeader.setAlignment(Pos.CENTER_LEFT);

        transferProgressBar = new ProgressBar(0);
        transferProgressBar.setMaxWidth(Double.MAX_VALUE);
        transferProgressBar.getStyleClass().add("transfer-progress");

        transferProgressBox = new VBox(6, progHeader, transferProgressBar);
        transferProgressBox.setVisible(false);
        transferProgressBox.setManaged(false);

        fileCard.getChildren().addAll(fileHeader, fileButtons, transferProgressBox);

        // Active Network Interfaces Card
        VBox netCard = new VBox(10);
        netCard.getStyleClass().add("card");

        HBox netHeader = new HBox(8);
        netHeader.setAlignment(Pos.CENTER_LEFT);
        Label netTitle = new Label("ACTIVE NETWORK INTERFACES");
        netTitle.getStyleClass().add("section-label");
        Region netSpacer = new Region();
        HBox.setHgrow(netSpacer, Priority.ALWAYS);
        Button refreshNetBtn = new Button("Refresh", icon(Feather.REFRESH_CW, 12));
        refreshNetBtn.getStyleClass().add("secondary-btn");
        refreshNetBtn.setPadding(new Insets(4, 10, 4, 10));
        refreshNetBtn.setOnAction(e -> CompletableFuture.runAsync(() -> pollNetworkInterfaces(true)));
        netHeader.getChildren().addAll(icon(Feather.WIFI, 14), netTitle, netSpacer, refreshNetBtn);

        interfacesListBox = new VBox(8);
        renderInterfacesList();

        netCard.getChildren().addAll(netHeader, interfacesListBox);
        root.getChildren().addAll(clipCard, fileCard, netCard);
        return root;
    }

    private VBox buildSettingsContent() {
        VBox root = new VBox(12);
        root.setPadding(new Insets(12, 16, 16, 16));

        VBox themeCard = new VBox(10);
        themeCard.getStyleClass().add("card");

        HBox themeHeader = new HBox(8, icon(Feather.SUN, 14), new Label("APPEARANCE & THEME") {{
            getStyleClass().add("section-label");
        }});
        themeHeader.setAlignment(Pos.CENTER_LEFT);

        darkModeSwitch = new ToggleSwitch("Dark Mode");
        darkModeSwitch.setSelected(darkMode);
        darkModeSwitch.selectedProperty().addListener((obs, oldVal, newVal) -> {
            if (darkMode != newVal) {
                darkMode = newVal;
                ConfigManager.setDarkMode(darkMode);
                applyTheme();
            }
        });

        Label presetSubtitle = new Label("Theme Preset (synced with Mobile App palette)");
        presetSubtitle.getStyleClass().add("muted-text");

        presetsContainer = new VBox(8);
        rebuildPresetCards();

        themeCard.getChildren().addAll(themeHeader, darkModeSwitch, presetSubtitle, presetsContainer);

        // Received Files Folder Card
        VBox folderCard = new VBox(10);
        folderCard.getStyleClass().add("card");

        HBox folderHeader = new HBox(8, icon(Feather.FOLDER, 14), new Label("RECEIVED FILES FOLDER") {{
            getStyleClass().add("section-label");
        }});
        folderHeader.setAlignment(Pos.CENTER_LEFT);

        folderPathField = new TextField(ConfigManager.getReceivedFolderPath());
        folderPathField.setEditable(false);
        folderPathField.getStyleClass().add("path-field");
        folderPathField.setMaxWidth(Double.MAX_VALUE);

        Button changeFolderBtn = new Button("Change Folder", icon(Feather.EDIT_2, 13));
        changeFolderBtn.getStyleClass().add("primary-btn");
        changeFolderBtn.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(changeFolderBtn, Priority.ALWAYS);
        changeFolderBtn.setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle("Select Received Files Folder");
            File currentDir = server.getReceivedFolder();
            if (currentDir.exists() && currentDir.isDirectory()) {
                chooser.setInitialDirectory(currentDir);
            }
            File chosen = chooser.showDialog(primaryStage);
            if (chosen != null) {
                ConfigManager.setReceivedFolderPath(chosen.getAbsolutePath());
                folderPathField.setText(ConfigManager.getReceivedFolderPath());
            }
        });

        Button resetFolderBtn = new Button("Reset Default", icon(Feather.ROTATE_CCW, 13));
        resetFolderBtn.getStyleClass().add("secondary-btn");
        resetFolderBtn.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(resetFolderBtn, Priority.ALWAYS);
        resetFolderBtn.setOnAction(e -> {
            ConfigManager.setReceivedFolderPath(ConfigManager.getDefaultReceivedFolder());
            folderPathField.setText(ConfigManager.getReceivedFolderPath());
        });

        HBox folderButtons = new HBox(10, changeFolderBtn, resetFolderBtn);
        folderCard.getChildren().addAll(folderHeader, folderPathField, folderButtons);

        VBox secCard = new VBox(10);
        secCard.getStyleClass().add("card");

        HBox secHeader = new HBox(8, icon(Feather.SHIELD, 14), new Label("SECURITY & IDENTITY") {{
            getStyleClass().add("section-label");
        }});
        secHeader.setAlignment(Pos.CENTER_LEFT);

        requireCodeSettingsSwitch = new ToggleSwitch("Require 6-digit pairing code");
        requireCodeSettingsSwitch.setSelected(server.isRequireCode());
        requireCodeSettingsSwitch.selectedProperty().addListener((obs, oldVal, newVal) -> syncRequireCode(newVal));

        HBox idRow = new HBox(8);
        idRow.setAlignment(Pos.CENTER_LEFT);
        Label pcIdLabel = new Label("ID: " + ConfigManager.getPcId());
        pcIdLabel.getStyleClass().add("muted-text");
        pcIdLabel.setMaxWidth(280);
        Region idSpacer = new Region();
        HBox.setHgrow(idSpacer, Priority.ALWAYS);
        Button copyIdBtn = new Button("Copy", icon(Feather.COPY, 12));
        copyIdBtn.getStyleClass().add("secondary-btn");
        copyIdBtn.setPadding(new Insets(4, 10, 4, 10));
        copyIdBtn.setOnAction(e -> copyToClipboard(ConfigManager.getPcId(), "PC ID copied"));
        idRow.getChildren().addAll(pcIdLabel, idSpacer, copyIdBtn);

        secCard.getChildren().addAll(secHeader, requireCodeSettingsSwitch, idRow);

        VBox appCard = new VBox(10);
        appCard.getStyleClass().add("card");
        appCard.setAlignment(Pos.CENTER);

        HBox appHeader = new HBox(8, icon(Feather.SMARTPHONE, 14), new Label("MOBILE APPLICATION") {{
            getStyleClass().add("section-label");
        }});
        appHeader.setAlignment(Pos.CENTER_LEFT);
        appHeader.setMaxWidth(Double.MAX_VALUE);

        downloadQrView = new ImageView();
        downloadQrView.setFitWidth(132);
        downloadQrView.setFitHeight(132);
        StackPane dlQrFrame = new StackPane(downloadQrView);
        dlQrFrame.getStyleClass().add("qr-frame");
        dlQrFrame.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);

        Button openLinkBtn = new Button("Open Download Page", icon(Feather.EXTERNAL_LINK, 13));
        openLinkBtn.getStyleClass().add("primary-btn");
        openLinkBtn.setOnAction(e -> {
            try {
                Desktop.getDesktop().browse(new URI(MOBILE_APP_URL));
            } catch (Exception ex) {
                appendLog("Could not open browser: " + ex.getMessage());
            }
        });

        appCard.getChildren().addAll(appHeader, dlQrFrame, openLinkBtn);

        root.getChildren().addAll(themeCard, folderCard, secCard, appCard);
        return root;
    }

    private void buildFooter() {
        footerToggleBtn = new Button("Stop Server", icon(Feather.POWER, 14));
        footerToggleBtn.getStyleClass().add("danger-btn");
        footerToggleBtn.setMaxWidth(Double.MAX_VALUE);
        footerToggleBtn.setOnAction(e -> confirmExit());

        HBox footer = new HBox(footerToggleBtn);
        footer.getStyleClass().add("footer-bar");
        HBox.setHgrow(footerToggleBtn, Priority.ALWAYS);
        rootPane.setBottom(footer);
    }

    private VBox createMiniCard(String titleText, String valueText, FontIcon iconNode, Label customValueLabel) {
        VBox card = new VBox(4);
        card.getStyleClass().add("mini-card");

        HBox top = new HBox(6, iconNode, new Label(titleText) {{
            getStyleClass().add("section-label");
        }});
        top.setAlignment(Pos.CENTER_LEFT);

        Label valueLabel = customValueLabel != null ? customValueLabel : new Label(valueText);
        valueLabel.getStyleClass().add("card-value");
        valueLabel.setTextOverrun(OverrunStyle.ELLIPSIS);

        card.getChildren().addAll(top, valueLabel);
        return card;
    }

    private void rebuildPresetCards() {
        if (presetsContainer == null) return;
        presetsContainer.getChildren().clear();

        for (AppTheme.ThemePreset preset : AppTheme.getPresets()) {
            AppTheme.ColorPalette preview = preset.palette(darkMode);
            boolean selected = preset.id().equals(activeThemeId);

            HBox row = new HBox(10);
            row.getStyleClass().add("preset-card");
            if (selected) row.getStyleClass().add("preset-card-selected");
            row.setAlignment(Pos.CENTER_LEFT);

            Circle c1 = new Circle(6, Color.web(preview.background()));
            c1.setStroke(Color.web(preview.border()));
            Circle c2 = new Circle(6, Color.web(preview.apps()));
            Circle c3 = new Circle(6, Color.web(preview.power()));
            HBox swatches = new HBox(4, c1, c2, c3);
            swatches.setAlignment(Pos.CENTER_LEFT);

            VBox info = new VBox(2);
            Label name = new Label(preset.name());
            name.getStyleClass().add("card-value");
            Label desc = new Label(preset.description());
            desc.getStyleClass().add("muted-text");
            info.getChildren().addAll(name, desc);

            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);

            row.getChildren().addAll(swatches, info, spacer);
            if (selected) {
                FontIcon check = icon(Feather.CHECK, 15);
                check.setIconColor(Color.web(preview.apps()));
                row.getChildren().add(check);
            }

            row.setOnMouseClicked(e -> {
                activeThemeId = preset.id();
                ConfigManager.setThemeId(activeThemeId);
                applyTheme();
            });

            presetsContainer.getChildren().add(row);
        }
    }

    private void renderInterfacesList() {
        if (interfacesListBox == null) return;
        interfacesListBox.getChildren().clear();

        List<NetworkUtils.InterfaceInfo> list = cachedInterfaces;
        if (list.isEmpty()) {
            Label empty = new Label("Scanning active LAN / Wi-Fi / Hotspot interfaces...");
            empty.getStyleClass().add("muted-text");
            interfacesListBox.getChildren().add(empty);
            return;
        }

        for (NetworkUtils.InterfaceInfo info : list) {
            HBox row = new HBox(10);
            row.getStyleClass().add("preset-card");
            row.setAlignment(Pos.CENTER_LEFT);

            FontIcon netIcon = icon(info.wifi() ? Feather.WIFI : Feather.SERVER, 15);
            if (palette != null) {
                netIcon.setIconColor(Color.web(info.wifi() ? palette.apps() : palette.info()));
            }

            VBox textCol = new VBox(2);
            Label ipLbl = new Label(info.ip());
            ipLbl.getStyleClass().add("card-value");
            Label descLbl = new Label(info.displayName());
            descLbl.getStyleClass().add("muted-text");
            descLbl.setMaxWidth(320);
            textCol.getChildren().addAll(ipLbl, descLbl);

            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);

            Button copyBtn = new Button("", icon(Feather.COPY, 12));
            copyBtn.getStyleClass().add("secondary-btn");
            copyBtn.setPadding(new Insets(5, 8, 5, 8));
            copyBtn.setOnAction(e -> copyToClipboard(info.ip(), "Copied " + info.ip()));

            row.getChildren().addAll(netIcon, textCol, spacer, copyBtn);
            interfacesListBox.getChildren().add(row);
        }
    }

    private void showSendTextDialog() {
        Clipboard clipboard = Clipboard.getSystemClipboard();
        String initialText = clipboard.hasString() ? clipboard.getString() : "";

        Dialog<String> dialog = new Dialog<>();
        dialog.initOwner(primaryStage);
        dialog.setTitle("Send Text to Phone");
        dialog.setHeaderText("Text to send to connected phone:");

        ButtonType sendType = new ButtonType("Send", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, sendType);

        TextArea area = new TextArea(initialText);
        area.setWrapText(true);
        area.setPrefRowCount(5);
        area.setPrefColumnCount(32);
        dialog.getDialogPane().setContent(area);

        dialog.setResultConverter(btn -> btn == sendType ? area.getText() : null);
        dialog.showAndWait().ifPresent(text -> {
            if (text != null && !text.isEmpty()) {
                server.queueSendTextToPhone(text);
            }
        });
    }

    private void chooseAndSendFile() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Select File to Send to Phone");
        File chosen = chooser.showOpenDialog(primaryStage);
        if (chosen != null) {
            server.queueSendFileToPhone(chosen);
        }
    }

    private void openReceivedFolder() {
        try {
            Desktop.getDesktop().open(server.getReceivedFolder());
        } catch (Exception ex) {
            appendLog("Could not open saved folder: " + ex.getMessage());
        }
    }

    private void applyTheme() {
        palette = AppTheme.apply(rootPane, activeThemeId, darkMode);

        themeModeBtn.setGraphic(icon(darkMode ? Feather.SUN : Feather.MOON, 15, Color.web(palette.text())));
        brandIcon.setIconColor(Color.web(palette.apps()));
        deviceCardIcon.setIconColor(Color.web(palette.info()));
        ipCardIcon.setIconColor(Color.web(palette.apps()));
        portCardIcon.setIconColor(Color.web(palette.power()));

        if (darkModeSwitch != null && darkModeSwitch.isSelected() != darkMode) {
            darkModeSwitch.setSelected(darkMode);
        }
        updateServerStatusVisuals(server.isRunning());
        updateConnectionVisuals(server.getConnectedClientIP(), server.getConnectedClientName());
        refreshTabIcons();
        rebuildPresetCards();
        renderInterfacesList();
    }

    private void toggleDarkMode() {
        darkMode = !darkMode;
        ConfigManager.setDarkMode(darkMode);
        applyTheme();
    }

    private void switchTab(Button activeBtn) {
        setViewVisible(dashboardView, activeBtn == tabDashboardBtn);
        setViewVisible(toolsView, activeBtn == tabToolsBtn);
        setViewVisible(settingsView, activeBtn == tabSettingsBtn);

        for (Button btn : List.of(tabDashboardBtn, tabToolsBtn, tabSettingsBtn)) {
            btn.getStyleClass().remove("tab-pill-active");
        }
        activeBtn.getStyleClass().add("tab-pill-active");
        refreshTabIcons();
    }

    private static void setViewVisible(ScrollPane view, boolean visible) {
        view.setVisible(visible);
        view.setManaged(visible);
    }

    private void refreshTabIcons() {
        if (palette == null) return;
        Color activeColor = Color.web(AppTheme.isLightColor(palette.apps()) ? "#0F1720" : "#FFFFFF");
        Color inactiveColor = Color.web(palette.textSecondary());

        for (Button btn : List.of(tabDashboardBtn, tabToolsBtn, tabSettingsBtn)) {
            if (btn.getGraphic() instanceof FontIcon fi) {
                boolean active = btn.getStyleClass().contains("tab-pill-active");
                fi.setIconColor(active ? activeColor : inactiveColor);
            }
        }
    }

    private void wireServerListeners() {
        server.setLogListener(this::appendLog);
        server.setConnectionListener((ip, name) -> Platform.runLater(() -> updateConnectionVisuals(ip, name)));
        server.setTransferProgressListener((status, pct) -> Platform.runLater(() -> updateTransferProgress(status, pct)));
        server.setServerStateListener(active -> Platform.runLater(() -> updateServerStatusVisuals(active)));
        server.setRemoteKillListener(() -> Platform.runLater(() -> {
            stopBackgroundNetworkMonitor();
            Platform.exit();
            System.exit(0);
        }));
    }

    private void updateTransferProgress(String status, int percent) {
        if (transferProgressBox == null) return;
        if (percent < 0) {
            transferProgressBox.setVisible(false);
            transferProgressBox.setManaged(false);
            transferProgressBar.setProgress(0);
            transferPercentLabel.setText("0%");
            transferStatusLabel.setText("");
            return;
        }
        int clamped = Math.max(0, Math.min(100, percent));
        transferProgressBox.setVisible(true);
        transferProgressBox.setManaged(true);
        transferStatusLabel.setText(status != null ? status : "");
        transferPercentLabel.setText(clamped + "%");
        transferProgressBar.setProgress(clamped / 100.0);
    }

    private void startServerAsync() {
        CompletableFuture.runAsync(() -> {
            pollNetworkInterfaces(false);
            try {
                server.start();
            } catch (Exception e) {
                Platform.runLater(() -> {
                    appendLog("Failed to start server: " + e.getMessage());
                    updateServerStatusVisuals(false);
                });
            }
        });
    }

    private void startBackgroundNetworkMonitor() {
        networkScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "RemotePC-NetworkMonitor");
            t.setDaemon(true);
            return t;
        });
        networkScheduler.scheduleWithFixedDelay(() -> pollNetworkInterfaces(false), 3, 3, TimeUnit.SECONDS);
    }

    private void stopBackgroundNetworkMonitor() {
        if (networkScheduler != null) {
            networkScheduler.shutdownNow();
        }
    }

    private void pollNetworkInterfaces(boolean forceUiRefresh) {
        List<NetworkUtils.InterfaceInfo> latestInterfaces = NetworkUtils.getActiveInterfaces();
        String latestIp = NetworkUtils.getLocalIpAddress();
        boolean ipChanged = latestIp != null && !latestIp.equals(currentIp);
        boolean listChanged = !latestInterfaces.equals(cachedInterfaces);

        if (ipChanged || listChanged || forceUiRefresh) {
            cachedInterfaces = latestInterfaces;
            if (ipChanged) {
                String previous = currentIp;
                currentIp = latestIp;
                Platform.runLater(() -> {
                    ipCardValue.setText(currentIp);
                    if (!"Detecting...".equals(previous)) {
                        appendLog("Network IP changed -> http://" + currentIp + ":" + RemoteServer.PORT);
                    }
                    renderInterfacesList();
                    updateConnectionVisuals(server.getConnectedClientIP(), server.getConnectedClientName());
                });
                refreshPairingQrAsync();
            } else {
                Platform.runLater(() -> {
                    renderInterfacesList();
                    updateConnectionVisuals(server.getConnectedClientIP(), server.getConnectedClientName());
                });
            }
        }
    }

    private void refreshPairingQrAsync() {
        final String ipSnapshot = currentIp;
        final String codeSnapshot = server.getCurrentConnectionCode();
        CompletableFuture.supplyAsync(() -> {
            String json = String.format(
                    Locale.US,
                    "{\"id\":\"%s\",\"ip\":\"%s\",\"port\":%d,\"name\":\"%s\",\"code\":\"%s\"}",
                    ConfigManager.getPcId(),
                    ipSnapshot,
                    RemoteServer.PORT,
                    NetworkUtils.getHostName(),
                    codeSnapshot
            );
            return QrGenerator.generateQrImage(json, 140);
        }).thenAccept(qr -> {
            if (qr != null) {
                Platform.runLater(() -> pairingQrView.setImage(qr));
            }
        });
    }

    private void loadDownloadQrAsync() {
        CompletableFuture.supplyAsync(() -> QrGenerator.generateQrImage(MOBILE_APP_URL, 132))
                .thenAccept(qr -> {
                    if (qr != null) {
                        Platform.runLater(() -> downloadQrView.setImage(qr));
                    }
                });
    }

    private void syncRequireCode(boolean enabled) {
        server.setRequireCode(enabled);
        if (requireCodeDashSwitch.isSelected() != enabled) {
            requireCodeDashSwitch.setSelected(enabled);
        }
        if (requireCodeSettingsSwitch.isSelected() != enabled) {
            requireCodeSettingsSwitch.setSelected(enabled);
        }
    }

    private void updateServerStatusVisuals(boolean active) {
        if (palette == null) return;
        Color c = Color.web(active ? palette.success() : palette.error());
        statusDot.setFill(c);
        statusPillLabel.setText(active ? "Running" : "Stopped");
        statusPillLabel.setTextFill(c);
    }

    private void updateConnectionVisuals(String ip, String phoneName) {
        if (palette == null) return;
        boolean connected = ip != null && server.isClientActivelyConnected();
        connectionBannerDot.setFill(Color.web(connected ? palette.success() : palette.textSecondary()));
        if (ip == null) {
            connectionValueLabel.setText("Waiting for phone...");
        } else {
            String time = LocalTime.now().format(TIME_FMT);
            String label = (phoneName != null && !phoneName.isBlank())
                    ? phoneName + "  (" + ip + ")"
                    : ip;
            connectionValueLabel.setText(label + "  •  " + time);
        }
    }

    private void appendLog(String msg) {
        String time = LocalTime.now().format(TIME_FMT);
        System.out.println("[" + time + "] " + msg);
    }

    private void copyToClipboard(String text, String logNotice) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
        appendLog(logNotice);
    }

    private void confirmExit() {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.initOwner(primaryStage);
        alert.setTitle("Stop Server");
        alert.setHeaderText("Stop Remote PC Server?");
        alert.setContentText("The connected phone will be disconnected.");
        ButtonType cancelBtn = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType stopBtn = new ButtonType("Stop & Exit", ButtonBar.ButtonData.OK_DONE);
        alert.getButtonTypes().setAll(cancelBtn, stopBtn);

        alert.showAndWait().ifPresent(choice -> {
            if (choice == stopBtn) {
                stopBackgroundNetworkMonitor();
                CompletableFuture.runAsync(server::stop);
                Platform.exit();
                System.exit(0);
            }
        });
    }

    private static String formatSpacedCode(String code) {
        return code.replaceAll(".(?=.)", "$0 ");
    }

    private static FontIcon icon(Feather code, int size) {
        FontIcon fi = new FontIcon(code);
        fi.setIconSize(size);
        return fi;
    }

    private static FontIcon icon(Feather code, int size, Color color) {
        FontIcon fi = icon(code, size);
        fi.setIconColor(color);
        return fi;
    }

    public static void main(String[] args) {
        launch(args);
    }
}
