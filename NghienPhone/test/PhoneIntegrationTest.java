import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import vn.nghiensmp.phone.HttpsTunnelManager;
import vn.nghiensmp.phone.JsonUtil;
import vn.nghiensmp.phone.PhoneDataStore;
import vn.nghiensmp.phone.PhoneDialogUI;
import vn.nghiensmp.phone.PhoneWebServer;

/**
 * End-to-End Integration Test for NghienPhone v5.0.0:
 *  1) JsonUtil round-trip & UTF-8 escaping
 *  2) PhoneDialogUI client-font safety (font == null, BOLD == FALSE, ITALIC == FALSE)
 *  3) PhoneDataStore digits normalizer & HttpsTunnelManager URL priority
 *  4) Live embedded HTTP + RFC 6455 WebSocket + Auth (401/101) + WebRTC Signaling Relay
 */
public final class PhoneIntegrationTest {

    public static void main(String[] args) throws Exception {
        testJsonUtil();
        testClientFontSafety();
        testPhoneNumberAndHttps();
        testLiveHttpAndWebSocketSignaling();
        System.out.println("ALL INTEGRATION TESTS PASSED (4/4)!");
    }

    private static void testJsonUtil() {
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("type", "cctv_alert");
        src.put("cam", "Kho Đồ");
        src.put("intruder", "Steve \"Pro\" \\1\\");
        src.put("dist", 5.5);
        src.put("active", true);
        src.put("tags", List.of("mic3d", "cctv", "sms"));

        String json = JsonUtil.toJson(src);
        Map<String, Object> parsed = JsonUtil.parseObject(json);
        assertEq("cctv_alert", JsonUtil.str(parsed, "type", ""), "json type");
        assertEq("Kho Đồ", JsonUtil.str(parsed, "cam", ""), "json utf8");
        assertEq("Steve \"Pro\" \\1\\", JsonUtil.str(parsed, "intruder", ""), "json escapes");
        assertTrue(Math.abs(JsonUtil.num(parsed, "dist", 0) - 5.5) < 1e-6, "json num");
        assertTrue(JsonUtil.bool(parsed, "active", false), "json bool");
        System.out.println("[PASS] 1. JsonUtil round-trip & UTF-8 escaping");
    }

    private static void testClientFontSafety() {
        Component c = PhoneDialogUI.txt("Mic 3D & Gọi Điện", 0x4ade80);
        assertTrue(c.font() == null, "font MUST be null so client pixel font pack renders cleanly");
        assertEq(TextDecoration.State.FALSE, c.decoration(TextDecoration.BOLD), "BOLD must be FALSE");
        assertEq(TextDecoration.State.FALSE, c.decoration(TextDecoration.ITALIC), "ITALIC must be FALSE");
        System.out.println("[PASS] 2. Paper Dialog client-font safety (font=null, bold=false)");
    }

