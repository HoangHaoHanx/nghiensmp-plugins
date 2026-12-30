package vn.nghiensmp.phone;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Rock-Solid Single-Generation Auto-HTTPS Tunnel Manager (v5.1.0):
 *  - ZERO zombie threads / ZERO 8-second link flapping (strict AtomicLong generation epoch lock!)
 *  - Priority 1: Permanent Free Static Domain via Ngrok (ngrok-token + ngrok-domain -> 1 fixed URL FOREVER!)
 *                Downloads official ngrok v3 .tgz and extracts ELF binary in pure Java (zero `tar`/`ssh` needed!)
 *  - Priority 2: Permanent Cloudflare Named Tunnel (cloudflare-token + custom https:// public-url)
 *  - Priority 3: Manual https:// public-url in config.yml
 *  - Priority 4: Automatic Zero-Signup HTTPS (Standalone Pinggy binary -> Localhost.run -> Cloudflare Quick)
 *                Locks 1 single Pinggy link for the full 60-minute free session (60s health check, 4-fail tolerance!)
 */
public final class HttpsTunnelManager {

    private static final Pattern PINGGY_PAT = Pattern.compile("https://[a-zA-Z0-9-]+\\.[a-zA-Z0-9.-]*pinggy\\.[a-z]+");
    private static final Pattern LHR_PAT = Pattern.compile("https://[a-zA-Z0-9-]+\\.lhr\\.life");
    private static final Pattern TRY_CF_PAT = Pattern.compile("https://[a-z0-9-]+\\.trycloudflare\\.com");
    private static final Pattern NGROK_URL_PAT = Pattern.compile("https://[a-zA-Z0-9.-]+\\.ngrok[a-zA-Z0-9.-]*\\.[a-z]+");

    private final File dataFolder;
    private final Logger logger;
    private final HttpClient httpClient;
    private final AtomicLong generation = new AtomicLong(0);

    private volatile boolean running = false;
    private volatile String activeTunnelUrl = null;
    private volatile String activeProvider = "none";
    private volatile String detectedExternalIp = null;
    private volatile String statusMessage = "Chưa khởi động";
    private volatile Process tunnelProcess = null;
    private volatile String pinggyBinaryPath = null;
    private Thread supervisorThread = null;

    private volatile int lastLocalPort = 25070;
    private volatile boolean lastAllowAutoDownload = true;
    private volatile List<String> providerOrder = List.of("pinggy", "localhostrun", "cloudflared");
    private volatile String cloudflareToken = "";
    private volatile String ngrokToken = "";
    private volatile String ngrokDomain = "";

    public HttpsTunnelManager(File dataFolder, Logger logger) {
        this.dataFolder = dataFolder;
        this.logger = logger;
        this.httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    private boolean isActiveGen(long myGen) {
        return running && generation.get() == myGen;
    }

    public synchronized void start(int localPort, boolean enableAutoHttps, boolean allowAutoDownload,
                                   String configuredPublicUrl, List<String> providers,
                                   String cfToken, String ngToken, String ngDomain) {
        stopInternal();
        long myGen = generation.incrementAndGet();
        running = true;

        lastLocalPort = localPort;
        lastAllowAutoDownload = allowAutoDownload;
        cloudflareToken = cfToken == null ? "" : cfToken.trim();
        ngrokToken = ngToken == null ? "" : ngToken.trim();
        ngrokDomain = ngDomain == null ? "" : ngDomain.trim()
                .replaceFirst("^https?://", "").replaceAll("/.*$", "");
        if (providers != null && !providers.isEmpty()) {
            providerOrder = new ArrayList<>(providers);
        } else {
            providerOrder = List.of("pinggy", "localhostrun", "cloudflared");
        }

        Thread ipThread = new Thread(this::detectExternalIpQuietly, "NghienPhone-IpDetect");
        ipThread.setDaemon(true);
        ipThread.start();

        if (!enableAutoHttps) {
            activeProvider = "disabled";
            statusMessage = "Tắt Auto-HTTPS (đang dùng public-url trong config.yml)";
            return;
        }

        // Priority 1: Permanent Free Static Ngrok Domain!
        if (!ngrokToken.isEmpty()) {
            supervisorThread = new Thread(() -> runNgrokPermanentLoop(myGen), "NghienPhone-Ngrok-" + myGen);
            supervisorThread.setDaemon(true);
            supervisorThread.start();
            return;
        }

        // Priority 2: Permanent Cloudflare Named Tunnel Token!
        if (!cloudflareToken.isEmpty()) {
            supervisorThread = new Thread(() -> runNamedCloudflareTunnel(myGen, configuredPublicUrl), "NghienPhone-CfNamed-" + myGen);
            supervisorThread.setDaemon(true);
            supervisorThread.start();
            return;
        }

        // Priority 3: Manual https:// public-url configured in config.yml
        if (configuredPublicUrl != null && configuredPublicUrl.trim().toLowerCase(Locale.ROOT).startsWith("https://")) {
            activeProvider = "manual-https";
            statusMessage = "Đang dùng HTTPS cấu hình sẵn (" + configuredPublicUrl.trim() + ")";
            return;
        }

        // Priority 4: Zero-signup Auto-HTTPS (Pinggy -> Localhost.run -> Cloudflare)
        supervisorThread = new Thread(() -> runMultiProviderLoop(myGen, 0), "NghienPhone-AutoHttps-" + myGen);
        supervisorThread.setDaemon(true);
        supervisorThread.start();
    }

    public synchronized void switchToNextProvider() {
        if (lastLocalPort <= 0) return;
        int curIdx = -1;
        for (int i = 0; i < providerOrder.size(); i++) {
            if (providerOrder.get(i).equalsIgnoreCase(activeProvider)) {
                curIdx = i;
                break;
            }
        }
        int nextIdx = (curIdx + 1) % Math.max(1, providerOrder.size());
        stopInternal();
        long myGen = generation.incrementAndGet();
        running = true;
        supervisorThread = new Thread(() -> runMultiProviderLoop(myGen, nextIdx), "NghienPhone-AutoHttps-" + myGen);
        supervisorThread.setDaemon(true);
        supervisorThread.start();
    }

    public synchronized void stop() {
        stopInternal();
    }

    private void stopInternal() {
        generation.incrementAndGet(); // Immediately invalidates EVERY previous thread!
        running = false;
        activeTunnelUrl = null;
        Process p = tunnelProcess;
        tunnelProcess = null;
        if (p != null) {
            try {
                p.destroy();
                if (p.isAlive()) p.destroyForcibly();
            } catch (Throwable ignored) {}
        }
        stopPinggyDaemonQuietly();
        Thread prev = supervisorThread;
        supervisorThread = null;
        if (prev != null && prev != Thread.currentThread()) {
            prev.interrupt();
            try { prev.join(1500L); } catch (InterruptedException ignored) {}
        }
    }

    public String getActiveTunnelUrl() { return activeTunnelUrl; }
    public String getActiveProvider() { return activeProvider; }
    public String getStatusMessage() { return statusMessage; }

    public String resolvePublicUrl(String configuredPublicUrl, int boundPort) {
        String cfg = configuredPublicUrl == null ? "" : configuredPublicUrl.trim();
        while (cfg.endsWith("/")) cfg = cfg.substring(0, cfg.length() - 1);

        // If ngrok or cloudflare named tunnel is live, prefer it!
        String tunnel = activeTunnelUrl;
        if (tunnel != null && !tunnel.isBlank()) return tunnel;
        if (cfg.toLowerCase(Locale.ROOT).startsWith("https://")) return cfg;
        if (!cfg.isEmpty()) return cfg;
        String extIp = detectedExternalIp;
        if (extIp != null && !extIp.isBlank()) return "http://" + extIp + ":" + boundPort;
        return "http://localhost:" + boundPort;
    }

    private void detectExternalIpQuietly() {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.ipify.org"))
                    .timeout(Duration.ofSeconds(6))
                    .header("User-Agent", "NghienPhone/5.1")
                    .GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 200 && resp.body() != null) {
                String ip = resp.body().trim();
                if (ip.matches("^[0-9]{1,3}(\\.[0-9]{1,3}){3}$")) detectedExternalIp = ip;
            }
        } catch (Throwable ignored) {}
    }

    // ==========================================================================
    // PERMANENT NGROK STATIC DOMAIN RUNNER (1 LINK FOREVER!)
    // ==========================================================================

    private void runNgrokPermanentLoop(long myGen) {
        String bin = resolveOrDownloadNgrok(lastAllowAutoDownload);
        if (bin == null || !isActiveGen(myGen)) {
            if (isActiveGen(myGen)) {
                statusMessage = "Không tải/chạy được ngrok — chuyển sang Pinggy dự phòng...";
                runMultiProviderLoop(myGen, 0);
            }
            return;
        }

        activeProvider = "ngrok";
        while (isActiveGen(myGen)) {
            try {
                statusMessage = "Đang mở link Ngrok Cố Định vĩnh viễn...";
                List<String> cmd = new ArrayList<>();
                cmd.add(bin);
                cmd.add("http");
                cmd.add("--authtoken");
                cmd.add(ngrokToken);
                if (!ngrokDomain.isEmpty()) {
                    cmd.add("--domain");
                    cmd.add(ngrokDomain);
                }
                cmd.add("--log=stdout");
                cmd.add("127.0.0.1:" + lastLocalPort);

                File ngHome = new File(dataFolder, "ngrok-home");
                if (!ngHome.exists()) ngHome.mkdirs();

                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.environment().put("HOME", ngHome.getAbsolutePath());
                pb.environment().put("XDG_CONFIG_HOME", new File(ngHome, ".config").getAbsolutePath());
                pb.redirectErrorStream(true);

                Process proc = pb.start();
                tunnelProcess = proc;

                if (!ngrokDomain.isEmpty()) {
                    String fixedUrl = "https://" + ngrokDomain;
                    // Verify asynchronously once ngrok starts listening
                    Thread verifier = new Thread(() -> {
                        if (verifyHealthLive(fixedUrl, proc, myGen) && isActiveGen(myGen)) {
                            activeTunnelUrl = fixedUrl;
                            statusMessage = "Ngrok Cố Định Sẵn Sàng: " + fixedUrl;
                            logger.info("[Auto-HTTPS] NGROK PERMANENT LINK LIVE (200 OK): " + fixedUrl);
                        }
                    }, "NghienPhone-NgrokCheck");
                    verifier.setDaemon(true);
                    verifier.start();
                }

                try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (isActiveGen(myGen) && (line = br.readLine()) != null) {
                        if (activeTunnelUrl == null) {
                            Matcher m = NGROK_URL_PAT.matcher(line);
                            if (m.find()) {
                                String url = trimUrlPunctuation(m.group(0));
                                activeTunnelUrl = url;
                                statusMessage = "Ngrok Sẵn Sàng: " + url;
                                logger.info("[Auto-HTTPS] NGROK LIVE: " + url);
                            }
                        }
                        if (line.contains("ERR_NGROK_")) {
                            logger.warning("[Auto-HTTPS] Ngrok log: " + line);
                        }
                    }
                }
                if (proc.isAlive()) proc.destroyForcibly();
                proc.waitFor();
                if (!isActiveGen(myGen)) return;
                activeTunnelUrl = null;
                statusMessage = "Ngrok vừa ngắt kết nối — tự động nối lại sau 5 giây...";
                Thread.sleep(5000L);
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable t) {
                if (!isActiveGen(myGen)) return;
                statusMessage = "Lỗi Ngrok: " + t.getMessage();
                try { Thread.sleep(5000L); } catch (InterruptedException ie) { return; }
            }
        }
    }

    // ==========================================================================
    // PERMANENT CLOUDFLARE NAMED TUNNEL RUNNER
    // ==========================================================================

    private void runNamedCloudflareTunnel(long myGen, String configuredPublicUrl) {
        String bin = resolveOrDownloadCloudflared(lastAllowAutoDownload);
        if (bin == null || !isActiveGen(myGen)) {
            if (isActiveGen(myGen)) statusMessage = "Không tải được cloudflared cho Named Tunnel";
            return;
        }
        activeProvider = "cloudflare-token";
        while (isActiveGen(myGen)) {
            try {
                statusMessage = "Đang chạy Cloudflare Named Tunnel (cố định)...";
                ProcessBuilder pb = new ProcessBuilder(bin, "tunnel", "--no-autoupdate", "--protocol", "http2", "run", "--token", cloudflareToken);
                pb.redirectErrorStream(true);
                Process proc = pb.start();
                tunnelProcess = proc;
                if (configuredPublicUrl != null && configuredPublicUrl.trim().startsWith("https://")) {
                    activeTunnelUrl = configuredPublicUrl.trim();
                    statusMessage = "Cloudflare Cố Định sẵn sàng: " + activeTunnelUrl;
                }
                try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    while (isActiveGen(myGen) && br.readLine() != null) {}
                }
                if (proc.isAlive()) proc.destroyForcibly();
                proc.waitFor();
                if (isActiveGen(myGen)) Thread.sleep(4000L);
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable t) {
                if (!isActiveGen(myGen)) return;
                statusMessage = "Lỗi Named Tunnel: " + t.getMessage();
                try { Thread.sleep(5000L); } catch (InterruptedException ie) { return; }
            }
        }
    }

    // ==========================================================================
    // ZERO-SIGNUP MULTI-PROVIDER FALLBACK (PINGGY -> LHR -> CLOUDFLARED)
    // ==========================================================================

    private void runMultiProviderLoop(long myGen, int startIndex) {
        int idx = startIndex;
        int totalFailures = 0;

        while (isActiveGen(myGen) && totalFailures < 12) {
            String provider = providerOrder.get(idx % providerOrder.size()).trim().toLowerCase(Locale.ROOT);
            idx++;

            boolean hadLiveSession = false;
            try {
                hadLiveSession = runSingleProvider(myGen, provider);
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable t) {
                if (!isActiveGen(myGen)) return;
                logger.warning("[Auto-HTTPS] Provider " + provider + " error: " + t.getMessage());
            }

            if (!isActiveGen(myGen)) return;
            activeTunnelUrl = null;

            if (hadLiveSession) {
                totalFailures = 0;
                idx = Math.max(0, idx - 1);
                statusMessage = "Đang tự động gia hạn đường hầm HTTPS (" + provider + ")...";
                try { Thread.sleep(3000L); } catch (InterruptedException ie) { return; }
            } else {
                totalFailures++;
                statusMessage = "Provider " + provider + " không khả dụng, đang thử provider kế tiếp...";
                try { Thread.sleep(2500L); } catch (InterruptedException ie) { return; }
            }
        }
        if (isActiveGen(myGen) && activeTunnelUrl == null) {
            statusMessage = "Chưa mở được Auto-HTTPS — hãy dùng Ngrok Token cố định hoặc kiểm tra Console";
        }
    }

    private boolean runSingleProvider(long myGen, String provider) throws Exception {
        if (!isActiveGen(myGen)) return false;
        if (provider.equals("pinggy")) {
            String pinggyBin = resolveOrDownloadPinggy(lastAllowAutoDownload);
            if (pinggyBin != null && isActiveGen(myGen)) {
                return runPinggyStandaloneBinary(myGen, pinggyBin);
            }
            if (isExecutableAvailable("ssh", "-V") && isActiveGen(myGen)) {
                return runStreamingProcess(myGen, "pinggy-ssh",
                        new ProcessBuilder("ssh", "-p", "443", "-o", "StrictHostKeyChecking=no",
                                "-o", "UserKnownHostsFile=/dev/null", "-o", "ServerAliveInterval=30",
                                "-o", "ConnectTimeout=10", "-T", "-R0:127.0.0.1:" + lastLocalPort, "a.pinggy.io"),
                        PINGGY_PAT);
            }
            return false;
        }

        if (provider.equals("localhostrun") || provider.equals("lhr")) {
            if (!isExecutableAvailable("ssh", "-V")) {
                logger.info("[Auto-HTTPS] Host không có lệnh ssh — bỏ qua localhost.run.");
                return false;
            }
            return runStreamingProcess(myGen, "localhostrun",
                    new ProcessBuilder("ssh", "-o", "StrictHostKeyChecking=no",
                            "-o", "UserKnownHostsFile=/dev/null", "-o", "ServerAliveInterval=30",
                            "-o", "ConnectTimeout=10", "-T", "-R", "80:127.0.0.1:" + lastLocalPort, "nokey@localhost.run"),
                    LHR_PAT);
        }

        if (provider.equals("cloudflared") || provider.equals("cloudflare")) {
            String bin = resolveOrDownloadCloudflared(lastAllowAutoDownload);
            if (bin == null || !isActiveGen(myGen)) return false;
            return runStreamingProcess(myGen, "cloudflared",
                    new ProcessBuilder(bin, "tunnel", "--no-autoupdate", "--protocol", "http2",
                            "--url", "http://127.0.0.1:" + lastLocalPort),
                    TRY_CF_PAT);
        }

        return false;
    }

    /**
     * Locks 1 single Pinggy HTTPS URL for the ENTIRE 60-minute free session!
     * Uses strict generation check + 60s health interval + 4 consecutive failures tolerance -> ZERO flapping!
     */
    private boolean runPinggyStandaloneBinary(long myGen, String bin) throws Exception {
        activeProvider = "pinggy";
        pinggyBinaryPath = bin;
        stopPinggyDaemonQuietly();
        if (!isActiveGen(myGen)) return false;

        File pinggyHome = new File(dataFolder, "pinggy-home");
        if (!pinggyHome.exists()) pinggyHome.mkdirs();

        statusMessage = "Đang mở đường hầm HTTPS Pinggy ổn định...";
        ProcessBuilder pb = new ProcessBuilder(bin, "-b", "-R0:127.0.0.1:" + lastLocalPort);
        pb.environment().put("HOME", pinggyHome.getAbsolutePath());
        pb.environment().put("XDG_CONFIG_HOME", new File(pinggyHome, ".config").getAbsolutePath());
        pb.redirectErrorStream(true);

        Process proc = pb.start();
        tunnelProcess = proc;

        String foundUrl = null;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while (isActiveGen(myGen) && (line = br.readLine()) != null) {
                if (foundUrl == null) {
                    Matcher m = PINGGY_PAT.matcher(line);
                    if (m.find()) foundUrl = trimUrlPunctuation(m.group(0));
                }
            }
        }
        proc.waitFor();
        if (!isActiveGen(myGen)) return false;

        if (foundUrl == null) {
            foundUrl = queryPinggyPsUrl(bin, pinggyHome);
        }
        if (foundUrl == null || !isActiveGen(myGen)) {
            stopPinggyDaemonQuietly();
            return false;
        }

        statusMessage = "Đã lấy link Pinggy, đang kiểm tra /health...";
        logger.info("[Auto-HTTPS] Candidate URL (pinggy): " + foundUrl + " — verifying /health...");

        if (!verifyHealthLive(foundUrl, null, myGen) || !isActiveGen(myGen)) {
            stopPinggyDaemonQuietly();
            return false;
        }

        activeTunnelUrl = foundUrl;
        statusMessage = "HTTPS Sẵn Sàng (pinggy — khóa cứng 1 link): " + foundUrl;
        logger.info("[Auto-HTTPS] VERIFIED LIVE & LOCKED (200 OK): " + foundUrl);

        // Relaxed keep-alive check: every 60s, requires 4 consecutive failures before renewing!
        int consecutiveFails = 0;
        while (isActiveGen(myGen)) {
            try { Thread.sleep(60_000L); } catch (InterruptedException ie) { return false; }
            if (!isActiveGen(myGen)) return false;
            if (checkHealthOnce(foundUrl)) {
                consecutiveFails = 0;
            } else {
                consecutiveFails++;
                if (consecutiveFails >= 4) {
                    logger.info("[Auto-HTTPS] Phiên Pinggy 60 phút đã hết — tự động gia hạn link mới...");
                    stopPinggyDaemonQuietly();
                    return true;
                }
            }
        }
        return false;
    }

    private String queryPinggyPsUrl(String bin, File pinggyHome) {
        try {
            ProcessBuilder pb = new ProcessBuilder(bin, "ps");
            pb.environment().put("HOME", pinggyHome.getAbsolutePath());
            pb.environment().put("XDG_CONFIG_HOME", new File(pinggyHome, ".config").getAbsolutePath());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String url = null;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    Matcher m = PINGGY_PAT.matcher(line);
                    if (m.find()) { url = trimUrlPunctuation(m.group(0)); break; }
                }
            }
            p.waitFor();
            return url;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void stopPinggyDaemonQuietly() {
        String bin = pinggyBinaryPath;
        if (bin == null) return;
        try {
            File pinggyHome = new File(dataFolder, "pinggy-home");
            ProcessBuilder pb = new ProcessBuilder(bin, "daemon", "stop");
            pb.environment().put("HOME", pinggyHome.getAbsolutePath());
            pb.environment().put("XDG_CONFIG_HOME", new File(pinggyHome, ".config").getAbsolutePath());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            p.waitFor();
        } catch (Throwable ignored) {}
    }

    private boolean runStreamingProcess(long myGen, String provider, ProcessBuilder pb, Pattern urlPattern) throws Exception {
        statusMessage = "Đang mở đường hầm HTTPS (" + provider + ")...";
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        tunnelProcess = proc;
        activeProvider = provider;

        final boolean[] verified = {false};
        final String[] candidateUrl = {null};
        long startedMs = System.currentTimeMillis();

        try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while (isActiveGen(myGen) && (line = br.readLine()) != null) {
                if (candidateUrl[0] == null) {
                    Matcher m = urlPattern.matcher(line);
                    if (m.find()) {
                        String found = trimUrlPunctuation(m.group(0));
                        candidateUrl[0] = found;
                        statusMessage = "Đã lấy link " + provider + ", đang kiểm tra /health...";
                        logger.info("[Auto-HTTPS] Candidate URL (" + provider + "): " + found + " — verifying /health...");

                        final String toCheck = found;
                        Thread verifier = new Thread(() -> {
                            if (verifyHealthLive(toCheck, proc, myGen) && isActiveGen(myGen) && proc.isAlive()) {
                                verified[0] = true;
                                activeTunnelUrl = toCheck;
                                statusMessage = "HTTPS Sẵn Sàng (" + provider + "): " + toCheck;
                                logger.info("[Auto-HTTPS] VERIFIED LIVE (200 OK): " + toCheck);
                            } else if (isActiveGen(myGen) && proc.isAlive()) {
                                logger.warning("[Auto-HTTPS] Link " + toCheck + " không vượt qua /health (DNS lỗi), chuyển provider khác...");
                                proc.destroyForcibly();
                            }
                        }, "NghienPhone-HealthCheck");
                        verifier.setDaemon(true);
                        verifier.start();
                    }
                }
                if (candidateUrl[0] == null && (System.currentTimeMillis() - startedMs) > 20_000L) {
                    proc.destroyForcibly();
                    break;
                }
            }
        } finally {
            if (proc.isAlive()) proc.destroyForcibly();
            try { proc.waitFor(); } catch (InterruptedException ignored) {}
        }
        return verified[0] && isActiveGen(myGen);
    }

    private boolean verifyHealthLive(String baseUrl, Process proc, long myGen) {
        for (int attempt = 1; attempt <= 10 && isActiveGen(myGen) && (proc == null || proc.isAlive()); attempt++) {
            if (checkHealthOnce(baseUrl)) return true;
            try { Thread.sleep(2500L); } catch (InterruptedException ie) { return false; }
        }
        return false;
    }

    private boolean checkHealthOnce(String baseUrl) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/health"))
                    .timeout(Duration.ofSeconds(6))
                    .header("User-Agent", "NghienPhone-HealthCheck/5.1")
                    .header("ngrok-skip-browser-warning", "1")
                    .GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return resp.statusCode() == 200 && resp.body() != null && resp.body().contains("\"status\":\"ok\"");
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ==========================================================================
    // STANDALONE BINARY DOWNLOADERS (NGROK PURE-JAVA TGZ + PINGGY + CLOUDFLARED)
    // ==========================================================================

    private String resolveOrDownloadNgrok(boolean allowAutoDownload) {
        if (isExecutableAvailable("ngrok", "version")) return "ngrok";
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (!os.contains("linux")) return null;

        File binDir = new File(dataFolder, "bin");
        if (!binDir.exists()) binDir.mkdirs();
        File cached = new File(binDir, "ngrok");
        if (cached.isFile() && cached.length() > 1_000_000L) {
            cached.setExecutable(true);
            if (isExecutableAvailable(cached.getAbsolutePath(), "version")) return cached.getAbsolutePath();
        }
        if (!allowAutoDownload) return null;

        String url = resolveNgrokLinuxTgzUrl(arch);
        if (url == null) return null;

        try {
            statusMessage = "Đang tải ngrok chính hãng cho Link Cố Định Vĩnh Viễn...";
            logger.info("[Auto-HTTPS] Đang tải ngrok từ " + url);
            Path tmpTgz = new File(binDir, "ngrok.tgz.tmp").toPath();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(90))
                    .header("User-Agent", "NghienPhone/5.1")
                    .GET().build();
            HttpResponse<Path> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofFile(tmpTgz));
            if (resp.statusCode() != 200 || Files.size(tmpTgz) < 1_000_000L) {
                Files.deleteIfExists(tmpTgz);
                logger.warning("[Auto-HTTPS] Tải ngrok thất bại (HTTP " + resp.statusCode() + ")");
                return null;
            }
            boolean ok = extractSingleBinaryFromTgz(tmpTgz.toFile(), cached, "ngrok");
            Files.deleteIfExists(tmpTgz);
            if (ok) {
                cached.setExecutable(true);
                if (isExecutableAvailable(cached.getAbsolutePath(), "version")) {
                    logger.info("[Auto-HTTPS] Tải & giải nén xong ngrok (" + (cached.length() / (1024 * 1024)) + " MB)!");
                    return cached.getAbsolutePath();
                }
            }
            logger.warning("[Auto-HTTPS] Không chạy được binary ngrok trên container này.");
        } catch (Throwable t) {
            logger.warning("[Auto-HTTPS] Lỗi tải ngrok: " + t.getMessage());
        }
        return null;
    }

    /** Pure-Java POSIX TAR + GZIP extractor (zero external `tar` dependency on PikaMC!). */
    public static boolean extractSingleBinaryFromTgz(File tgzFile, File outFile, String targetEntrySuffix) throws IOException {
        try (InputStream gis = new GZIPInputStream(new BufferedInputStream(Files.newInputStream(tgzFile.toPath())))) {
            byte[] header = new byte[512];
            while (readFully(gis, header, 512) == 512) {
                boolean allZero = true;
                for (byte b : header) { if (b != 0) { allZero = false; break; } }
                if (allZero) break;

                String name = readNullTerminated(header, 0, 100).trim();
                String sizeOct = readNullTerminated(header, 124, 12).trim();
                long size = sizeOct.isEmpty() ? 0L : Long.parseLong(sizeOct, 8);

                if (size > 0 && (name.equals(targetEntrySuffix) || name.endsWith("/" + targetEntrySuffix))) {
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        byte[] buf = new byte[8192];
                        long rem = size;
                        while (rem > 0) {
                            int n = gis.read(buf, 0, (int) Math.min(buf.length, rem));
                            if (n < 0) break;
                            fos.write(buf, 0, n);
                            rem -= n;
                        }
                    }
                    return true;
                } else {
                    long skip = ((size + 511L) / 512L) * 512L;
                    while (skip > 0) {
                        long skipped = gis.skip(skip);
                        if (skipped <= 0) {
                            if (gis.read() < 0) break;
                            skipped = 1;
                        }
                        skip -= skipped;
                    }
                }
            }
        }
        return false;
    }

    private static int readFully(InputStream in, byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) return off;
            off += n;
        }
        return off;
    }

    private static String readNullTerminated(byte[] buf, int off, int len) {
        int end = off;
        while (end < off + len && buf[end] != 0) end++;
        return new String(buf, off, end - off, StandardCharsets.US_ASCII);
    }

    static String resolveNgrokLinuxTgzUrl(String archLower) {
        if (archLower.contains("aarch64") || archLower.contains("arm64")) {
            return "https://bin.ngrok.com/c/bNyj1mQVY4c/ngrok-v3-stable-linux-arm64.tgz";
        }
        if (archLower.contains("64")) {
            return "https://bin.ngrok.com/c/bNyj1mQVY4c/ngrok-v3-stable-linux-amd64.tgz";
        }
        return null;
    }

    private String resolveOrDownloadPinggy(boolean allowAutoDownload) {
        if (isExecutableAvailable("pinggy", "--version")) return "pinggy";
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String fileName = os.contains("win") ? "pinggy.exe" : "pinggy";
        File binDir = new File(dataFolder, "bin");
        if (!binDir.exists()) binDir.mkdirs();
        File cached = new File(binDir, fileName);

        if (cached.isFile() && cached.length() > 1_000_000L) {
            cached.setExecutable(true);
            if (isExecutableAvailable(cached.getAbsolutePath(), "--version")) return cached.getAbsolutePath();
        }
        if (!allowAutoDownload) return null;
        String url = resolvePinggyDownloadUrl(os, arch);
        return url == null ? null : downloadBinary(url, cached, "pinggy");
    }

    private String resolveOrDownloadCloudflared(boolean allowAutoDownload) {
        if (isExecutableAvailable("cloudflared", "--version")) return "cloudflared";
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String fileName = os.contains("win") ? "cloudflared.exe" : "cloudflared";
        File binDir = new File(dataFolder, "bin");
        if (!binDir.exists()) binDir.mkdirs();
        File cached = new File(binDir, fileName);

        if (cached.isFile() && cached.length() > 1_000_000L) {
            cached.setExecutable(true);
            if (isExecutableAvailable(cached.getAbsolutePath(), "--version")) return cached.getAbsolutePath();
        }
        if (!allowAutoDownload) return null;
        String url = resolveCloudflaredDownloadUrl(os, arch);
        return url == null ? null : downloadBinary(url, cached, "cloudflared");
    }

    private String downloadBinary(String downloadUrl, File dest, String label) {
        try {
            statusMessage = "Đang tải " + label + " chính hãng cho Auto-HTTPS...";
            logger.info("[Auto-HTTPS] Đang tải " + label + " từ " + downloadUrl);
            Path tmpFile = new File(dest.getParentFile(), dest.getName() + ".tmp").toPath();
            HttpRequest req = HttpRequest.newBuilder(URI.create(downloadUrl))
                    .timeout(Duration.ofSeconds(90))
                    .header("User-Agent", "NghienPhone/5.1")
                    .GET().build();
            HttpResponse<Path> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofFile(tmpFile));
            if (resp.statusCode() != 200 || Files.size(tmpFile) < 1_000_000L) {
                Files.deleteIfExists(tmpFile);
                return null;
            }
            Files.move(tmpFile, dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
            dest.setExecutable(true);
            if (isExecutableAvailable(dest.getAbsolutePath(), "--version")) {
                logger.info("[Auto-HTTPS] Tải xong " + label + " (" + (dest.length() / (1024 * 1024)) + " MB)!");
                return dest.getAbsolutePath();
            }
            return null;
        } catch (Throwable t) {
            logger.warning("[Auto-HTTPS] Lỗi tải " + label + ": " + t.getMessage());
            return null;
        }
    }

    static String resolvePinggyDownloadUrl(String osLower, String archLower) {
        String base = "https://github.com/Pinggy-io/cli-js/releases/latest/download/";
        if (osLower.contains("linux")) {
            if (archLower.contains("aarch64") || archLower.contains("arm64")) return base + "pinggy-linux-arm64";
            if (archLower.contains("64")) return base + "pinggy-linux-x64";
        } else if (osLower.contains("win")) {
            if (archLower.contains("aarch64") || archLower.contains("arm64")) return base + "pinggy-win-arm64.exe";
            if (archLower.contains("64")) return base + "pinggy-win-x64.exe";
        }
        return null;
    }

    static String resolveCloudflaredDownloadUrl(String osLower, String archLower) {
        String base = "https://github.com/cloudflare/cloudflared/releases/latest/download/";
        if (osLower.contains("linux")) {
            if (archLower.contains("aarch64") || archLower.contains("arm64")) return base + "cloudflared-linux-arm64";
            if (archLower.contains("64")) return base + "cloudflared-linux-amd64";
        } else if (osLower.contains("win") && archLower.contains("64")) {
            return base + "cloudflared-windows-amd64.exe";
        }
        return null;
    }

    private static String trimUrlPunctuation(String s) {
        while (s.endsWith(".") || s.endsWith(",") || s.endsWith(")") || s.endsWith("]")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private boolean isExecutableAvailable(String cmd, String arg) {
        try {
            Process p = new ProcessBuilder(cmd, arg).redirectErrorStream(true).start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                while (br.readLine() != null) {}
            }
            return p.waitFor() == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
