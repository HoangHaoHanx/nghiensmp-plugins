package vn.nghiensmp.phone;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Lightweight zero-dependency embedded HTTP/1.1 + RFC 6455 WebSocket server for Modless WebPhone & WebRTC Signaling.
 * Serves both the Smartphone WebApp (GET /) and bidirectional WebSocket (GET /ws?token=...) on a single port!
 */
public final class PhoneWebServer {

    private static final String WS_MAGIC = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    public static final class WsSession {
        public final UUID playerUuid;
        public final String playerName;
        private final Socket socket;
        private final OutputStream out;
        private volatile boolean open = true;
        public volatile boolean muted = false;
        public volatile boolean deafened = false;

        WsSession(UUID playerUuid, String playerName, Socket socket, OutputStream out) {
            this.playerUuid = playerUuid;
            this.playerName = playerName;
            this.socket = socket;
            this.out = out;
        }

        public boolean isOpen() {
            return open && !socket.isClosed();
        }

        public synchronized void sendText(String text) {
            if (!isOpen()) return;
            try {
                writeFrame(out, 0x01, text.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                closeQuietly();
            }
        }

        public synchronized void sendPong(byte[] payload) {
            if (!isOpen()) return;
            try {
                writeFrame(out, 0x0A, payload == null ? new byte[0] : payload);
            } catch (IOException ignored) {
                closeQuietly();
            }
        }

        public void closeQuietly() {
            open = false;
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    public record TokenIdentity(UUID uuid, String name) {}

    private final String bindHost;
    private final int port;
    private final byte[] webAppHtmlBytes;
    private final Logger logger;
    private final Function<String, TokenIdentity> tokenAuthenticator;
    private final Consumer<WsSession> onConnect;
    private final BiConsumer<WsSession, Map<String, Object>> onMessage;
    private final Consumer<WsSession> onDisconnect;

    private final Map<UUID, WsSession> activeSessions = new ConcurrentHashMap<>();
    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService workerPool;

    public PhoneWebServer(
            String bindHost,
            int port,
            byte[] webAppHtmlBytes,
            Logger logger,
            Function<String, TokenIdentity> tokenAuthenticator,
            Consumer<WsSession> onConnect,
            BiConsumer<WsSession, Map<String, Object>> onMessage,
            Consumer<WsSession> onDisconnect) {
        this.bindHost = bindHost;
        this.port = port;
        this.webAppHtmlBytes = webAppHtmlBytes;
        this.logger = logger;
        this.tokenAuthenticator = tokenAuthenticator;
        this.onConnect = onConnect;
        this.onMessage = onMessage;
        this.onDisconnect = onDisconnect;
    }

    public void start() throws IOException {
        if (running) return;
        InetAddress addr = (bindHost == null || bindHost.isBlank() || bindHost.equals("0.0.0.0"))
                ? InetAddress.getByName("0.0.0.0")
                : InetAddress.getByName(bindHost);
        serverSocket = new ServerSocket(port, 64, addr);
        running = true;
        workerPool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "NghienPhone-WebWorker");
            t.setDaemon(true);
            return t;
        });
        acceptThread = new Thread(this::acceptLoop, "NghienPhone-WebAccept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public void stop() {
        running = false;
        for (WsSession s : activeSessions.values()) {
            s.closeQuietly();
        }
        activeSessions.clear();
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (IOException ignored) {}
        }
        if (workerPool != null) {
            workerPool.shutdownNow();
        }
    }

    public int getBoundPort() {
        return serverSocket != null ? serverSocket.getLocalPort() : port;
    }

    public boolean isRunning() {
        return running && serverSocket != null && !serverSocket.isClosed();
    }

    public boolean isConnected(UUID uuid) {
        WsSession s = activeSessions.get(uuid);
        return s != null && s.isOpen();
    }

    public WsSession getSession(UUID uuid) {
        return activeSessions.get(uuid);
    }

    public Set<UUID> getConnectedUuids() {
        return Collections.unmodifiableSet(activeSessions.keySet());
    }

    public void sendTo(UUID uuid, Map<String, Object> payload) {
        WsSession s = activeSessions.get(uuid);
        if (s != null && s.isOpen()) {
            s.sendText(JsonUtil.toJson(payload));
        }
    }

