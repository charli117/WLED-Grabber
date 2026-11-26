package com.abrenoch.wledgrabber.common.network.ps5;

import com.abrenoch.wledgrabber.common.network.LanEndpointValidator;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure-Java PS5 Remote Play streaming client: negotiates {@code sess/init} + {@code sess/ctrl}
 * over TCP 9295, optional Senkusha probe on UDP 9297, and Takion v12 encrypted H.264 reception
 * on UDP 9296 without sending any controller button inputs.
 */
public final class Ps5StreamSession implements AutoCloseable {
    public static final int DEFAULT_CTRL_PORT = 9295;
    public static final int DEFAULT_SENKUSHA_PORT = 9297;
    public static final int DEFAULT_STREAM_PORT = 9296;
    /** PS5 Remote Play reason code when a prior session has not timed out yet (e.g. after reinstall). */
    public static final String REASON_IN_USE = "80108b10";
    public static final int DEFAULT_IN_USE_MAX_RETRIES = 6;
    public static final int DEFAULT_IN_USE_RETRY_DELAY_MS = 1500;
    private static final int TAKION_A_RWND = 0x19000;
    private static final int TAKION_STREAMS = 0x64;
    private static final int DEFAULT_MTU = 1454;

    public interface Listener {
        void onVideoConfig(int width, int height, byte[] codecHeader);

        void onVideoAccessUnit(int frameIndex, byte[] data, int length);

        void onDisconnected(String reason);
    }

    public static final class Config {
        public final boolean allowLoopback;
        public final int ctrlPort;
        public final int senkushaPort;
        public final int streamPort;
        public final int width;
        public final int height;
        public final int maxFps;
        public final int bitrateKbps;
        public final int timeoutMs;
        public final int inUseMaxRetries;
        public final int inUseRetryDelayMs;
        public final boolean passiveVideoOnly;

        public Config(boolean allowLoopback, int ctrlPort, int senkushaPort, int streamPort,
                      int width, int height, int maxFps, int bitrateKbps, int timeoutMs) {
            this(allowLoopback, ctrlPort, senkushaPort, streamPort, width, height, maxFps,
                    bitrateKbps, timeoutMs, DEFAULT_IN_USE_MAX_RETRIES,
                    DEFAULT_IN_USE_RETRY_DELAY_MS, true);
        }

        public Config(boolean allowLoopback, int ctrlPort, int senkushaPort, int streamPort,
                      int width, int height, int maxFps, int bitrateKbps, int timeoutMs,
                      int inUseMaxRetries, int inUseRetryDelayMs) {
            this(allowLoopback, ctrlPort, senkushaPort, streamPort, width, height, maxFps,
                    bitrateKbps, timeoutMs, inUseMaxRetries, inUseRetryDelayMs, true);
        }

        public Config(boolean allowLoopback, int ctrlPort, int senkushaPort, int streamPort,
                      int width, int height, int maxFps, int bitrateKbps, int timeoutMs,
                      int inUseMaxRetries, int inUseRetryDelayMs, boolean passiveVideoOnly) {
            this.allowLoopback = allowLoopback;
            this.ctrlPort = ctrlPort;
            this.senkushaPort = senkushaPort;
            this.streamPort = streamPort;
            this.width = width;
            this.height = height;
            this.maxFps = maxFps;
            this.bitrateKbps = bitrateKbps;
            this.timeoutMs = Math.max(500, timeoutMs);
            this.inUseMaxRetries = Math.max(0, inUseMaxRetries);
            this.inUseRetryDelayMs = Math.max(0, inUseRetryDelayMs);
            this.passiveVideoOnly = passiveVideoOnly;
        }

        public static Config lanDefaults(int frameRate) {
            int fps = frameRate >= 45 ? 60 : 30;
            return new Config(false, DEFAULT_CTRL_PORT, DEFAULT_SENKUSHA_PORT,
                    DEFAULT_STREAM_PORT, 640, 360, fps, 2000, 3500);
        }
    }

    private final Ps5PairingRecord pairing;
    private final Config config;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean disconnectNotified = new AtomicBoolean(false);
    private final Object sendLock = new Object();
    private final Object ctrlSendLock = new Object();

    private Ps5RpCrypt rpCrypt;
    private long ctrlLocalCounter;
    private long ctrlRemoteCounter;
    private volatile String sessionId;
    private final CountDownLatch sessionIdLatch = new CountDownLatch(1);

    private Socket ctrlSocket;
    private DatagramSocket streamSocket;
    private InetAddress targetAddress;
    private Thread ctrlThread;
    private Thread takionRecvThread;
    private Thread keepaliveThread;

    private int tagLocal;
    private int tagRemote;
    private int seqNumLocal;
    private long keyPosLocal;
    private Ps5GkCrypt gkLocal;
    private Ps5GkCrypt gkRemote;
    private final Ps5GkCrypt.KeyState ctrlDataKeyState = new Ps5GkCrypt.KeyState();
    private Ps5VideoFrameAssembler videoAssembler;
    private int feedbackSeq;