    private static void testPhoneNumberAndHttps() throws Exception {
        assertEq("0956078654", PhoneDataStore.digitsOnly("0956-078-654"), "phone digits");
        HttpsTunnelManager tm = new HttpsTunnelManager(Path.of(".").toFile(), Logger.getLogger("TunnelTest"));
        assertEq("https://mic.nghiensmp.vn", tm.resolvePublicUrl("https://mic.nghiensmp.vn/", 25070), "manual https priority");
        assertEq("http://play.example.com:25070", tm.resolvePublicUrl("http://play.example.com:25070/", 25070), "manual http fallback");

        // Test pure-Java .tgz (GZIP + POSIX TAR) ngrok binary extractor
        Path tgz = Files.createTempFile("test-ngrok-", ".tgz");
        Path out = Files.createTempFile("test-ngrok-bin-", ".out");
        try {
            byte[] payload = "NGROK_ELF_TEST_PAYLOAD_12345".getBytes(StandardCharsets.UTF_8);
            try (var gos = new java.util.zip.GZIPOutputStream(Files.newOutputStream(tgz))) {
                byte[] hdr = new byte[512];
                byte[] name = "ngrok".getBytes(StandardCharsets.US_ASCII);
                System.arraycopy(name, 0, hdr, 0, name.length);
                byte[] sizeOct = String.format("%011o", payload.length).getBytes(StandardCharsets.US_ASCII);
                System.arraycopy(sizeOct, 0, hdr, 124, sizeOct.length);
                gos.write(hdr);
                gos.write(payload);
                gos.write(new byte[512 - (payload.length % 512)]);
                gos.write(new byte[1024]);
            }
            assertTrue(HttpsTunnelManager.extractSingleBinaryFromTgz(tgz.toFile(), out.toFile(), "ngrok"), "tgz extracted");
            assertEq("NGROK_ELF_TEST_PAYLOAD_12345", Files.readString(out), "tgz payload exact match");
        } finally {
            Files.deleteIfExists(tgz);
            Files.deleteIfExists(out);
        }
        System.out.println("[PASS] 3. PhoneNumber digits, HttpsTunnelManager priority & Pure-Java Ngrok .tgz Extractor");
    }

