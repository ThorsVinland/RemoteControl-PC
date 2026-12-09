package com.remotepc.server;

import com.remotepc.config.ConfigManager;
import com.remotepc.network.NetworkUtils;
import com.remotepc.util.TransferableImage;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import javax.swing.Icon;
import javax.swing.filechooser.FileSystemView;
import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RemoteServer {

    public static final int PORT = 5000;
    private static final int CONNECTED_TIMEOUT_MS = 15_000;
    private static final byte[] SPEEDTEST_PAYLOAD = new byte[65_536];
    private static final Dimension CACHED_SCREEN_SIZE = Toolkit.getDefaultToolkit().getScreenSize();

    static {
        Arrays.fill(SPEEDTEST_PAYLOAD, (byte) 'A');
        ImageIO.setUseCache(false);
    }

    private final Queue<String> pendingCommands = new ConcurrentLinkedQueue<>();
    private final Object pollMonitor = new Object();
    private volatile long activePollEpoch = 0;
    private final SecureRandom random = new SecureRandom();
    private final ThreadLocal<Robot> threadLocalRobot = ThreadLocal.withInitial(() -> {
        try {
            return new Robot();
        } catch (AWTException e) {
            throw new RuntimeException(e);
        }
    });

    private HttpServer server;
    private ExecutorService executor;
    private volatile boolean running = false;
    private volatile boolean isPlaying = false;
    private volatile boolean requireCode = ConfigManager.isRequireCode();
    private volatile String currentConnectionCode = generateSixDigitCode();
    private volatile String connectedClientIP = null;
    private volatile String connectedClientName = null;
    private volatile long lastActivityTime = 0;
    private volatile long lastUiConnectionNotifyTime = 0;

    private volatile File pendingOutgoingFile = null;
    private volatile String pendingOutgoingFileId = null;

    private Consumer<String> logListener = msg -> {};
    private BiConsumer<String, String> connectionListener = (ip, name) -> {};
    private BiConsumer<String, Integer> transferProgressListener = (status, pct) -> {};
    private Consumer<Boolean> serverStateListener = active -> {};
    private Runnable remoteKillListener = () -> {};

    public void setLogListener(Consumer<String> logListener) {
        this.logListener = logListener;
    }

    public void setConnectionListener(BiConsumer<String, String> connectionListener) {
        this.connectionListener = connectionListener;
    }

    public void setTransferProgressListener(BiConsumer<String, Integer> transferProgressListener) {
        this.transferProgressListener = transferProgressListener;
    }

    public void setServerStateListener(Consumer<Boolean> serverStateListener) {
        this.serverStateListener = serverStateListener;
    }

    public void setRemoteKillListener(Runnable remoteKillListener) {
        this.remoteKillListener = remoteKillListener;
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isRequireCode() {
        return requireCode;
    }

    public void setRequireCode(boolean requireCode) {
        this.requireCode = requireCode;
        ConfigManager.setRequireCode(requireCode);
    }

    public String getCurrentConnectionCode() {
        return currentConnectionCode;
    }

    public String regeneratePairingCode() {
        this.currentConnectionCode = generateSixDigitCode();
        log("Pairing code refreshed: " + currentConnectionCode);
        return currentConnectionCode;
    }

    public String getConnectedClientIP() {
        return connectedClientIP;
    }

    public String getConnectedClientName() {
        return connectedClientName;
    }

    public boolean isClientActivelyConnected() {
        return connectedClientIP != null && (System.currentTimeMillis() - lastActivityTime < CONNECTED_TIMEOUT_MS);
    }

    public File getReceivedFolder() {
        File dir = new File(ConfigManager.getReceivedFolderPath());
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private void offerCommand(String cmd) {
        if (cmd == null) return;
        pendingCommands.offer(cmd);
        synchronized (pollMonitor) {
            pollMonitor.notifyAll();
        }
    }

    public void queueSendTextToPhone(String text) {
        if (text == null || text.isEmpty()) return;
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        offerCommand("PULL_TEXT_FROM_PC");
        log("Queued text push to phone (" + text.length() + " chars)");
    }

    public void queueRequestTextFromPhone() {
        offerCommand("PUSH_TEXT_TO_PC");
        log("Requested text from phone clipboard.");
    }

    public void queueSendFileToPhone(File file) {
        if (file == null || !file.exists() || !file.isFile()) return;
        pendingOutgoingFile = file;
        pendingOutgoingFileId = String.valueOf(System.currentTimeMillis());
        offerCommand("PULL_FILE_FROM_PC");
        transferProgressListener.accept("Waiting for phone to download " + file.getName() + "...", 0);
        log("File queued for phone: " + file.getName());
    }

    public void queueClipboardPullFromPhone() {
        offerCommand("PUSH_TO_PC");
        log("Queued clipboard pull request from phone.");
    }

    public void queueClipboardPushToPhone() {
        offerCommand("PULL_FROM_PC");
        log("Queued clipboard push to phone.");
    }

    private String generateSixDigitCode() {
        return String.format(Locale.US, "%06d", random.nextInt(1_000_000));
    }

    public synchronized void start() throws IOException {
        if (running) return;
        server = HttpServer.create(new InetSocketAddress(PORT), 0);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);

        registerRoutes();
        server.start();
        running = true;
        serverStateListener.accept(true);

        String ip = NetworkUtils.getLocalIpAddress();
        log("Server started on http://" + ip + ":" + PORT);
        List<String> allIps = NetworkUtils.getAllLocalIpAddresses();
        if (allIps.size() > 1) {
            log("Active local IPs: " + String.join(", ", allIps));
        }
        log("Waiting for phone connection...");
    }

    public synchronized void stop() {
        if (!running && server == null) return;
        running = false;
        synchronized (pollMonitor) {
            pollMonitor.notifyAll();
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        connectedClientIP = null;
        connectedClientName = null;
        serverStateListener.accept(false);
        connectionListener.accept(null, null);
        log("Server stopped.");
    }

    private void registerRoutes() {
        server.createContext("/ping", this::handlePing);
        server.createContext("/connect", this::handleConnect);
        server.createContext("/command", this::handleCommandRoute);
        server.createContext("/disconnect", this::handleDisconnect);
        server.createContext("/killserver", this::handleKillServer);
        server.createContext("/screenshot", this::handleScreenshot);
        server.createContext("/stream", this::handleStream);
        server.createContext("/movemouse", this::handleMoveMouse);
        server.createContext("/clickmouse", this::handleClickMouse);
        server.createContext("/doubleclick", this::handleDoubleClick);
        server.createContext("/scroll", this::handleScroll);
        server.createContext("/typetext", this::handleTypeText);
        server.createContext("/presskey", this::handlePressKey);
        server.createContext("/shortcut", this::handleShortcut);
        server.createContext("/mouse", this::handleMouse);
        server.createContext("/keyboard", this::handleKeyboard);
        server.createContext("/screensize", this::handleScreenSize);
        server.createContext("/macaddress", this::handleMacAddress);
        server.createContext("/listapps", this::handleListApps);
        server.createContext("/playbackstate", this::handlePlaybackState);
        server.createContext("/clipboard/get", this::handleClipboardGet);
        server.createContext("/clipboard/set", this::handleClipboardSet);
        server.createContext("/clipboard/get-image", this::handleClipboardGetImage);
        server.createContext("/clipboard/set-image", this::handleClipboardSetImage);
        server.createContext("/file/upload", this::handleFileUpload);
        server.createContext("/file/pending", this::handleFilePending);
        server.createContext("/file/download", this::handleFileDownload);
        server.createContext("/poll", this::handlePoll);
        server.createContext("/speedtest", this::handleSpeedTest);
    }

    private boolean isBusyFor(String clientIP) {
        return connectedClientIP != null
                && !connectedClientIP.equals(clientIP)
                && (System.currentTimeMillis() - lastActivityTime < CONNECTED_TIMEOUT_MS);
    }

    private void updateConnection(String clientIP) {
        updateConnection(clientIP, null);
    }

    private void updateConnection(String clientIP, String phoneName) {
        if (clientIP != null) {
            long now = System.currentTimeMillis();
            boolean ipChanged = !clientIP.equals(connectedClientIP);
            boolean nameUpdated = phoneName != null && !phoneName.isBlank() && !phoneName.trim().equals(connectedClientName);
            if (ipChanged) {
                connectedClientName = (phoneName != null && !phoneName.isBlank()) ? phoneName.trim() : null;
            } else if (phoneName != null && !phoneName.isBlank()) {
                connectedClientName = phoneName.trim();
            }
            connectedClientIP = clientIP;
            lastActivityTime = now;
            if (ipChanged || nameUpdated || (now - lastUiConnectionNotifyTime >= 2000)) {
                lastUiConnectionNotifyTime = now;
                connectionListener.accept(clientIP, connectedClientName);
            }
        }
    }

    private void handlePing(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        String clientIP = getClientIp(exchange);
        String status = isBusyFor(clientIP) ? "BUSY" : "AVAILABLE";
        String payload = "PONG:" + NetworkUtils.getHostName() + ":" + ConfigManager.getPcId() + ":" + status + ":" + requireCode;
        sendResponse(exchange, 200, payload);
    }

    private void handleConnect(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String phoneId = extractField(body, "phoneId");
            String phoneName = extractField(body, "phoneName");
            String code = extractField(body, "code");
            String clientIP = getClientIp(exchange);

            if (phoneId == null || phoneId.isEmpty()) {
                sendResponse(exchange, 400, "Missing phoneId");
                return;
            }
            if (isBusyFor(clientIP)) {
                sendResponse(exchange, 403, "Connected to another device");
                return;
            }

            boolean authorized = !requireCode || (code != null && normalizeDigits(code).equals(currentConnectionCode));
            if (authorized) {
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                sendResponse(exchange, 200, "{\"status\":\"success\",\"pcId\":\"" + ConfigManager.getPcId() + "\"}");
                log("Connected with phone " + (phoneName != null ? phoneName : phoneId) + " (" + clientIP + ")");
                updateConnection(clientIP, phoneName);
            } else {
                sendResponse(exchange, 401, "Unauthorized");
                log("Rejected connection from " + clientIP + " (invalid pairing code)");
            }
        } catch (Exception e) {
            sendResponse(exchange, 500, "Error: " + e.getMessage());
        }
    }

    private void handleCommandRoute(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        String body = readBody(exchange);
        String command = extractField(body, "command");
        boolean isCtrlActive = "true".equalsIgnoreCase(extractField(body, "isCtrlActive"));
        String clientIP = getClientIp(exchange);

        if (command == null || command.isEmpty()) {
            sendResponse(exchange, 400, "Missing command");
            return;
        }
        updateConnection(clientIP);
        String result = executeCommand(command.toLowerCase(Locale.ROOT), isCtrlActive);
        log("[" + clientIP + "] -> " + command + " | " + result);
        sendResponse(exchange, 200, result);
    }

    private void handleDisconnect(HttpExchange exchange) throws IOException {
        addCorsHeaders(exchange);
        String clientIP = getClientIp(exchange);
        if (clientIP.equals(connectedClientIP)) {
            connectedClientIP = null;
            connectedClientName = null;
            connectionListener.accept(null, null);
        }
        sendResponse(exchange, 200, "Disconnected successfully.");
        log("[" + clientIP + "] disconnected.");
    }

    private void handleKillServer(HttpExchange exchange) throws IOException {
        addCorsHeaders(exchange);
        String clientIP = getClientIp(exchange);
        sendResponse(exchange, 200, "Server is shutting down...");
        log("Kill command received from " + clientIP);
        new Thread(() -> {
            try {
                Thread.sleep(400);
            } catch (InterruptedException ignored) {}
            stop();
            remoteKillListener.run();
        }).start();
    }

    private void handleScreenshot(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        try {
            Robot robot = threadLocalRobot.get();
            Rectangle screenRect = new Rectangle(CACHED_SCREEN_SIZE);
            BufferedImage screenshot = robot.createScreenCapture(screenRect);
            Graphics2D g2d = screenshot.createGraphics();
            drawCursorOnGraphics(g2d, 1.0f, 1.0f, 15);
            g2d.dispose();

            float quality = parseQuality(exchange.getRequestURI().getQuery(), 0.5f);
            byte[] imageBytes = encodeJpeg(screenshot, quality);

            exchange.getResponseHeaders().set("Content-Type", "image/jpeg");
            exchange.getResponseHeaders().set("Cache-Control", "no-cache");
            exchange.sendResponseHeaders(200, imageBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(imageBytes);
            }
        } catch (Exception e) {
            log("Screenshot error: " + e.getMessage());
            sendResponse(exchange, 500, "Screenshot error: " + e.getMessage());
        }
    }

    private void handleStream(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            addCorsHeaders(exchange);
            sendResponse(exchange, 405, "Method Not Allowed");
            return;
        }

        String boundary = "frame";
        exchange.getResponseHeaders().add("Content-Type", "multipart/x-mixed-replace; boundary=" + boundary);
        exchange.getResponseHeaders().add("Cache-Control", "no-cache");
        exchange.getResponseHeaders().add("Connection", "keep-alive");
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, 0);

        float quality = parseQuality(exchange.getRequestURI().getQuery(), 0.4f);
        final int streamWidth = 1280;
        final int streamHeight = 720;

        try (OutputStream os = exchange.getResponseBody()) {
            Robot streamRobot = threadLocalRobot.get();
            Rectangle screenRect = new Rectangle(CACHED_SCREEN_SIZE);
            float scaleX = (float) streamWidth / screenRect.width;
            float scaleY = (float) streamHeight / screenRect.height;
            String clientIP = getClientIp(exchange);
            log("Screen stream started for " + clientIP);

            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);

            BufferedImage resized = new BufferedImage(streamWidth, streamHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D g2d = resized.createGraphics();
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            ByteArrayOutputStream baos = new ByteArrayOutputStream(65536);
            byte[] suffixBytes = "\r\n".getBytes(StandardCharsets.US_ASCII);

            try {
                while (running) {
                    long frameStart = System.currentTimeMillis();
                    BufferedImage fullScreen = streamRobot.createScreenCapture(screenRect);
                    g2d.drawImage(fullScreen, 0, 0, streamWidth, streamHeight, null);
                    drawCursorOnGraphics(g2d, scaleX, scaleY, 12);

                    baos.reset();
                    try (MemoryCacheImageOutputStream mcios = new MemoryCacheImageOutputStream(baos)) {
                        writer.setOutput(mcios);
                        writer.write(null, new IIOImage(resized, null, null), param);
                    }
                    writer.reset();

                    byte[] jpegBytes = baos.toByteArray();
                    String header = "--" + boundary + "\r\n"
                            + "Content-Type: image/jpeg\r\n"
                            + "Content-Length: " + jpegBytes.length + "\r\n\r\n";
                    os.write(header.getBytes(StandardCharsets.US_ASCII));
                    os.write(jpegBytes);
                    os.write(suffixBytes);
                    os.flush();

                    long elapsed = System.currentTimeMillis() - frameStart;
                    if (elapsed < 50) {
                        Thread.sleep(50 - elapsed);
                    }
                }
            } finally {
                g2d.dispose();
                writer.dispose();
                log("Screen stream ended for " + clientIP);
            }
        } catch (Exception ignored) {
            // Client closed stream
        }
    }

    private void handleMoveMouse(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String clientIP = getClientIp(exchange);
            String xValue = extractField(body, "x");
            String yValue = extractField(body, "y");
            if (xValue == null || yValue == null) {
                sendResponse(exchange, 400, "Missing x or y");
                return;
            }
            double x = Double.parseDouble(xValue);
            double y = Double.parseDouble(yValue);
            int mouseX = (x <= 1.0 && y <= 1.0) ? (int) Math.round(x * CACHED_SCREEN_SIZE.width) : (int) Math.round(x);
            int mouseY = (x <= 1.0 && y <= 1.0) ? (int) Math.round(y * CACHED_SCREEN_SIZE.height) : (int) Math.round(y);
            threadLocalRobot.get().mouseMove(mouseX, mouseY);
            sendResponse(exchange, 200, "Mouse moved.");
            updateConnection(clientIP);
        } catch (Exception e) {
            sendResponse(exchange, 500, "Move mouse error: " + e.getMessage());
        }
    }

    private void handleClickMouse(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String clientIP = getClientIp(exchange);
            int mask = resolveMouseButtonMask(extractField(body, "button"));
            Robot robot = threadLocalRobot.get();
            robot.mousePress(mask);
            robot.mouseRelease(mask);
            sendResponse(exchange, 200, "Mouse clicked.");
            updateConnection(clientIP);
        } catch (Exception e) {
            sendResponse(exchange, 500, "Click mouse error: " + e.getMessage());
        }
    }

    private void handleDoubleClick(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String clientIP = getClientIp(exchange);
            int mask = resolveMouseButtonMask(extractField(body, "button"));
            Robot robot = threadLocalRobot.get();
            robot.mousePress(mask);
            robot.mouseRelease(mask);
            Thread.sleep(50);
            robot.mousePress(mask);
            robot.mouseRelease(mask);
            sendResponse(exchange, 200, "Double clicked.");
            updateConnection(clientIP);
        } catch (Exception e) {
            sendResponse(exchange, 500, "Double click error: " + e.getMessage());
        }
    }

    private void handleScroll(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String clientIP = getClientIp(exchange);
            String amountValue = extractField(body, "amount");
            if (amountValue == null) {
                sendResponse(exchange, 400, "Missing amount");
                return;
            }
            threadLocalRobot.get().mouseWheel((int) Math.round(Double.parseDouble(amountValue)));
            sendResponse(exchange, 200, "Scrolled.");
            updateConnection(clientIP);
        } catch (Exception e) {
            sendResponse(exchange, 500, "Scroll error: " + e.getMessage());
        }
    }

    private void handleTypeText(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String clientIP = getClientIp(exchange);
            String text = extractField(body, "text");
            if (text == null) {
                sendResponse(exchange, 400, "Missing text");
                return;
            }
            Robot robot = threadLocalRobot.get();
            for (char c : text.toCharArray()) {
                int keyCode = KeyEvent.getExtendedKeyCodeForChar(c);
                if (keyCode == KeyEvent.VK_UNDEFINED) continue;
                robot.keyPress(keyCode);
                robot.keyRelease(keyCode);
            }
            sendResponse(exchange, 200, "Typed text.");
            updateConnection(clientIP);
        } catch (Exception e) {
            sendResponse(exchange, 500, "Type text error: " + e.getMessage());
        }
    }

    private void handlePressKey(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String clientIP = getClientIp(exchange);
            String key = extractField(body, "key");
            boolean isCtrlActive = "true".equalsIgnoreCase(extractField(body, "isCtrlActive"));
            int keyCode = getKeyCode(key);
            if (keyCode == -1) {
                sendResponse(exchange, 400, "Unknown key: " + key);
                return;
            }
            pressKeyWithOptionalCtrl(keyCode, isCtrlActive);
            sendResponse(exchange, 200, "Key pressed: " + key);
            updateConnection(clientIP);
        } catch (Exception e) {
            sendResponse(exchange, 500, "Press key error: " + e.getMessage());
        }
    }

    private void handleShortcut(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String clientIP = getClientIp(exchange);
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
            List<Integer> keyCodes = new ArrayList<>();
            Matcher keyMatcher = Pattern.compile("\"([^\"]*)\"").matcher(keysArrayStr);
            while (keyMatcher.find()) {
                String clean = keyMatcher.group(1).trim();
                if (!clean.isEmpty()) {
                    int code = getKeyCode(clean);
                    if (code != -1) keyCodes.add(code);
                }
            }
            Robot robot = threadLocalRobot.get();
            for (int code : keyCodes) robot.keyPress(code);
            for (int i = keyCodes.size() - 1; i >= 0; i--) robot.keyRelease(keyCodes.get(i));

            sendResponse(exchange, 200, "Shortcut executed.");
            updateConnection(clientIP);
        } catch (Exception e) {
            sendResponse(exchange, 500, "Shortcut error: " + e.getMessage());
        }
    }

    private void handleMouse(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String action = extractField(body, "action");
            Robot robot = threadLocalRobot.get();

            switch (action != null ? action : "") {
                case "move" -> {
                    double px = Double.parseDouble(Objects.requireNonNull(extractField(body, "x")));
                    double py = Double.parseDouble(Objects.requireNonNull(extractField(body, "y")));
                    robot.mouseMove((int) (px * CACHED_SCREEN_SIZE.width), (int) (py * CACHED_SCREEN_SIZE.height));
                    sendResponse(exchange, 200, "Mouse moved.");
                }
                case "click" -> {
                    int mask = resolveMouseButtonMask(extractField(body, "button"));
                    robot.mousePress(mask);
                    robot.mouseRelease(mask);
                    sendResponse(exchange, 200, "Mouse clicked.");
                }
                case "doubleclick" -> {
                    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
                    robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
                    Thread.sleep(50);
                    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
                    robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
                    sendResponse(exchange, 200, "Double clicked.");
                }
                case "scroll" -> {
                    String dir = extractField(body, "direction");
                    robot.mouseWheel("down".equals(dir) ? 3 : -3);
                    sendResponse(exchange, 200, "Scrolled " + dir);
                }
                default -> sendResponse(exchange, 400, "Unknown action: " + action);
            }
        } catch (Exception e) {
            sendResponse(exchange, 500, "Mouse error: " + e.getMessage());
        }
    }

    private void handleKeyboard(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String action = extractField(body, "action");
            Robot robot = threadLocalRobot.get();

            switch (action != null ? action : "") {
                case "type" -> {
                    String text = extractField(body, "text");
                    if (text != null) {
                        for (char c : text.toCharArray()) {
                            robot.keyPress(c);
                            robot.keyRelease(c);
                        }
                    }
                    sendResponse(exchange, 200, "Typed: " + text);
                }
                case "key" -> {
                    String key = extractField(body, "key");
                    int keyCode = getKeyCode(key);
                    if (keyCode != -1) {
                        robot.keyPress(keyCode);
                        robot.keyRelease(keyCode);
                        sendResponse(exchange, 200, "Key pressed: " + key);
                    } else {
                        sendResponse(exchange, 400, "Unknown key: " + key);
                    }
                }
                default -> sendResponse(exchange, 400, "Unknown action: " + action);
            }
        } catch (Exception e) {
            sendResponse(exchange, 500, "Keyboard error: " + e.getMessage());
        }
    }

    private void handleScreenSize(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        Dimension size = Toolkit.getDefaultToolkit().getScreenSize();
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        sendResponse(exchange, 200, "{\"width\":" + size.width + ",\"height\":" + size.height + "}");
    }

    private void handleMacAddress(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        try {
            String ip = NetworkUtils.getLocalIpAddress();
            InetAddress addr = InetAddress.getByName(ip);
            NetworkInterface ni = NetworkInterface.getByInetAddress(addr);
            if (ni == null) ni = NetworkInterface.getByInetAddress(InetAddress.getLocalHost());
            byte[] mac = ni != null ? ni.getHardwareAddress() : null;
            if (mac == null) {
                sendResponse(exchange, 404, "MAC unavailable");
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < mac.length; i++) {
                sb.append(String.format("%02X", mac[i]));
                if (i < mac.length - 1) sb.append(":");
            }
            sendResponse(exchange, 200, sb.toString());
        } catch (Exception e) {
            sendResponse(exchange, 500, "Error: " + e.getMessage());
        }
    }

    private void handleListApps(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        record AppSpec(String id, String name, String path) {}
        AppSpec[] appsToCheck = {
            new AppSpec("chrome", "Google Chrome", "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe"),
            new AppSpec("chrome_x86", "Google Chrome", "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe"),
            new AppSpec("msedge", "Microsoft Edge", "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe"),
            new AppSpec("notepad", "Notepad", "C:\\Windows\\System32\\notepad.exe"),
            new AppSpec("notepadpp", "Notepad++", "C:\\Program Files\\Notepad++\\notepad++.exe"),
            new AppSpec("calculator", "Calculator", "C:\\Windows\\System32\\calc.exe"),
            new AppSpec("explorer", "File Explorer", "C:\\Windows\\explorer.exe"),
            new AppSpec("vlc", "VLC Media Player", "C:\\Program Files\\VideoLAN\\VLC\\vlc.exe"),
            new AppSpec("cmd", "Command Prompt", "C:\\Windows\\System32\\cmd.exe")
        };

        StringBuilder jsonBuilder = new StringBuilder("[");
        Set<String> addedNames = new HashSet<>();
        boolean first = true;

        for (AppSpec app : appsToCheck) {
            if (addedNames.contains(app.name())) continue;
            File file = new File(app.path());
            if (!file.exists()) continue;

            String iconBase64 = extractIconBase64(file);
            if (!first) jsonBuilder.append(",");
            first = false;
            jsonBuilder.append("{\"id\":\"").append(app.id())
                    .append("\",\"name\":\"").append(app.name())
                    .append("\",\"iconUrl\":")
                    .append(iconBase64 != null ? "\"" + iconBase64 + "\"" : "null")
                    .append("}");
            addedNames.add(app.name());
        }
        jsonBuilder.append("]");
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        sendResponse(exchange, 200, jsonBuilder.toString());
        updateConnection(getClientIp(exchange));
    }

    private void handlePlaybackState(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        sendResponse(exchange, 200, isPlaying ? "playing" : "paused");
    }

    private void handleClipboardGet(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        try {
            String clipboardText = "";
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                clipboardText = (String) clipboard.getData(DataFlavor.stringFlavor);
            }
            sendResponse(exchange, 200, clipboardText);
        } catch (Exception e) {
            sendResponse(exchange, 500, "Clipboard error: " + e.getMessage());
        }
    }

    private void handleClipboardSet(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String text = body;
            if (body.trim().startsWith("{") && body.contains("\"text\"")) {
                String extracted = extractField(body, "text");
                if (extracted != null) text = extracted;
            }
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
            sendResponse(exchange, 200, "Clipboard updated");
            log("Clipboard text received from phone (" + text.length() + " chars)");
        } catch (Exception e) {
            sendResponse(exchange, 500, "Clipboard set error: " + e.getMessage());
        }
    }

    private void handleClipboardGetImage(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        try {
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            if (clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
                Image img = (Image) clipboard.getData(DataFlavor.imageFlavor);
                BufferedImage bufferedImage = new BufferedImage(img.getWidth(null), img.getHeight(null), BufferedImage.TYPE_INT_ARGB);
                Graphics2D g2d = bufferedImage.createGraphics();
                g2d.drawImage(img, 0, 0, null);
                g2d.dispose();

                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write(bufferedImage, "png", baos);
                String base64 = Base64.getEncoder().encodeToString(baos.toByteArray());
                sendResponse(exchange, 200, "{\"image\":\"" + base64 + "\"}");
                log("Clipboard image sent (" + baos.size() / 1024 + " KB)");
            } else {
                sendResponse(exchange, 200, "{\"image\":null}");
            }
        } catch (Exception e) {
            sendResponse(exchange, 200, "{\"image\":null}");
        }
    }

    private void handleClipboardSetImage(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        try {
            String body = readBody(exchange);
            String base64Image = body.trim().startsWith("{") ? extractField(body, "image") : body;
            if (base64Image == null || base64Image.trim().isEmpty()) {
                sendResponse(exchange, 400, "Missing image data");
                return;
            }
            String cleaned = base64Image.trim();
            if (cleaned.startsWith("data:") && cleaned.contains(",")) {
                cleaned = cleaned.substring(cleaned.indexOf(',') + 1);
            }
            byte[] imageBytes = Base64.getMimeDecoder().decode(cleaned);
            BufferedImage original = ImageIO.read(new ByteArrayInputStream(imageBytes));
            if (original == null) {
                sendResponse(exchange, 400, "Invalid image data format");
                return;
            }
            BufferedImage rgbImage = new BufferedImage(original.getWidth(), original.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g2d = rgbImage.createGraphics();
            g2d.setColor(Color.WHITE);
            g2d.fillRect(0, 0, rgbImage.getWidth(), rgbImage.getHeight());
            g2d.drawImage(original, 0, 0, null);
            g2d.dispose();

            TransferableImage transferable = new TransferableImage(rgbImage);
            IllegalStateException lastClipboardErr = null;
            for (int attempt = 0; attempt < 4; attempt++) {
                try {
                    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(transferable, null);
                    lastClipboardErr = null;
                    break;
                } catch (IllegalStateException ex) {
                    lastClipboardErr = ex;
                    try {
                        Thread.sleep(45);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            if (lastClipboardErr != null) {
                throw lastClipboardErr;
            }
            sendResponse(exchange, 200, "Clipboard image updated");
            log("Clipboard image received -> copied to PC clipboard (" + imageBytes.length / 1024 + " KB)");
        } catch (Exception e) {
            sendResponse(exchange, 500, "Clipboard set-image error: " + e.getMessage());
        }
    }

    private void handleFileUpload(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "POST")) return;
        String rawName = exchange.getRequestHeaders().getFirst("X-File-Name");
        String fileName = "received_file";
        if (rawName != null && !rawName.isBlank()) {
            try {
                fileName = URLDecoder.decode(rawName, StandardCharsets.UTF_8);
            } catch (Exception ignored) {
                fileName = rawName;
            }
        }
        fileName = new File(fileName).getName().replaceAll("[\\\\/:*?\"<>|]", "_");
        if (fileName.isBlank()) fileName = "received_file";

        long totalSize = -1;
        String sizeHeader = exchange.getRequestHeaders().getFirst("X-File-Size");
        if (sizeHeader == null) sizeHeader = exchange.getRequestHeaders().getFirst("Content-Length");
        if (sizeHeader != null) {
            try { totalSize = Long.parseLong(sizeHeader.trim()); } catch (Exception ignored) {}
        }

        File outDir = getReceivedFolder();
        File outFile = new File(outDir, fileName);
        if (outFile.exists()) {
            int dot = fileName.lastIndexOf('.');
            String base = dot > 0 ? fileName.substring(0, dot) : fileName;
            String ext = dot > 0 ? fileName.substring(dot) : "";
            outFile = new File(outDir, base + "_" + System.currentTimeMillis() + ext);
        }

        try (InputStream is = exchange.getRequestBody();
             FileOutputStream fos = new FileOutputStream(outFile)) {
            byte[] buffer = new byte[65536];
            long received = 0;
            int read;
            long lastUiUpdate = 0;
            transferProgressListener.accept("Receiving " + outFile.getName() + "...", 0);
            while ((read = is.read(buffer)) != -1) {
                fos.write(buffer, 0, read);
                received += read;
                long now = System.currentTimeMillis();
                if (now - lastUiUpdate > 80) {
                    lastUiUpdate = now;
                    int pct = totalSize > 0 ? (int) Math.min(99, (received * 100L) / totalSize) : 0;
                    transferProgressListener.accept("Receiving " + outFile.getName() + " (" + pct + "%)", pct);
                }
            }
            transferProgressListener.accept("", -1);
            log("Received file: " + outFile.getAbsolutePath());
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            sendResponse(exchange, 200, "{\"status\":\"success\",\"file\":\"" + outFile.getName().replace("\"", "") + "\"}");
        } catch (Exception e) {
            transferProgressListener.accept("", -1);
            log("File upload error: " + e.getMessage());
            sendResponse(exchange, 500, "Upload failed: " + e.getMessage());
        }
    }

    private void handleFilePending(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        File f = pendingOutgoingFile;
        String fid = pendingOutgoingFileId;
        if (f != null && f.exists() && fid != null) {
            String safeName = f.getName().replace("\\", "\\\\").replace("\"", "\\\"");
            sendResponse(exchange, 200, "{\"id\":\"" + fid + "\",\"name\":\"" + safeName + "\",\"size\":" + f.length() + "}");
        } else {
            sendResponse(exchange, 200, "{\"id\":null}");
        }
    }

    private void handleFileDownload(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        File f = pendingOutgoingFile;
        if (f == null || !f.exists()) {
            sendResponse(exchange, 404, "No pending file");
            return;
        }
        long totalSize = f.length();
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        exchange.getResponseHeaders().set("X-File-Name", URLEncoder.encode(f.getName(), StandardCharsets.UTF_8));
        exchange.sendResponseHeaders(200, totalSize);
        try (FileInputStream fis = new FileInputStream(f);
             OutputStream os = exchange.getResponseBody()) {
            byte[] buffer = new byte[65536];
            long sent = 0;
            int read;
            long lastUiUpdate = 0;
            transferProgressListener.accept("Sending " + f.getName() + "...", 0);
            while ((read = fis.read(buffer)) != -1) {
                os.write(buffer, 0, read);
                sent += read;
                long now = System.currentTimeMillis();
                if (now - lastUiUpdate > 80) {
                    lastUiUpdate = now;
                    int pct = totalSize > 0 ? (int) Math.min(99, (sent * 100L) / totalSize) : 0;
                    transferProgressListener.accept("Sending " + f.getName() + " (" + pct + "%)", pct);
                }
            }
            os.flush();
            pendingOutgoingFile = null;
            pendingOutgoingFileId = null;
            transferProgressListener.accept("", -1);
            log("Sent file to phone: " + f.getName());
        } catch (Exception e) {
            transferProgressListener.accept("", -1);
            log("File download error: " + e.getMessage());
        }
    }

    private void handlePoll(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        exchange.getResponseHeaders().set("Cache-Control", "no-store, no-cache");
        String clientIP = getClientIp(exchange);
        if (clientIP.equals(connectedClientIP)) {
            lastActivityTime = System.currentTimeMillis();
        }

        long waitMs = 0;
        String query = exchange.getRequestURI().getQuery();
        if (query != null && query.contains("wait=")) {
            try {
                String w = query.split("wait=")[1].split("&")[0];
                waitMs = Math.max(0, Math.min(20_000, Long.parseLong(w)));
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
                while (running && myEpoch == activePollEpoch) {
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
            sendResponse(exchange, 200, cmd != null ? cmd : "NONE");
        } catch (IOException sendErr) {
            if (cmd != null) {
                offerCommand(cmd);
            }
            throw sendErr;
        }
    }

    private void handleSpeedTest(HttpExchange exchange) throws IOException {
        if (!handleMethod(exchange, "GET")) return;
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        exchange.getResponseHeaders().set("Cache-Control", "no-store, no-cache");
        exchange.sendResponseHeaders(200, SPEEDTEST_PAYLOAD.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(SPEEDTEST_PAYLOAD);
        }
    }

    private String executeCommand(String command, boolean isCtrlActive) {
        try {
            return switch (command) {
                case "poweroff" -> { Runtime.getRuntime().exec(new String[]{"shutdown", "/s", "/t", "0"}); yield "PC is shutting down..."; }
                case "restart" -> { Runtime.getRuntime().exec(new String[]{"shutdown", "/r", "/t", "0"}); yield "PC is restarting..."; }
                case "hibernate" -> { Runtime.getRuntime().exec(new String[]{"shutdown", "/h"}); yield "PC is hibernating..."; }
                case "lock" -> { Runtime.getRuntime().exec(new String[]{"rundll32", "user32.dll,LockWorkStation"}); yield "PC is locked."; }
                case "notepad" -> { Runtime.getRuntime().exec(new String[]{"notepad"}); yield "Notepad opened."; }
                case "notepadpp" -> openNotepadPlusPlus();
                case "calculator" -> { Runtime.getRuntime().exec(new String[]{"calc"}); yield "Calculator opened."; }
                case "chrome" -> { Runtime.getRuntime().exec(new String[]{"cmd", "/c", "start", "chrome"}); yield "Chrome opened."; }
                case "msedge" -> { Runtime.getRuntime().exec(new String[]{"cmd", "/c", "start", "msedge"}); yield "Edge opened."; }
                case "explorer" -> { Runtime.getRuntime().exec(new String[]{"explorer"}); yield "Explorer opened."; }
                case "spotify" -> { Runtime.getRuntime().exec(new String[]{"cmd", "/c", "start", "spotify"}); yield "Spotify opened."; }
                case "volumeup" -> { sendMediaKey("AF"); yield "Volume increased."; }
                case "volumedown" -> { sendMediaKey("AE"); yield "Volume decreased."; }
                case "mute" -> { sendMediaKey("AD"); yield "Volume muted/unmuted."; }
                case "playpause" -> { isPlaying = !isPlaying; sendMediaKey("B3"); yield "Play/Pause toggled."; }
                case "next" -> { sendMediaKey("B0"); yield "Next track."; }
                case "previous" -> { sendMediaKey("B1"); yield "Previous track."; }
                case "arrowup" -> { pressKeyWithOptionalCtrl(KeyEvent.VK_UP, isCtrlActive); yield "Arrow Up pressed."; }
                case "arrowdown" -> { pressKeyWithOptionalCtrl(KeyEvent.VK_DOWN, isCtrlActive); yield "Arrow Down pressed."; }
                case "arrowleft" -> { pressKeyWithOptionalCtrl(KeyEvent.VK_LEFT, isCtrlActive); yield "Arrow Left pressed."; }
                case "arrowright" -> { pressKeyWithOptionalCtrl(KeyEvent.VK_RIGHT, isCtrlActive); yield "Arrow Right pressed."; }
                case "enter" -> { pressKeyWithOptionalCtrl(KeyEvent.VK_ENTER, isCtrlActive); yield "Enter pressed."; }
                case "escape" -> { pressKeyWithOptionalCtrl(KeyEvent.VK_ESCAPE, isCtrlActive); yield "Escape pressed."; }
                case "space" -> { pressKeyWithOptionalCtrl(KeyEvent.VK_SPACE, isCtrlActive); yield "Space pressed."; }
                case "ctrl" -> { pressKeyWithOptionalCtrl(KeyEvent.VK_CONTROL, false); yield "Ctrl pressed."; }
                default -> "Unknown command: " + command;
            };
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    private String openNotepadPlusPlus() {
        for (String path : new String[]{
                "C:\\Program Files\\Notepad++\\notepad++.exe",
                "C:\\Program Files (x86)\\Notepad++\\notepad++.exe"
        }) {
            try {
                Runtime.getRuntime().exec(new String[]{path});
                return "Notepad++ opened.";
            } catch (Exception ignored) {}
        }
        return "Notepad++ not found.";
    }

    private void pressKeyWithOptionalCtrl(int keyCode, boolean ctrlActive) {
        Robot r = threadLocalRobot.get();
        if (ctrlActive) r.keyPress(KeyEvent.VK_CONTROL);
        r.keyPress(keyCode);
        r.keyRelease(keyCode);
        if (ctrlActive) r.keyRelease(KeyEvent.VK_CONTROL);
    }

    private void sendMediaKey(String hexCode) {
        try {
            File vbs = new File(System.getProperty("java.io.tmpdir"), "mediakey_" + hexCode + ".vbs");
            if (!vbs.exists()) {
                String script = "Set WshShell = CreateObject(\"WScript.Shell\")\r\nWshShell.SendKeys(chr(&h" + hexCode + "))";
                Files.writeString(vbs.toPath(), script, StandardCharsets.UTF_8);
            }
            Process p = Runtime.getRuntime().exec(new String[]{"wscript", vbs.getAbsolutePath()});
            p.waitFor();
        } catch (Exception e) {
            log("Media key error: " + e.getMessage());
        }
    }

    private static int resolveMouseButtonMask(String button) {
        if ("right".equalsIgnoreCase(button)) return InputEvent.BUTTON3_DOWN_MASK;
        if ("middle".equalsIgnoreCase(button)) return InputEvent.BUTTON2_DOWN_MASK;
        return InputEvent.BUTTON1_DOWN_MASK;
    }

    private static void drawCursorOnGraphics(Graphics2D g2d, float scaleX, float scaleY, int size) {
        try {
            PointerInfo info = MouseInfo.getPointerInfo();
            if (info == null) return;
            Point p = info.getLocation();
            int mx = Math.round(p.x * scaleX);
            int my = Math.round(p.y * scaleY);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int[] xs = {mx, mx, mx + (int) (size * 0.55f)};
            int[] ys = {my, my + size, my + (int) (size * 0.7f)};
            g2d.setColor(Color.WHITE);
            g2d.fillPolygon(xs, ys, 3);
            g2d.setColor(Color.BLACK);
            g2d.setStroke(new BasicStroke(1f));
            g2d.drawPolygon(xs, ys, 3);
        } catch (Exception ignored) {}
    }

    private static float parseQuality(String query, float defaultQuality) {
        if (query != null && query.contains("quality=")) {
            try {
                return Math.max(0.1f, Math.min(1.0f, Float.parseFloat(query.split("quality=")[1].split("&")[0]) / 100f));
            } catch (Exception ignored) {}
        }
        return defaultQuality;
    }

    private static byte[] encodeJpeg(BufferedImage image, float quality) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(65536);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(quality);
        try (MemoryCacheImageOutputStream mcios = new MemoryCacheImageOutputStream(baos)) {
            writer.setOutput(mcios);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return baos.toByteArray();
    }

    private static String extractIconBase64(File file) {
        try {
            Icon icon = FileSystemView.getFileSystemView().getSystemIcon(file);
            if (icon == null) return null;
            BufferedImage image = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            icon.paintIcon(null, g, 0, 0);
            g.dispose();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            ImageIO.write(image, "png", baos);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(baos.toByteArray());
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean handleMethod(HttpExchange exchange, String expected) throws IOException {
        addCorsHeaders(exchange);
        if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendResponse(exchange, 204, "");
            return false;
        }
        if (!expected.equalsIgnoreCase(exchange.getRequestMethod())) {
            sendResponse(exchange, 405, "Method Not Allowed");
            return false;
        }
        return true;
    }

    private static String getClientIp(HttpExchange exchange) {
        return exchange.getRemoteAddress().getAddress().getHostAddress();
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String extractField(String json, String fieldName) {
        try {
            String regex = "\"" + fieldName + "\"\\s*:\\s*(?:\"([^\"]*)\"|([^\",}]+))";
            Matcher m = Pattern.compile(regex).matcher(json);
            if (m.find()) {
                if (m.group(1) != null) return m.group(1).trim();
                if (m.group(2) != null) return m.group(2).trim();
            }
        } catch (Exception ignored) {}
        return null;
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
        if (key == null || key.isEmpty()) return -1;
        return switch (key.toLowerCase(Locale.ROOT)) {
            case "backspace" -> KeyEvent.VK_BACK_SPACE;
            case "delete", "del" -> KeyEvent.VK_DELETE;
            case "insert", "ins" -> KeyEvent.VK_INSERT;
            case "printscreen", "prtsc" -> KeyEvent.VK_PRINTSCREEN;
            case "capslock", "caps" -> KeyEvent.VK_CAPS_LOCK;
            case "enter" -> KeyEvent.VK_ENTER;
            case "escape", "esc" -> KeyEvent.VK_ESCAPE;
            case "tab" -> KeyEvent.VK_TAB;
            case "space" -> KeyEvent.VK_SPACE;
            case "up" -> KeyEvent.VK_UP;
            case "down" -> KeyEvent.VK_DOWN;
            case "left" -> KeyEvent.VK_LEFT;
            case "right" -> KeyEvent.VK_RIGHT;
            case "home" -> KeyEvent.VK_HOME;
            case "end" -> KeyEvent.VK_END;
            case "pageup", "pgup" -> KeyEvent.VK_PAGE_UP;
            case "pagedown", "pgdn" -> KeyEvent.VK_PAGE_DOWN;
            case "ctrl", "control" -> KeyEvent.VK_CONTROL;
            case "alt" -> KeyEvent.VK_ALT;
            case "shift" -> KeyEvent.VK_SHIFT;
            case "win", "windows" -> KeyEvent.VK_WINDOWS;
            case "`" -> KeyEvent.VK_BACK_QUOTE;
            case "-" -> KeyEvent.VK_MINUS;
            case "=" -> KeyEvent.VK_EQUALS;
            case "[" -> KeyEvent.VK_OPEN_BRACKET;
            case "]" -> KeyEvent.VK_CLOSE_BRACKET;
            case "\\" -> KeyEvent.VK_BACK_SLASH;
            case ";" -> KeyEvent.VK_SEMICOLON;
            case "'" -> KeyEvent.VK_QUOTE;
            case "," -> KeyEvent.VK_COMMA;
            case "." -> KeyEvent.VK_PERIOD;
            case "/" -> KeyEvent.VK_SLASH;
            case "f1" -> KeyEvent.VK_F1;
            case "f2" -> KeyEvent.VK_F2;
            case "f3" -> KeyEvent.VK_F3;
            case "f4" -> KeyEvent.VK_F4;
            case "f5" -> KeyEvent.VK_F5;
            case "f6" -> KeyEvent.VK_F6;
            case "f7" -> KeyEvent.VK_F7;
            case "f8" -> KeyEvent.VK_F8;
            case "f9" -> KeyEvent.VK_F9;
            case "f10" -> KeyEvent.VK_F10;
            case "f11" -> KeyEvent.VK_F11;
            case "f12" -> KeyEvent.VK_F12;
            default -> key.length() == 1 ? KeyEvent.getExtendedKeyCodeForChar(key.toUpperCase(Locale.ROOT).charAt(0)) : -1;
        };
    }

    private static void addCorsHeaders(HttpExchange exchange) {
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type, X-File-Name, X-File-Size");
        if (!exchange.getResponseHeaders().containsKey("Content-Type")) {
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
        }
    }

    private static void sendResponse(HttpExchange exchange, int statusCode, String response) throws IOException {
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0) {
            exchange.sendResponseHeaders(statusCode, -1);
        } else {
            exchange.sendResponseHeaders(statusCode, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        }
    }

    private void log(String message) {
        logListener.accept(message);
    }
}