    private volatile boolean bangReceived;
    private volatile boolean streamInfoReceived;
    private final Object stateLock = new Object();
    private byte[] handshakeKey;
    private Ps5EcDh ecdh;
    private String lastError = "";

    public Ps5StreamSession(Ps5PairingRecord pairing, Config config, Listener listener) {
        if (pairing == null || config == null || listener == null) {
            throw new IllegalArgumentException("pairing, config, and listener are required");
        }
        this.pairing = pairing;
        this.config = config;
        this.listener = listener;
    }

    public String lastError() {
        return lastError;
    }

    /**
     * Returns true when the disconnect reason indicates PS5 actively terminated
     * the Remote Play session ("Server shutting down"), which happens both on
     * console power-off/rest mode and when a local controller takes over the same PSN account.
     */
    public static boolean isServerShutdownReason(String reason) {
        return reason != null && reason.toLowerCase(Locale.US).contains("server shutting down");
    }

    /** Connects and completes the Takion v12 STREAMINFO handshake synchronously. */
    public boolean start() {
        if (closed.get()) {
            lastError = "session already closed";
            return false;
        }
        String host = pairing.host();
        if (!LanEndpointValidator.isValidHostInput(host)) {
            lastError = "invalid PS5 host";
            return false;
        }
        try {
            targetAddress = InetAddress.getByName(host);
        } catch (IOException e) {
            lastError = "DNS resolution failed";
            return false;
        }
        if (!LanEndpointValidator.isLanAddress(targetAddress, config.allowLoopback)) {
            lastError = "non-LAN PS5 target rejected";
            return false;
        }

        try {
            byte[] nonce = requestSessionNonce();
            if (nonce == null) {
                close();
                return false;
            }
            rpCrypt = Ps5RpCrypt.forAuth(nonce, pairing.morning());

            if (!openCtrlConnection()) {
                close();
                return false;
            }
            if (!sessionIdLatch.await(config.timeoutMs, TimeUnit.MILLISECONDS)) {
                // Fallback sessionId per ctrl.c:807 if PS5 omits 0x33
                byte[] rand48 = new byte[48];
                random.nextBytes(rand48);
                sessionId = (System.currentTimeMillis() / 1000L) + Ps5Codec.encodeBase64(rand48);
                sendInitialCtrlFeatures();
            }

            if (config.senkushaPort > 0) {
                runOptionalSenkushaProbe();
            }

            if (!connectTakionStream()) {
                close();
                return false;
            }
            return true;
        } catch (Exception e) {
            lastError = "PS5 stream start failed: " + e.getMessage();
            close();
            return false;
        }
    }

    private byte[] requestSessionNonce() throws IOException {
        String req = "GET /sie/ps5/rp/sess/init HTTP/1.1\r\n"
                + "Host: " + pairing.host() + ":" + config.ctrlPort + "\r\n"
                + "User-Agent: remoteplay Windows\r\n"
                + "Connection: close\r\n"
                + "Content-Length: 0\r\n"
                + "RP-Registkey: " + pairing.registKeyNonZeroHex() + "\r\n"
                + "Rp-Version: 1.0\r\n\r\n";
        byte[] reqBytes = req.getBytes(StandardCharsets.US_ASCII);
        for (int attempt = 0; attempt <= config.inUseMaxRetries; attempt++) {
            if (closed.get()) {
                lastError = "session already closed";
                return null;
            }
            try (Socket sock = new Socket()) {
                sock.connect(new InetSocketAddress(targetAddress, config.ctrlPort), config.timeoutMs);
                sock.setSoTimeout(config.timeoutMs);
                sock.getOutputStream().write(reqBytes);
                sock.getOutputStream().flush();

                Ps5PairingClient.Ps5HttpHeader resp =
                        Ps5PairingClient.Ps5HttpHeader.read(sock.getInputStream(), 4096);
                if (resp != null && resp.statusCode == 200) {
                    String nonceB64 = resp.headers.get("rp-nonce");
                    byte[] nonce = Ps5Codec.decodeBase64(nonceB64);
                    if (nonce == null || nonce.length != Ps5RpCrypt.KEY_SIZE) {
                        lastError = "sess/init missing 16-byte RP-Nonce";
                        return null;
                    }
                    return nonce;
                }
                String reason = resp == null ? null : resp.headers.get("rp-application-reason");
                lastError = "sess/init failed: HTTP " + (resp == null ? -1 : resp.statusCode)
                        + (reason != null ? " (" + reason + ")" : "");
                boolean transientInUse = resp != null && resp.statusCode == 403
                        && REASON_IN_USE.equalsIgnoreCase(reason);
                if (!transientInUse || attempt >= config.inUseMaxRetries) {
                    return null;
                }
            }
            if (!waitBeforeRetry(config.inUseRetryDelayMs)) {
                lastError = "session closed during 80108b10 retry";
                return null;
            }
        }
        return null;
    }