    private static void testLiveHttpAndWebSocketSignaling() throws Exception {
        byte[] htmlBytes = Files.readAllBytes(Path.of("resources/web/index.html"));
        UUID uuidA = UUID.randomUUID();
        UUID uuidB = UUID.randomUUID();
        Map<String, PhoneWebServer.TokenIdentity> tokens = Map.of(
                "tokA", new PhoneWebServer.TokenIdentity(uuidA, "HoangHaoHanx"),
                "tokB", new PhoneWebServer.TokenIdentity(uuidB, "SteveSMP")
        );

        BlockingQueue<String> serverLogs = new LinkedBlockingQueue<>();
        final PhoneWebServer[] ref = new PhoneWebServer[1];
        PhoneWebServer server = new PhoneWebServer(
                "127.0.0.1", 0, htmlBytes, Logger.getLogger("PhoneTest"),
                tokens::get,
                session -> {
                    Map<String, Object> init = new LinkedHashMap<>();
                    init.put("type", "init");
                    init.put("uuid", session.playerUuid.toString());
                    init.put("name", session.playerName);
                    session.sendText(JsonUtil.toJson(init));
                    serverLogs.offer("CONNECTED:" + session.playerName);
                },
                (session, msg) -> {
                    String type = JsonUtil.str(msg, "type", "");
                    if (type.startsWith("rtc_")) {
                        UUID target = UUID.fromString(JsonUtil.str(msg, "to", ""));
                        Map<String, Object> relay = new LinkedHashMap<>(msg);
                        relay.put("from", session.playerUuid.toString());
                        relay.put("fromName", session.playerName);
                        ref[0].sendTo(target, relay);
                    }
                },
                session -> serverLogs.offer("DISCONNECTED:" + session.playerName)
        );
        ref[0] = server;

        server.start();
        try {
            int port = server.getBoundPort();
            HttpURLConnection hConn = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/health").toURL().openConnection();
            assertEq(200, hConn.getResponseCode(), "/health HTTP 200");
            String hBody = new String(hConn.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(hBody.contains("\"status\":\"ok\""), "/health status:ok");
            hConn.disconnect();

            try (Socket badSock = new Socket("127.0.0.1", port)) {
                badSock.setSoTimeout(3000);
                String req = "GET /ws?token=WRONG HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n";
                badSock.getOutputStream().write(req.getBytes(StandardCharsets.UTF_8));
                badSock.getOutputStream().flush();
                assertTrue(readHttpHeaders(badSock.getInputStream()).contains("401 Unauthorized"), "401 on bad token");
            }

            try (MiniWsClient clientA = MiniWsClient.connect("127.0.0.1", port, "tokA");
                 MiniWsClient clientB = MiniWsClient.connect("127.0.0.1", port, "tokB")) {
                assertEq("HoangHaoHanx", JsonUtil.str(JsonUtil.parseObject(clientA.readTextFrame()), "name", ""), "initA");
                assertEq("SteveSMP", JsonUtil.str(JsonUtil.parseObject(clientB.readTextFrame()), "name", ""), "initB");

                Map<String, Object> offer = new LinkedHashMap<>();
                offer.put("type", "rtc_offer");
                offer.put("to", uuidB.toString());
                offer.put("sdp", Map.of("type", "offer", "sdp", "v=0\r\n"));
                clientA.sendMaskedText(JsonUtil.toJson(offer));

                Map<String, Object> recvOffer = JsonUtil.parseObject(clientB.readTextFrame());
                assertEq("rtc_offer", JsonUtil.str(recvOffer, "type", ""), "relayed offer");
                assertEq(uuidA.toString(), JsonUtil.str(recvOffer, "from", ""), "relayed from");
            }
            assertTrue(serverLogs.poll(2, TimeUnit.SECONDS) != null, "server callback");
            System.out.println("[PASS] 4. Live Embedded HTTP + RFC 6455 WebSocket + WebRTC Signaling Relay (port " + port + ")");
        } finally {
            server.stop();
        }
    }

    private static String readHttpHeaders(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b, state = 0;
        while ((b = in.read()) != -1) {
            buf.write(b);
            if ((state == 0 || state == 2) && b == '\r') state++;
            else if ((state == 1 || state == 3) && b == '\n') state++;
            else state = 0;
            if (state == 4) break;
        }
        return buf.toString(StandardCharsets.UTF_8);
    }

    private static final class MiniWsClient implements AutoCloseable {
        private final Socket sock;
        private final InputStream in;
        private final OutputStream out;
        private final SecureRandom rnd = new SecureRandom();

        private MiniWsClient(Socket sock) throws Exception {
            this.sock = sock;
            this.sock.setSoTimeout(4000);
            this.in = sock.getInputStream();
            this.out = sock.getOutputStream();
        }

        static MiniWsClient connect(String host, int port, String token) throws Exception {
            Socket s = new Socket(host, port);
            MiniWsClient c = new MiniWsClient(s);
            byte[] keyBytes = new byte[16];
            c.rnd.nextBytes(keyBytes);
            String key = Base64.getEncoder().encodeToString(keyBytes);
            String req = "GET /ws?token=" + token + " HTTP/1.1\r\nHost: " + host + ":" + port
                    + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: " + key
                    + "\r\nSec-WebSocket-Version: 13\r\n\r\n";
            c.out.write(req.getBytes(StandardCharsets.UTF_8));
            c.out.flush();
            assertTrue(readHttpHeaders(c.in).contains("101 Switching Protocols"), "101 WS upgrade");
            return c;
        }

        void sendMaskedText(String text) throws Exception {
            byte[] payload = text.getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            frame.write(0x81);
            int len = payload.length;
            if (len <= 125) frame.write(0x80 | len);
            else { frame.write(0x80 | 126); frame.write((len >>> 8) & 0xFF); frame.write(len & 0xFF); }
            byte[] mask = new byte[4];
            rnd.nextBytes(mask);
            frame.write(mask);
            for (int i = 0; i < len; i++) frame.write(payload[i] ^ mask[i & 3]);
            out.write(frame.toByteArray());
            out.flush();
        }

        String readTextFrame() throws Exception {
            int b1 = in.read(), b2 = in.read();
            if (b1 < 0 || b2 < 0) throw new IllegalStateException("EOF");
            int len = b2 & 0x7F;
            if (len == 126) len = ((in.read() & 0xFF) << 8) | (in.read() & 0xFF);
            return new String(in.readNBytes(len), StandardCharsets.UTF_8);
        }

        @Override
        public void close() throws Exception { sock.close(); }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("ASSERT FAILED: " + msg);
    }
    private static void assertEq(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("ASSERT FAILED (" + msg + "): expected=" + expected + ", actual=" + actual);
        }
    }
}