    public void broadcastAll(Map<String, Object> payload) {
        String raw = JsonUtil.toJson(payload);
        for (WsSession s : activeSessions.values()) {
            if (s.isOpen()) s.sendText(raw);
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                client.setTcpNoDelay(true);
                workerPool.execute(() -> handleConnection(client));
            } catch (IOException e) {
                if (running) {
                    logger.warning("WebServer accept error: " + e.getMessage());
                }
            }
        }
    }

    private void handleConnection(Socket socket) {
        try {
            socket.setSoTimeout(15000);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();

            String requestLine = readAsciiLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                socket.close();
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                socket.close();
                return;
            }
            String rawTarget = parts[1];
            String path = rawTarget;
            String query = "";
            int qIdx = rawTarget.indexOf('?');
            if (qIdx >= 0) {
                path = rawTarget.substring(0, qIdx);
                query = rawTarget.substring(qIdx + 1);
            }

            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readAsciiLine(in)) != null && !line.isEmpty()) {
                int col = line.indexOf(':');
                if (col > 0) {
                    headers.put(line.substring(0, col).trim().toLowerCase(), line.substring(col + 1).trim());
                }
            }

            String upgrade = headers.getOrDefault("upgrade", "");
            if (path.equals("/ws") && upgrade.equalsIgnoreCase("websocket")) {
                handleWebSocketUpgrade(socket, in, out, headers, parseQuery(query));
                return;
            }

            if (path.equals("/health")) {
                byte[] body = ("{\"status\":\"ok\",\"connected\":" + activeSessions.size() + "}").getBytes(StandardCharsets.UTF_8);
                writeHttpResponse(out, "200 OK", "application/json; charset=utf-8", body);
                socket.close();
                return;
            }

            if (path.equals("/") || path.equals("/phone") || path.equals("/index.html")) {
                writeHttpResponse(out, "200 OK", "text/html; charset=utf-8", webAppHtmlBytes);
                socket.close();
                return;
            }

            writeHttpResponse(out, "404 Not Found", "text/plain; charset=utf-8", "Not Found".getBytes(StandardCharsets.UTF_8));
            socket.close();
        } catch (Throwable ignored) {
            try { socket.close(); } catch (IOException e2) {}
        }
    }

    private void handleWebSocketUpgrade(
            Socket socket, InputStream in, OutputStream out,
            Map<String, String> headers, Map<String, String> params) throws Exception {
        String wsKey = headers.get("sec-websocket-key");
        String token = params.getOrDefault("token", "");
        TokenIdentity identity = tokenAuthenticator.apply(token);
        if (wsKey == null || wsKey.isEmpty() || identity == null) {
            writeHttpResponse(out, "401 Unauthorized", "text/plain; charset=utf-8",
                    "Invalid or expired WebPhone token. Run /mic in Minecraft to get a fresh link!".getBytes(StandardCharsets.UTF_8));
            socket.close();
            return;
        }

        String accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1").digest((wsKey + WS_MAGIC).getBytes(StandardCharsets.UTF_8)));

        String handshake = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
        out.write(handshake.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        // Infinite read timeout for live WebSocket connection
        socket.setSoTimeout(0);

        WsSession session = new WsSession(identity.uuid(), identity.name(), socket, out);
        WsSession prev = activeSessions.put(identity.uuid(), session);
        if (prev != null && prev != session) {
            prev.closeQuietly();
        }

        try {
            onConnect.accept(session);
            while (running && session.isOpen()) {
                WsFrame frame = readFrame(in);
                if (frame == null) break;
                if (frame.opcode == 0x08) { // CLOSE
                    break;
                } else if (frame.opcode == 0x09) { // PING
                    session.sendPong(frame.payload);
                } else if (frame.opcode == 0x01) { // TEXT
                    String json = new String(frame.payload, StandardCharsets.UTF_8);
                    Map<String, Object> msg = JsonUtil.parseObject(json);
                    if (!msg.isEmpty()) {
                        onMessage.accept(session, msg);
                    }
                }
            }
        } catch (IOException ignored) {
            // Client disconnected normally
        } finally {
            activeSessions.remove(identity.uuid(), session);
            session.closeQuietly();
            onDisconnect.accept(session);
        }
    }

    private record WsFrame(int opcode, byte[] payload) {}

    private static WsFrame readFrame(InputStream in) throws IOException {
        int b1 = in.read();
        if (b1 < 0) return null;
        int b2 = in.read();
        if (b2 < 0) return null;

        int opcode = b1 & 0x0F;
        boolean masked = (b2 & 0x80) != 0;
        long len = b2 & 0x7F;
        if (len == 126) {
            int h = in.read();
            int l = in.read();
            if (h < 0 || l < 0) return null;
            len = ((h & 0xFF) << 8) | (l & 0xFF);
        } else if (len == 127) {
            len = 0;
            for (int i = 0; i < 8; i++) {
                int b = in.read();
                if (b < 0) return null;
                len = (len << 8) | (b & 0xFF);
            }
        }
        // Guard against oversized abusive payloads (max 256 KB per signaling frame)
        if (len < 0 || len > 262144) {
            throw new IOException("WebSocket payload too large: " + len);
        }

        byte[] mask = new byte[4];
        if (masked) {
            readFully(in, mask);
        }
        byte[] data = new byte[(int) len];
        readFully(in, data);
        if (masked) {
            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) (data[i] ^ mask[i & 3]);
            }
        }
        return new WsFrame(opcode, data);
    }

    private static void writeFrame(OutputStream out, int opcode, byte[] payload) throws IOException {
        out.write(0x80 | (opcode & 0x0F));
        int len = payload.length;
        if (len <= 125) {
            out.write(len);
        } else if (len <= 65535) {
            out.write(126);
            out.write((len >>> 8) & 0xFF);
            out.write(len & 0xFF);
        } else {
            out.write(127);
            for (int i = 7; i >= 0; i--) {
                out.write((int) (((long) len >>> (8 * i)) & 0xFF));
            }
        }
        out.write(payload);
        out.flush();
    }

    private static void readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
    }

    private static String readAsciiLine(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
        int prev = -1;
        int cur;
        while ((cur = in.read()) != -1) {
            if (cur == '\n') {
                byte[] bytes = baos.toByteArray();
                int len = bytes.length;
                if (len > 0 && bytes[len - 1] == '\r') len--;
                return new String(bytes, 0, len, StandardCharsets.US_ASCII);
            }
            if (baos.size() < 4096) baos.write(cur);
            prev = cur;
        }
        if (prev == -1 && baos.size() == 0) return null;
        return baos.toString(StandardCharsets.US_ASCII);
    }

    private static void writeHttpResponse(OutputStream out, String status, String contentType, byte[] body) throws IOException {
        String header = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static Map<String, String> parseQuery(String q) {
        Map<String, String> map = new LinkedHashMap<>();
        if (q == null || q.isEmpty()) return map;
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }
}