    private boolean waitBeforeRetry(int delayMs) {
        if (closed.get()) {
            return false;
        }
        if (delayMs <= 0) {
            return true;
        }
        long deadline = System.currentTimeMillis() + delayMs;
        synchronized (stateLock) {
            while (!closed.get()) {
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0) {
                    return true;
                }
                try {
                    stateLock.wait(rem);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    private boolean openCtrlConnection() throws IOException {
        ctrlLocalCounter = 0;
        ctrlRemoteCounter = 0;

        byte[] did = new byte[32];
        random.nextBytes(did);
        did[0] = 0x00;
        did[1] = 0x18;

        String authB64 = Ps5Codec.encodeBase64(rpCrypt.encrypt(ctrlLocalCounter++, pairing.registKey()));
        String didB64 = Ps5Codec.encodeBase64(rpCrypt.encrypt(ctrlLocalCounter++, did));
        byte[] osBytes = "Win10.0.0\0".getBytes(StandardCharsets.US_ASCII);
        String osB64 = Ps5Codec.encodeBase64(rpCrypt.encrypt(ctrlLocalCounter++, osBytes));
        String bitrateB64 = Ps5Codec.encodeBase64(rpCrypt.encrypt(ctrlLocalCounter++, new byte[4]));
        String streamTypeB64 = Ps5Codec.encodeBase64(
                rpCrypt.encrypt(ctrlLocalCounter++, new byte[]{1, 0, 0, 0})); // 1 = H.264

        String req = "GET /sie/ps5/rp/sess/ctrl HTTP/1.1\r\n"
                + "Host: " + pairing.host() + ":" + config.ctrlPort + "\r\n"
                + "User-Agent: remoteplay Windows\r\n"
                + "Connection: keep-alive\r\n"
                + "Content-Length: 0\r\n"
                + "RP-Auth: " + authB64 + "\r\n"
                + "RP-Version: 1.0\r\n"
                + "RP-Did: " + didB64 + "\r\n"
                + "RP-ControllerType: " + (config.passiveVideoOnly ? "0" : "3") + "\r\n"
                + "RP-ClientType: 11\r\n"
                + "RP-OSType: " + osB64 + "\r\n"
                + "RP-ConPath: 1\r\n"
                + (config.passiveVideoOnly ? "" : "RP-PadProcNo: 3\r\n")
                + "RP-StartBitrate: " + bitrateB64 + "\r\n"
                + "RP-StreamingType: " + streamTypeB64 + "\r\n\r\n";

        ctrlSocket = new Socket();
        ctrlSocket.connect(new InetSocketAddress(targetAddress, config.ctrlPort), config.timeoutMs);
        ctrlSocket.setSoTimeout(config.timeoutMs);
        ctrlSocket.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
        ctrlSocket.getOutputStream().flush();

        Ps5PairingClient.Ps5HttpHeader resp =
                Ps5PairingClient.Ps5HttpHeader.read(ctrlSocket.getInputStream(), 4096);
        if (resp == null || resp.statusCode != 200) {
            String reason = resp == null ? "" : resp.headers.get("rp-application-reason");
            lastError = "sess/ctrl rejected: HTTP " + (resp == null ? -1 : resp.statusCode)
                    + (reason != null && !reason.isEmpty() ? " (" + reason + ")" : "");
            return false;
        }
        String serverTypeB64 = resp.headers.get("rp-server-type");
        if (serverTypeB64 != null) {
            byte[] st = Ps5Codec.decodeBase64(serverTypeB64);
            if (st != null && st.length == 16) {
                rpCrypt.decrypt(ctrlRemoteCounter++, st);
            }
        }

        ctrlSocket.setSoTimeout(1000);
        ctrlThread = new Thread(this::runCtrlLoop, "ps5-ctrl");
        ctrlThread.setDaemon(true);
        ctrlThread.start();
        return true;
    }

    private void runCtrlLoop() {
        try {
            InputStream in = ctrlSocket.getInputStream();
            byte[] hdr = new byte[8];
            while (!closed.get()) {
                int off = 0;
                try {
                    while (off < 8) {
                        int r = in.read(hdr, off, 8 - off);
                        if (r < 0) {
                            notifyDisconnectOnce("PS5 closed control channel");
                            return;
                        }
                        off += r;
                    }
                } catch (SocketTimeoutException timeout) {
                    if (off == 0) {
                        continue;
                    }
                    notifyDisconnectOnce("PS5 control header timeout");
                    return;
                }

                int payloadLen = readBe32(hdr, 0);
                int msgType = readU16(hdr, 4);
                if (payloadLen < 0 || payloadLen > 8192) {
                    notifyDisconnectOnce("PS5 control frame overflow");
                    return;
                }
                byte[] payload = payloadLen > 0
                        ? Ps5PairingClient.readExact(in, payloadLen, null)
                        : new byte[0];
                if (payload == null) {
                    notifyDisconnectOnce("PS5 control payload truncated");
                    return;
                }
                if (payload.length > 0) {
                    payload = rpCrypt.decrypt(ctrlRemoteCounter++, payload);
                }
                handleCtrlMessage(msgType, payload);
            }
        } catch (IOException e) {
            if (!closed.get()) {
                notifyDisconnectOnce("PS5 control error: " + e.getMessage());
            }
        }
    }

    private void handleCtrlMessage(int msgType, byte[] payload) throws IOException {
        if (msgType == 0x33) { // SESSION_ID
            if (sessionId == null && payload.length >= 2) {
                String parsed = new String(payload, 1, payload.length - 1, StandardCharsets.US_ASCII).trim();
                if (!parsed.isEmpty()) {
                    sessionId = parsed;
                    sendInitialCtrlFeatures();
                    sessionIdLatch.countDown();
                }
            }
        } else if (msgType == 0xfe) { // HEARTBEAT_REQ
            sendCtrlMessage(0x1fe, null);
        }
    }

    private void sendInitialCtrlFeatures() throws IOException {
        if (!config.passiveVideoOnly) {
            byte[] micUnmute = new byte[]{0, 1, 1, 89};
            sendCtrlMessage(0x36, micUnmute);
            sendCtrlMessage(0x36, micUnmute);
        }
        sendCtrlMessage(0x910, new byte[]{0, 0, 0, 0});
    }

    private void sendCtrlMessage(int type, byte[] plainPayload) throws IOException {
        synchronized (ctrlSendLock) {
            if (ctrlSocket == null || ctrlSocket.isClosed()) {
                return;
            }
            byte[] enc = (plainPayload != null && plainPayload.length > 0)
                    ? rpCrypt.encrypt(ctrlLocalCounter++, plainPayload)
                    : new byte[0];
            byte[] hdr = new byte[8];
            writeBe32(enc.length, hdr, 0);
            writeBe16(type, hdr, 4);
            OutputStream out = ctrlSocket.getOutputStream();
            out.write(hdr);
            if (enc.length > 0) {
                out.write(enc);
            }
            out.flush();
        }
    }

    /** Best-effort Senkusha handshake on UDP 9297 (falls back silently per session.c:641). */
    private void runOptionalSenkushaProbe() {
        try (DatagramSocket sock = new DatagramSocket()) {
            sock.connect(targetAddress, config.senkushaPort);
            sock.setSoTimeout(500);
            int sTagLocal = random.nextInt() | 1;
            int sSeq = sTagLocal;

            byte[] init = buildTakionInit(sTagLocal, sSeq);
            sock.send(new DatagramPacket(init, init.length));

            byte[] buf = new byte[1500];
            DatagramPacket pkt = new DatagramPacket(buf, buf.length);
            sock.receive(pkt);
            if (pkt.getLength() < 1 + 16 + 16 + 32 || buf[13] != 2) {
                return;
            }
            int sTagRemote = readBe32(buf, 17);
            byte[] cookie = Arrays.copyOfRange(buf, 33, 65);
            byte[] cookieMsg = buildTakionCookie(sTagRemote, cookie);
            sock.send(new DatagramPacket(cookieMsg, cookieMsg.length));
            sock.receive(pkt);

            byte[] verReq = buildUnencryptedData(sTagRemote, sSeq++, 1,
                    TakionProto.encodeSenkushaVersionRequest());
            sock.send(new DatagramPacket(verReq, verReq.length));
            sock.receive(pkt);

            byte[] sBig = buildUnencryptedData(sTagRemote, sSeq++, 1, TakionProto.encodeSenkushaBig());
            sock.send(new DatagramPacket(sBig, sBig.length));
            sock.receive(pkt);

            byte[] disc = buildUnencryptedData(sTagRemote, sSeq, 1,
                    TakionProto.encodeDisconnect("Client Disconnecting"));
            sock.send(new DatagramPacket(disc, disc.length));
        } catch (IOException ignored) {
            // Non-fatal: proceed with MTU=1454, RTT=1ms fallback per chiaki-ng session.c.
        }
    }

    private boolean connectTakionStream() throws IOException, InterruptedException {
        handshakeKey = new byte[16];
        random.nextBytes(handshakeKey);
        ecdh = Ps5EcDh.generate();

        tagLocal = random.nextInt() | 1;
        seqNumLocal = tagLocal;
        tagRemote = 0;
        keyPosLocal = 0;

        streamSocket = new DatagramSocket();
        streamSocket.setReceiveBufferSize(TAKION_A_RWND);
        streamSocket.connect(targetAddress, config.streamPort);
        streamSocket.setSoTimeout(config.timeoutMs);

        if (!performStreamHandshake()) {
            return false;
        }

        streamSocket.setSoTimeout(250);
        takionRecvThread = new Thread(this::runTakionReceiveLoop, "ps5-takion-recv");
        takionRecvThread.setDaemon(true);
        takionRecvThread.start();

        sendBig();

        long deadline = System.currentTimeMillis() + config.timeoutMs;
        synchronized (stateLock) {
            while (!closed.get() && !streamInfoReceived && System.currentTimeMillis() < deadline) {
                long rem = deadline - System.currentTimeMillis();
                if (rem > 0) {
                    stateLock.wait(rem);
                }
            }
        }
        if (!streamInfoReceived) {
            lastError = "Timed out waiting for Takion BANG/STREAMINFO";
            return false;
        }

        keepaliveThread = new Thread(this::runKeepaliveLoop, "ps5-keepalive");
        keepaliveThread.setDaemon(true);
        keepaliveThread.start();
        return true;
    }

    private boolean performStreamHandshake() throws IOException {
        byte[] buf = new byte[1500];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);

        byte[] cookie = null;
        for (int attempt = 0; attempt < 3 && cookie == null; attempt++) {
            byte[] init = buildTakionInit(tagLocal, seqNumLocal);
            streamSocket.send(new DatagramPacket(init, init.length));
            try {
                streamSocket.receive(pkt);
                if (pkt.getLength() >= 65 && buf[0] == 0
                        && readBe32(buf, 1) == tagLocal && buf[13] == 2) {
                    tagRemote = readBe32(buf, 17);
                    cookie = Arrays.copyOfRange(buf, 33, 65);
                }
            } catch (SocketTimeoutException ignored) {
            }
        }
        if (cookie == null || tagRemote == 0) {
            lastError = "Takion INIT_ACK timeout on UDP " + config.streamPort;
            return false;
        }

        for (int attempt = 0; attempt < 3; attempt++) {
            byte[] cookieMsg = buildTakionCookie(tagRemote, cookie);
            streamSocket.send(new DatagramPacket(cookieMsg, cookieMsg.length));
            try {
                streamSocket.receive(pkt);
                if (buf[13] == 2) {
                    streamSocket.receive(pkt);
                }
                if (pkt.getLength() >= 17 && buf[0] == 0
                        && readBe32(buf, 1) == tagLocal && buf[13] == 0x0b) {
                    return true;
                }
            } catch (SocketTimeoutException ignored) {
            }
        }
        lastError = "Takion COOKIE_ACK timeout";
        return false;
    }

    private void sendBig() throws IOException {
        String launchJson = formatLaunchSpecJson();
        byte[] jsonWithNull = new byte[launchJson.length() + 1];
        System.arraycopy(launchJson.getBytes(StandardCharsets.US_ASCII), 0,
                jsonWithNull, 0, launchJson.length());

        byte[] ks = rpCrypt.encrypt(0, new byte[jsonWithNull.length]);
        for (int i = 0; i < jsonWithNull.length; i++) {
            ks[i] ^= jsonWithNull[i];
        }
        String launchB64 = Ps5Codec.encodeBase64(ks);
        byte[] bigPb = TakionProto.encodeBig(
                12,
                sessionId,
                launchB64,
                ecdh.publicKeyUncompressed(),
                ecdh.signPublicKey(handshakeKey));

        int mtu = DEFAULT_MTU - 50;
        int pos = 0;
        int rem = bigPb.length;
        boolean first = true;
        while ((mtu < rem + 26) || (mtu < rem + 25 && !first)) {
            int chunk = first ? (mtu - 26) : (mtu - 25);
            sendTakionDataChunk(0, 1, bigPb, pos, chunk, !first);
            first = false;
            pos += chunk;
            rem -= chunk;
        }
        if (rem > 0) {
            sendTakionDataChunk(1, 1, bigPb, pos, rem, !first);
        }
    }

    private String formatLaunchSpecJson() {
        String controllersJson = config.passiveVideoOnly ? "[]" : "[\"xinput\",\"ds3\",\"ds4\"]";
        return String.format(Locale.US,
                "{\"sessionId\":\"sessionId4321\","
                        + "\"streamResolutions\":[{\"resolution\":{\"width\":%d,\"height\":%d},\"maxFps\":%d,\"score\":10}],"
                        + "\"network\":{\"bwKbpsSent\":%d,\"bwLoss\":0.001000,\"mtu\":%d,\"rtt\":1,\"ports\":[53,2053]},"
                        + "\"slotId\":1,"
                        + "\"appSpecification\":{\"minFps\":30,\"minBandwidth\":0,\"extTitleId\":\"ps3\",\"version\":1,"
                        + "\"timeLimit\":1,\"startTimeout\":100,\"afkTimeout\":100,\"afkTimeoutDisconnect\":100},"
                        + "\"konan\":{\"ps3AccessToken\":\"accessToken\",\"ps3RefreshToken\":\"refreshToken\"},"
                        + "\"requestGameSpecification\":{\"model\":\"bravia_tv\",\"platform\":\"android\","
                        + "\"audioChannels\":\"5.1\",\"language\":\"sp\",\"acceptButton\":\"X\","
                        + "\"connectedControllers\":%s,\"yuvCoefficient\":\"bt601\","
                        + "\"videoEncoderProfile\":\"hw4.1\",\"audioEncoderProfile\":\"audio1\","
                        + "\"adaptiveStreamMode\": \"resize\"},"
                        + "\"userProfile\":{\"onlineId\":\"psnId\",\"npId\":\"npId\",\"region\":\"US\",\"languagesUsed\":[\"en\",\"jp\"]},"
                        + "\"videoCodec\":\"avc\",\"dynamicRange\":\"SDR\",\"handshakeKey\":\"%s\"}",
                config.width, config.height, config.maxFps, config.bitrateKbps,
                DEFAULT_MTU, controllersJson, Ps5Codec.encodeBase64(handshakeKey));
    }

    private void runTakionReceiveLoop() {
        byte[] buf = new byte[2048];
        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
        ByteArrayOutputStream postponedVideo = new ByteArrayOutputStream();
        try {
            while (!closed.get()) {
                try {
                    streamSocket.receive(pkt);
                } catch (SocketTimeoutException timeout) {
                    continue;
                }
                int len = pkt.getLength();
                if (len <= 0) {
                    continue;
                }
                int baseType = buf[0] & 0x0f;
                if (baseType == 0) { // CONTROL
                    handleControlDatagram(buf, len);
                } else if (baseType == 2) { // VIDEO
                    Ps5VideoFrameAssembler assembler = this.videoAssembler;
                    if (assembler != null) {
                        assembler.onVideoDatagram(buf, len);
                    } else if (postponedVideo.size() < 8192) {
                        // Ignore or drop early pre-BANG packets safely
                        postponedVideo.reset();
                    }
                }
                // Audio (baseType == 3) is intentionally ignored — ambient light sync needs video only.
            }
        } catch (IOException e) {
            if (!closed.get()) {
                notifyDisconnectOnce("PS5 stream UDP closed: " + e.getMessage());
            }
        }
    }

    private void handleControlDatagram(byte[] buf, int len) throws IOException {
        if (len < 17 || readBe32(buf, 1) != tagLocal) {
            return;
        }
        Ps5GkCrypt remote = this.gkRemote;
        if (remote != null) {
            int kpLow = readBe32(buf, 9);
            long kp = ctrlDataKeyState.requestPos(kpLow, false);
            byte[] wireMac = Arrays.copyOfRange(buf, 5, 9);
            byte[] aad = Arrays.copyOf(buf, len);
            Arrays.fill(aad, 5, 13, (byte) 0);
            byte[] expMac = remote.gmac(kp, aad, 0, len);
            if (!MessageDigest.isEqual(wireMac, expMac)) {
                return;
            }
            ctrlDataKeyState.commit(kp);
        }

        int chunkType = buf[13] & 0xff;
        int payloadLenWithHdr = readU16(buf, 15);
        if (payloadLenWithHdr < 4 || 13 + payloadLenWithHdr > len) {
            return;
        }
        int payloadLen = payloadLenWithHdr - 4;
        if (chunkType != 0 || payloadLen < 9) { // Only DATA chunks need protobuf handling
            return;
        }

        int remoteSeq = readBe32(buf, 17);
        int dataType = buf[25] & 0xff;
        sendTakionDataAck(remoteSeq);

        if (dataType != 0) { // Non-protobuf (rumble / pad_info / trigger_effects)
            return;
        }
        TakionProto.DecodedMessage msg = TakionProto.decode(buf, 26, payloadLen - 9);
        if (msg == null) {
            return;
        }

        if (msg.type == TakionProto.TYPE_BANG && !bangReceived) {
            if (!msg.versionAccepted || msg.ecdhPubKey == null || msg.ecdhSig == null) {
                lastError = "PS5 rejected BIG parameters";
                notifyDisconnectOnce(lastError);
                return;
            }
            byte[] secret = ecdh.deriveSecret(msg.ecdhPubKey, handshakeKey, msg.ecdhSig);
            if (secret == null) {
                lastError = "PS5 BANG ECDH signature verification failed";
                notifyDisconnectOnce(lastError);
                return;
            }
            synchronized (sendLock) {
                gkLocal = new Ps5GkCrypt(2, handshakeKey, secret);
                gkRemote = new Ps5GkCrypt(3, handshakeKey, secret);
            }
            videoAssembler = new Ps5VideoFrameAssembler(gkRemote, new Ps5VideoFrameAssembler.Listener() {
                @Override
                public void onVideoConfig(int width, int height, byte[] codecHeader) {
                    listener.onVideoConfig(width, height, codecHeader);
                }

                @Override
                public void onAccessUnit(int frameIndex, byte[] data, int length) {
                    listener.onVideoAccessUnit(frameIndex, data, length);
                }

                @Override
                public void onNeedIdr() {
                    try {
                        byte[] idr = TakionProto.encodeIdrRequest();
                        sendTakionDataChunk(1, 2, idr, 0, idr.length, false);
                    } catch (IOException ignored) {
                    }
                }
            });
            synchronized (stateLock) {
                bangReceived = true;
                stateLock.notifyAll();
            }
        } else if (msg.type == TakionProto.TYPE_STREAMINFO && bangReceived && !streamInfoReceived) {
            videoAssembler.setProfiles(msg.resolutions);
            byte[] ack = TakionProto.encodeStreamInfoAck();
            sendTakionDataChunk(1, 9, ack, 0, ack.length, false);
            if (!config.passiveVideoOnly) {
                byte[] ctrlConn = TakionProto.encodeControllerConnection(false);
                sendTakionDataChunk(1, 1, ctrlConn, 0, ctrlConn.length, false);
                byte[] micInfo = TakionProto.encodeMicrophoneStreamInfo();
                sendTakionDataChunk(1, 1, micInfo, 0, micInfo.length, false);
            }
            synchronized (stateLock) {
                streamInfoReceived = true;
                stateLock.notifyAll();
            }
        } else if (msg.type == TakionProto.TYPE_DISCONNECT) {
            notifyDisconnectOnce("PS5 disconnected: " + msg.disconnectReason);
        }
    }

    private void runKeepaliveLoop() {
        int ticks = 0;
        while (!closed.get()) {
            try {
                Thread.sleep(200);
                if (closed.get()) {
                    break;
                }
                sendCongestionReport();
                if (!config.passiveVideoOnly) {
                    sendIdleFeedbackState();
                }
                ticks++;
                if (ticks % 5 == 0) {
                    byte[] hb = TakionProto.encodeHeartbeat();
                    sendTakionDataChunk(1, 1, hb, 0, hb.length, false);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (IOException ignored) {
                if (!closed.get()) {
                    notifyDisconnectOnce("PS5 keepalive send failed");
                }
                break;
            }
        }
    }

    private void sendTakionDataChunk(int flags, int channel, byte[] data, int off, int len,
                                     boolean continuation) throws IOException {
        synchronized (sendLock) {
            if (streamSocket == null || streamSocket.isClosed()) {
                return;
            }
            long kp = advanceLocalKeyPos(len);
            int subHdr = continuation ? 8 : 9;
            byte[] pkt = new byte[1 + 16 + subHdr + len];
            pkt[0] = 0x00;
            writeTakionMessageHeader(pkt, 1, tagRemote, (int) kp, 0, flags, subHdr + len);
            writeBe32(seqNumLocal++, pkt, 17);
            writeBe16(channel, pkt, 21);
            if (!continuation) {
                pkt[25] = 0;
                System.arraycopy(data, off, pkt, 26, len);
            } else {
                System.arraycopy(data, off, pkt, 25, len);
            }
            signControlPacket(pkt, kp);
            streamSocket.send(new DatagramPacket(pkt, pkt.length));
        }
    }

    private void sendTakionDataAck(int cumulativeSeq) throws IOException {
        synchronized (sendLock) {
            if (streamSocket == null || streamSocket.isClosed()) {
                return;
            }
            byte[] pkt = new byte[1 + 16 + 12];
            long kp = advanceLocalKeyPos(pkt.length);
            pkt[0] = 0x00;
            writeTakionMessageHeader(pkt, 1, tagRemote, (int) kp, 3, 0, 12);
            writeBe32(cumulativeSeq, pkt, 17);
            writeBe32(TAKION_A_RWND, pkt, 21);
            signControlPacket(pkt, kp);
            streamSocket.send(new DatagramPacket(pkt, pkt.length));
        }
    }

    private void sendCongestionReport() throws IOException {
        Ps5VideoFrameAssembler assembler = this.videoAssembler;
        if (assembler == null) {
            return;
        }
        int received = assembler.consumeReceivedCount();
        int lost = assembler.consumeLostCount();
        synchronized (sendLock) {
            if (streamSocket == null || streamSocket.isClosed() || gkLocal == null) {
                return;
            }
            long kp = advanceLocalKeyPos(0x0f);
            byte[] pkt = new byte[0x0f];
            pkt[0] = 0x05; // CONGESTION
            writeBe16(0, pkt, 1);
            writeBe16(received, pkt, 3);
            writeBe16(lost, pkt, 5);
            writeBe32((int) kp, pkt, 11);

            byte[] aad = Arrays.copyOf(pkt, pkt.length);
            Arrays.fill(aad, 7, 15, (byte) 0);
            byte[] mac = gkLocal.gmac(kp, aad, 0, aad.length);
            System.arraycopy(mac, 0, pkt, 7, 4);
            streamSocket.send(new DatagramPacket(pkt, pkt.length));
        }
    }

    private void sendIdleFeedbackState() throws IOException {
        synchronized (sendLock) {
            if (streamSocket == null || streamSocket.isClosed() || gkLocal == null) {
                return;
            }
            byte[] pkt = new byte[0x0c + 0x1c];
            pkt[0] = 0x06; // FEEDBACK_STATE
            writeBe16(feedbackSeq++ & 0xffff, pkt, 1);
            pkt[3] = 0;

            // Neutral v12 feedback state (zero sticks/buttons, neutral gyro/accel/quat)
            int sOff = 0x0c;
            pkt[sOff] = (byte) 0xa0;
            for (int i = 0; i < 6; i++) {
                pkt[sOff + 1 + i * 2] = (byte) 0xff;
                pkt[sOff + 2 + i * 2] = (byte) 0x7f;
            }
            int qc = (3 << 1) | (0xff << 3) | (0xff << 12) | (0xff << 21);
            pkt[sOff + 0x0d] = (byte) qc;
            pkt[sOff + 0x0e] = (byte) (qc >>> 8);
            pkt[sOff + 0x0f] = (byte) (qc >>> 16);
            pkt[sOff + 0x10] = (byte) (qc >>> 24);
            pkt[sOff + 0x1b] = 0x01;

            long kp = advanceLocalKeyPos(0x1c + Ps5GkCrypt.BLOCK_SIZE);
            gkLocal.cryptInPlace(kp + Ps5GkCrypt.BLOCK_SIZE, pkt, 0x0c, 0x1c);
            writeBe32((int) kp, pkt, 4);
            byte[] mac = gkLocal.gmac(kp, pkt, 0, pkt.length);
            System.arraycopy(mac, 0, pkt, 8, 4);
            streamSocket.send(new DatagramPacket(pkt, pkt.length));
        }
    }

    private long advanceLocalKeyPos(int dataSize) {
        int padded = dataSize + (dataSize % Ps5GkCrypt.BLOCK_SIZE);
        if (gkLocal == null) {
            return 0;
        }
        long cur = keyPosLocal;
        keyPosLocal = cur + padded;
        return cur;
    }

    private void signControlPacket(byte[] pkt, long keyPos) {
        if (gkLocal == null) {
            return;
        }
        byte[] aad = Arrays.copyOf(pkt, pkt.length);
        Arrays.fill(aad, 5, 13, (byte) 0);
        byte[] mac = gkLocal.gmac(keyPos, aad, 0, aad.length);
        System.arraycopy(mac, 0, pkt, 5, 4);
    }

    private void notifyDisconnectOnce(String reason) {
        if (disconnectNotified.compareAndSet(false, true)) {
            synchronized (stateLock) {
                stateLock.notifyAll();
            }
            listener.onDisconnected(reason);
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            byte[] disc = TakionProto.encodeDisconnect("Client Disconnecting");
            sendTakionDataChunk(1, 1, disc, 0, disc.length, false);
        } catch (Exception ignored) {
        }
        synchronized (stateLock) {
            stateLock.notifyAll();
        }
        if (streamSocket != null) {
            streamSocket.close();
        }
        if (ctrlSocket != null) {
            try {
                ctrlSocket.close();
            } catch (IOException ignored) {
            }
        }
        joinQuietly(keepaliveThread);
        joinQuietly(takionRecvThread);
        joinQuietly(ctrlThread);
    }

    private static void joinQuietly(Thread thread) {
        if (thread != null && thread != Thread.currentThread()) {
            thread.interrupt();
            try {
                thread.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static byte[] buildTakionInit(int tagLocal, int initialSeq) {
        byte[] msg = new byte[1 + 16 + 16];
        msg[0] = 0x00;
        writeTakionMessageHeader(msg, 1, 0, 0, 1, 0, 16);
        writeBe32(tagLocal, msg, 17);
        writeBe32(TAKION_A_RWND, msg, 21);
        writeBe16(TAKION_STREAMS, msg, 25);
        writeBe16(TAKION_STREAMS, msg, 27);
        writeBe32(initialSeq, msg, 29);
        return msg;
    }

    private static byte[] buildTakionCookie(int tagRemote, byte[] cookie32) {
        byte[] msg = new byte[1 + 16 + 32];
        msg[0] = 0x00;
        writeTakionMessageHeader(msg, 1, tagRemote, 0, 0x0a, 0, 32);
        System.arraycopy(cookie32, 0, msg, 17, 32);
        return msg;
    }

    private static byte[] buildUnencryptedData(int tagRemote, int seq, int channel, byte[] pb) {
        byte[] pkt = new byte[1 + 16 + 9 + pb.length];
        pkt[0] = 0x00;
        writeTakionMessageHeader(pkt, 1, tagRemote, 0, 0, 1, 9 + pb.length);
        writeBe32(seq, pkt, 17);
        writeBe16(channel, pkt, 21);
        pkt[25] = 0;
        System.arraycopy(pb, 0, pkt, 26, pb.length);
        return pkt;
    }

    private static void writeTakionMessageHeader(byte[] buf, int off, int tag, int keyPos,
                                                 int chunkType, int chunkFlags, int payloadLen) {
        writeBe32(tag, buf, off);
        Arrays.fill(buf, off + 4, off + 8, (byte) 0);
        writeBe32(keyPos, buf, off + 8);
        buf[off + 12] = (byte) chunkType;
        buf[off + 13] = (byte) chunkFlags;
        writeBe16(payloadLen + 4, buf, off + 14);
    }

    private static int readU16(byte[] b, int off) {
        return ((b[off] & 0xff) << 8) | (b[off + 1] & 0xff);
    }

    private static int readBe32(byte[] b, int off) {
        return ((b[off] & 0xff) << 24)
                | ((b[off + 1] & 0xff) << 16)
                | ((b[off + 2] & 0xff) << 8)
                | (b[off + 3] & 0xff);
    }

    private static void writeBe16(int v, byte[] b, int off) {
        b[off] = (byte) (v >>> 8);
        b[off + 1] = (byte) v;
    }

    private static void writeBe32(int v, byte[] b, int off) {
        b[off] = (byte) (v >>> 24);
        b[off + 1] = (byte) (v >>> 16);
        b[off + 2] = (byte) (v >>> 8);
        b[off + 3] = (byte) v;
    }
}
