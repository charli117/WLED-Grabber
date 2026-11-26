package com.abrenoch.wledgrabber.common.network.ps5;

import org.junit.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class Ps5StreamSessionTest {

    @Test
    public void fullSessionHandshakeInitCtrlTakionBigBangStreamInfoDeliversDecryptedH264() throws Exception {
        byte[] registKey = new byte[16];
        System.arraycopy("12345678".getBytes(StandardCharsets.US_ASCII), 0, registKey, 0, 8);
        byte[] morning = new byte[16];
        for (int i = 0; i < 16; i++) {
            morning[i] = (byte) (0x41 + i);
        }
        Ps5PairingRecord pairing = new Ps5PairingRecord(
                "BC33296DB6A9", "PS5-Charlie", "127.0.0.1", "bc33296db6a9", registKey, morning);

        byte[] nonce = Ps5Codec.decodeHex("98112233445566a48899aabbccddeeff");
        Ps5RpCrypt serverRpCrypt = Ps5RpCrypt.forAuth(nonce, morning);

        byte[] spsPps = new byte[]{0, 0, 0, 1, 0x67, 0x42, 0, 0x1e, 0, 0, 0, 1, 0x68, (byte) 0xce, 0x3c, (byte) 0x80};
        byte[] idrNal = new byte[]{0, 0, 0, 1, 0x65, (byte) 0x88, (byte) 0x84, 0x21, 0x33, 0x44};

        CountDownLatch gotConfig = new CountDownLatch(1);
        CountDownLatch gotFrame = new CountDownLatch(1);
        CountDownLatch gotCtrlHeartbeatRep = new CountDownLatch(1);
        AtomicReference<byte[]> receivedHeader = new AtomicReference<>();
        AtomicReference<byte[]> receivedFrame = new AtomicReference<>();
        AtomicReference<String> decodedLaunchSpec = new AtomicReference<>();
        AtomicBoolean streamInfoAckVerified = new AtomicBoolean(false);

        try (ServerSocket tcpServer = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
             DatagramSocket udpStream = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            int tcpPort = tcpServer.getLocalPort();
            int streamPort = udpStream.getLocalPort();

            Thread tcpMock = new Thread(() -> {
                try {
                    // Connection 1: /sie/ps5/rp/sess/init
                    try (Socket initConn = tcpServer.accept()) {
                        String req = readHttpRequestHeaders(initConn.getInputStream());
                        assertTrue(req.startsWith("GET /sie/ps5/rp/sess/init HTTP/1.1"));
                        String resp = "HTTP/1.1 200 OK\r\n"
                                + "RP-Nonce: " + Ps5Codec.encodeBase64(nonce) + "\r\n\r\n";
                        initConn.getOutputStream().write(resp.getBytes(StandardCharsets.US_ASCII));
                        initConn.getOutputStream().flush();
                    }

                    // Connection 2: /sie/ps5/rp/sess/ctrl
                    try (Socket ctrlConn = tcpServer.accept()) {
                        InputStream in = ctrlConn.getInputStream();
                        OutputStream out = ctrlConn.getOutputStream();
                        String ctrlReq = readHttpRequestHeaders(in);
                        assertTrue(ctrlReq.startsWith("GET /sie/ps5/rp/sess/ctrl HTTP/1.1"));

                        byte[] serverType = new byte[16];
                        serverType[0] = 2; // PS5
                        byte[] serverTypeEnc = serverRpCrypt.encrypt(0, serverType);
                        String resp = "HTTP/1.1 200 OK\r\n"
                                + "RP-Server-Type: " + Ps5Codec.encodeBase64(serverTypeEnc) + "\r\n\r\n";
                        out.write(resp.getBytes(StandardCharsets.US_ASCII));

                        // Send 0x33 SESSION_ID (encrypted at counter=1!)
                        String sessionId = "sessionAlphaNumeric1234567890ABCD";
                        byte[] sessRaw = new byte[1 + sessionId.length()];
                        sessRaw[0] = 0x4a;
                        System.arraycopy(sessionId.getBytes(StandardCharsets.US_ASCII), 0,
                                sessRaw, 1, sessionId.length());
                        byte[] sessEnc = serverRpCrypt.encrypt(1, sessRaw);
                        writeCtrlFrame(out, 0x33, sessEnc);

                        // Send 0xfe HEARTBEAT_REQ (empty payload)
                        writeCtrlFrame(out, 0xfe, new byte[0]);
                        out.flush();

                        // Read client's framed ctrl messages until we see 0x1fe HEARTBEAT_REP
                        ctrlConn.setSoTimeout(3000);
                        while (true) {
                            byte[] hdr = Ps5PairingClient.readExact(in, 8, null);
                            if (hdr == null) {
                                break;
                            }
                            int len = ((hdr[0] & 0xff) << 24) | ((hdr[1] & 0xff) << 16)
                                    | ((hdr[2] & 0xff) << 8) | (hdr[3] & 0xff);
                            int type = ((hdr[4] & 0xff) << 8) | (hdr[5] & 0xff);
                            if (len > 0) {
                                Ps5PairingClient.readExact(in, len, null);
                            }
                            if (type == 0x1fe) {
                                gotCtrlHeartbeatRep.countDown();
                                break;
                            }
                        }
                        // Keep socket open briefly while stream runs
                        Thread.sleep(500);
                    }
                } catch (Exception ignored) {
                }
            }, "mock-ps5-tcp");
            tcpMock.setDaemon(true);
            tcpMock.start();

            Thread udpMock = new Thread(() -> {
                try {
                    udpStream.setSoTimeout(3000);
                    byte[] buf = new byte[2048];
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);

                    // 1. Expect Takion INIT
                    udpStream.receive(pkt);
                    int clientTag = readBe32(buf, 1 + 0x10);
                    int serverTag = 0x55667788;
                    int serverSeq = serverTag;
                    byte[] cookie = new byte[32];
                    Arrays.fill(cookie, (byte) 0xab);

                    byte[] initAck = new byte[1 + 0x10 + 0x10 + 32];
                    initAck[0] = 0x00;
                    writeTakionHeader(initAck, 1, clientTag, 0, 2, 0, 0x10 + 32);
                    writeBe32(serverTag, initAck, 17);
                    writeBe32(0x19000, initAck, 21);
                    writeBe16(0x64, initAck, 25);
                    writeBe16(0x64, initAck, 27);
                    writeBe32(serverSeq, initAck, 29);
                    System.arraycopy(cookie, 0, initAck, 33, 32);
                    udpStream.send(new DatagramPacket(initAck, initAck.length,
                            pkt.getAddress(), pkt.getPort()));

                    // 2. Expect Takion COOKIE
                    udpStream.receive(pkt);
                    byte[] cookieAck = new byte[1 + 0x10];
                    cookieAck[0] = 0x00;
                    writeTakionHeader(cookieAck, 1, clientTag, 0, 0x0b, 0, 0);
                    udpStream.send(new DatagramPacket(cookieAck, cookieAck.length,
                            pkt.getAddress(), pkt.getPort()));

                    // 3. Receive BIG (1 or more DATA / DATA_CONT chunks until flags == 1)
                    java.io.ByteArrayOutputStream bigReassembled = new java.io.ByteArrayOutputStream();
                    boolean firstChunk = true;
                    int lastClientSeq = 0;
                    while (true) {
                        udpStream.receive(pkt);
                        if ((buf[0] & 0x0f) != 0 || buf[13] != 0) {
                            continue;
                        }
                        int flags = buf[14] & 0xff;
                        lastClientSeq = readBe32(buf, 17);
                        int hdrSkip = firstChunk ? (1 + 16 + 9) : (1 + 16 + 8);
                        bigReassembled.write(buf, hdrSkip, pkt.getLength() - hdrSkip);
                        firstChunk = false;
                        if (flags == 1) {
                            break;
                        }
                    }

                    // Parse BIG protobuf & decrypt launch_spec to extract handshakeKey!
                    byte[] bigBytes = bigReassembled.toByteArray();
                    String launchB64 = extractBigStringField(bigBytes, 3);
                    byte[] clientPub = extractBigBytesField(bigBytes, 5);
                    byte[] clientSig = extractBigBytesField(bigBytes, 6);
                    byte[] encLaunch = Ps5Codec.decodeBase64(launchB64);
                    byte[] ksZeros = serverRpCrypt.encrypt(0, new byte[encLaunch.length]);
                    for (int i = 0; i < encLaunch.length; i++) {
                        encLaunch[i] ^= ksZeros[i];
                    }
                    String launchJson = new String(encLaunch, 0, encLaunch.length - 1, StandardCharsets.UTF_8);
                    decodedLaunchSpec.set(launchJson);

                    String hsPrefix = "\"handshakeKey\":\"";
                    int hsIdx = launchJson.indexOf(hsPrefix) + hsPrefix.length();
                    int hsEnd = launchJson.indexOf('"', hsIdx);
                    byte[] handshakeKey = Ps5Codec.decodeBase64(launchJson.substring(hsIdx, hsEnd));

                    Ps5EcDh serverEcdh = Ps5EcDh.generate();
                    byte[] sharedSecret = serverEcdh.deriveSecret(clientPub, handshakeKey, clientSig);
                    assertNotNull(sharedSecret);

                    // Send BANG (unencrypted before GKCrypt is active)
                    byte[] bangPb = TakionProto.encodeBangForTest(12, true, true,
                            "sessionAlphaNumeric1234567890ABCD",
                            serverEcdh.publicKeyUncompressed(),
                            serverEcdh.signPublicKey(handshakeKey));
                    byte[] bangPkt = buildServerDataPacket(clientTag, serverSeq++, 1, bangPb, null, 0);
                    udpStream.send(new DatagramPacket(bangPkt, bangPkt.length,
                            pkt.getAddress(), pkt.getPort()));

                    // Initialize server GKCrypt (server sends with index 3, receives client index 2)
                    Ps5GkCrypt serverSendCrypt = new Ps5GkCrypt(3, handshakeKey, sharedSecret);
                    Ps5GkCrypt serverRecvCrypt = new Ps5GkCrypt(2, handshakeKey, sharedSecret);

                    // Send STREAMINFO signed with serverSendCrypt!
                    byte[] siPb = TakionProto.encodeStreamInfoForTest(640, 360, spsPps);
                    byte[] siPkt = buildServerDataPacket(clientTag, serverSeq++, 1, siPb,
                            serverSendCrypt, 0);
                    udpStream.send(new DatagramPacket(siPkt, siPkt.length,
                            pkt.getAddress(), pkt.getPort()));

                    // Verify client sends a valid GMAC-authenticated control packet (STREAMINFOACK)
                    while (!streamInfoAckVerified.get()) {
                        udpStream.receive(pkt);
                        if ((buf[0] & 0x0f) == 0 && buf[13] == 0) { // DATA chunk from client
                            int kp = readBe32(buf, 9);
                            byte[] wireMac = Arrays.copyOfRange(buf, 5, 9);
                            byte[] check = Arrays.copyOf(buf, pkt.getLength());
                            Arrays.fill(check, 5, 9, (byte) 0);
                            Arrays.fill(check, 9, 13, (byte) 0);
                            byte[] expMac = serverRecvCrypt.gmac(kp, check, 0, check.length);
                            if (Arrays.equals(wireMac, expMac)) {
                                streamInfoAckVerified.set(true);
                            }
                        }
                    }

                    // Send 1 encrypted video frame (1 source unit + 1 dummy fec count -> 1 unit total)
                    byte[] unit0 = new byte[2 + idrNal.length];
                    unit0[0] = 0;
                    unit0[1] = 0;
                    System.arraycopy(idrNal, 0, unit0, 2, idrNal.length);
                    byte[] videoPkt = Ps5VideoFrameAssembler.buildSignedVideoPacketForTest(
                            serverSendCrypt, 1, 1, 0, 1, 0, 0, 0x200, unit0);
                    udpStream.send(new DatagramPacket(videoPkt, videoPkt.length,
                            pkt.getAddress(), pkt.getPort()));
                } catch (Exception ignored) {
                }
            }, "mock-ps5-takion");
            udpMock.setDaemon(true);
            udpMock.start();

            Ps5StreamSession.Config cfg = new Ps5StreamSession.Config(
                    true, tcpPort, 0, streamPort, 640, 360, 30, 2000, 2500);
            try (Ps5StreamSession session = new Ps5StreamSession(pairing, cfg, new Ps5StreamSession.Listener() {
                @Override
                public void onVideoConfig(int width, int height, byte[] codecHeader) {
                    receivedHeader.set(codecHeader);
                    gotConfig.countDown();
                }

                @Override
                public void onVideoAccessUnit(int frameIndex, byte[] data, int length) {
                    receivedFrame.set(Arrays.copyOf(data, length));
                    gotFrame.countDown();
                }

                @Override
                public void onDisconnected(String reason) {
                }
            })) {
                assertTrue(session.start());
                assertTrue("Timed out waiting for ctrl heartbeat reply",
                        gotCtrlHeartbeatRep.await(3, TimeUnit.SECONDS));
                assertTrue("Timed out waiting for SPS/PPS",
                        gotConfig.await(3, TimeUnit.SECONDS));
                assertTrue("Timed out waiting for H.264 access unit",
                        gotFrame.await(3, TimeUnit.SECONDS));
                assertTrue("Expected GMAC-verified STREAMINFOACK", streamInfoAckVerified.get());
                assertNotNull(decodedLaunchSpec.get());
                assertTrue(decodedLaunchSpec.get().contains("\"width\":640"));
                assertTrue(decodedLaunchSpec.get().contains("\"videoCodec\":\"avc\""));
                assertArrayEquals(spsPps, receivedHeader.get());
                assertArrayEquals(idrNal, receivedFrame.get());
            }
        }
    }

    @Test
    public void sessInitRetriesTransientInUse403UntilSlotIsReleased() throws Exception {
        byte[] registKey = new byte[16];
        System.arraycopy("12345678".getBytes(StandardCharsets.US_ASCII), 0, registKey, 0, 8);
        byte[] morning = new byte[16];
        for (int i = 0; i < 16; i++) {
            morning[i] = (byte) (0x41 + i);
        }
        Ps5PairingRecord pairing = new Ps5PairingRecord(
                "BC33296DB6A9", "PS5-Charlie", "127.0.0.1", "bc33296db6a9", registKey, morning);

        byte[] nonce = Ps5Codec.decodeHex("98112233445566a48899aabbccddeeff");
        Ps5RpCrypt serverRpCrypt = Ps5RpCrypt.forAuth(nonce, morning);
        byte[] spsPps = new byte[]{0, 0, 0, 1, 0x67, 0x42, 0, 0x1e, 0, 0, 0, 1, 0x68, (byte) 0xce, 0x3c, (byte) 0x80};
        AtomicInteger initAttempts = new AtomicInteger();

        try (ServerSocket tcpServer = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
             DatagramSocket udpStream = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            int tcpPort = tcpServer.getLocalPort();
            int streamPort = udpStream.getLocalPort();

            Thread tcpMock = new Thread(() -> {
                try {
                    // Reject first 2 sess/init attempts with 403 IN_USE (80108b10), succeed on 3rd
                    for (int attempt = 1; attempt <= 3; attempt++) {
                        try (Socket initConn = tcpServer.accept()) {
                            readHttpRequestHeaders(initConn.getInputStream());
                            initAttempts.incrementAndGet();
                            String resp = attempt < 3
                                    ? "HTTP/1.1 403 Forbidden\r\nRP-Application-Reason: 80108b10\r\n\r\n"
                                    : "HTTP/1.1 200 OK\r\nRP-Nonce: " + Ps5Codec.encodeBase64(nonce) + "\r\n\r\n";
                            initConn.getOutputStream().write(resp.getBytes(StandardCharsets.US_ASCII));
                            initConn.getOutputStream().flush();
                        }
                    }
                    // Accept sess/ctrl
                    try (Socket ctrlConn = tcpServer.accept()) {
                        InputStream in = ctrlConn.getInputStream();
                        OutputStream out = ctrlConn.getOutputStream();
                        readHttpRequestHeaders(in);
                        byte[] serverType = new byte[16];
                        serverType[0] = 2;
                        String resp = "HTTP/1.1 200 OK\r\nRP-Server-Type: "
                                + Ps5Codec.encodeBase64(serverRpCrypt.encrypt(0, serverType)) + "\r\n\r\n";
                        out.write(resp.getBytes(StandardCharsets.US_ASCII));
                        String sessionId = "sessionRetry1234567890ABCD";
                        byte[] sessRaw = new byte[1 + sessionId.length()];
                        sessRaw[0] = 0x4a;
                        System.arraycopy(sessionId.getBytes(StandardCharsets.US_ASCII), 0,
                                sessRaw, 1, sessionId.length());
                        writeCtrlFrame(out, 0x33, serverRpCrypt.encrypt(1, sessRaw));
                        out.flush();
                        Thread.sleep(500);
                    }
                } catch (Exception ignored) {
                }
            }, "mock-ps5-retry-tcp");
            tcpMock.setDaemon(true);
            tcpMock.start();

            Thread udpMock = new Thread(() -> {
                try {
                    udpStream.setSoTimeout(3000);
                    byte[] buf = new byte[2048];
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);

                    udpStream.receive(pkt);
                    int clientTag = readBe32(buf, 1 + 0x10);
                    int serverTag = 0x22334455;
                    int serverSeq = serverTag;
                    byte[] cookie = new byte[32];
                    Arrays.fill(cookie, (byte) 0x5a);

                    byte[] initAck = new byte[1 + 0x10 + 0x10 + 32];
                    initAck[0] = 0x00;
                    writeTakionHeader(initAck, 1, clientTag, 0, 2, 0, 0x10 + 32);
                    writeBe32(serverTag, initAck, 17);
                    writeBe32(0x19000, initAck, 21);
                    writeBe16(0x64, initAck, 25);
                    writeBe16(0x64, initAck, 27);
                    writeBe32(serverSeq, initAck, 29);
                    System.arraycopy(cookie, 0, initAck, 33, 32);
                    udpStream.send(new DatagramPacket(initAck, initAck.length,
                            pkt.getAddress(), pkt.getPort()));

                    udpStream.receive(pkt);
                    byte[] cookieAck = new byte[1 + 0x10];
                    cookieAck[0] = 0x00;
                    writeTakionHeader(cookieAck, 1, clientTag, 0, 0x0b, 0, 0);
                    udpStream.send(new DatagramPacket(cookieAck, cookieAck.length,
                            pkt.getAddress(), pkt.getPort()));

                    java.io.ByteArrayOutputStream bigReassembled = new java.io.ByteArrayOutputStream();
                    boolean firstChunk = true;
                    while (true) {
                        udpStream.receive(pkt);
                        if ((buf[0] & 0x0f) != 0 || buf[13] != 0) {
                            continue;
                        }
                        int flags = buf[14] & 0xff;
                        int hdrSkip = firstChunk ? (1 + 16 + 9) : (1 + 16 + 8);
                        bigReassembled.write(buf, hdrSkip, pkt.getLength() - hdrSkip);
                        firstChunk = false;
                        if (flags == 1) {
                            break;
                        }
                    }

                    byte[] bigBytes = bigReassembled.toByteArray();
                    String launchB64 = extractBigStringField(bigBytes, 3);
                    byte[] clientPub = extractBigBytesField(bigBytes, 5);
                    byte[] clientSig = extractBigBytesField(bigBytes, 6);
                    byte[] encLaunch = Ps5Codec.decodeBase64(launchB64);
                    byte[] ksZeros = serverRpCrypt.encrypt(0, new byte[encLaunch.length]);
                    for (int i = 0; i < encLaunch.length; i++) {
                        encLaunch[i] ^= ksZeros[i];
                    }
                    String launchJson = new String(encLaunch, 0, encLaunch.length - 1, StandardCharsets.UTF_8);
                    String hsPrefix = "\"handshakeKey\":\"";
                    int hsIdx = launchJson.indexOf(hsPrefix) + hsPrefix.length();
                    byte[] handshakeKey = Ps5Codec.decodeBase64(
                            launchJson.substring(hsIdx, launchJson.indexOf('"', hsIdx)));

                    Ps5EcDh serverEcdh = Ps5EcDh.generate();
                    byte[] sharedSecret = serverEcdh.deriveSecret(clientPub, handshakeKey, clientSig);
                    byte[] bangPb = TakionProto.encodeBangForTest(12, true, true,
                            "sessionRetry1234567890ABCD",
                            serverEcdh.publicKeyUncompressed(),
                            serverEcdh.signPublicKey(handshakeKey));
                    byte[] bangPkt = buildServerDataPacket(clientTag, serverSeq++, 1, bangPb, null, 0);
                    udpStream.send(new DatagramPacket(bangPkt, bangPkt.length,
                            pkt.getAddress(), pkt.getPort()));

                    Ps5GkCrypt serverSendCrypt = new Ps5GkCrypt(3, handshakeKey, sharedSecret);
                    byte[] siPb = TakionProto.encodeStreamInfoForTest(640, 360, spsPps);
                    byte[] siPkt = buildServerDataPacket(clientTag, serverSeq++, 1, siPb,
                            serverSendCrypt, 0);
                    udpStream.send(new DatagramPacket(siPkt, siPkt.length,
                            pkt.getAddress(), pkt.getPort()));
                } catch (Exception ignored) {
                }
            }, "mock-ps5-retry-udp");
            udpMock.setDaemon(true);
            udpMock.start();

            Ps5StreamSession.Config cfg = new Ps5StreamSession.Config(
                    true, tcpPort, 0, streamPort, 640, 360, 30, 2000, 2500, 3, 25);
            try (Ps5StreamSession session = new Ps5StreamSession(pairing, cfg, new Ps5StreamSession.Listener() {
                @Override
                public void onVideoConfig(int width, int height, byte[] codecHeader) {
                }

                @Override
                public void onVideoAccessUnit(int frameIndex, byte[] data, int length) {
                }

                @Override
                public void onDisconnected(String reason) {
                }
            })) {
                assertTrue("Expected sess/init to succeed after transient 80108b10 retries: "
                        + session.lastError(), session.start());
                assertEquals(3, initAttempts.get());
            }
        }
    }

    @Test
    public void sessInitDoesNotRetryNonInUse403Errors() throws Exception {
        byte[] registKey = new byte[16];
        System.arraycopy("12345678".getBytes(StandardCharsets.US_ASCII), 0, registKey, 0, 8);
        byte[] morning = new byte[16];
        Ps5PairingRecord pairing = new Ps5PairingRecord(
                "BC33296DB6A9", "PS5-Charlie", "127.0.0.1", "bc33296db6a9", registKey, morning);
        AtomicInteger initAttempts = new AtomicInteger();

        try (ServerSocket tcpServer = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            int tcpPort = tcpServer.getLocalPort();
            Thread tcpMock = new Thread(() -> {
                try {
                    try (Socket initConn = tcpServer.accept()) {
                        readHttpRequestHeaders(initConn.getInputStream());
                        initAttempts.incrementAndGet();
                        String resp = "HTTP/1.1 403 Forbidden\r\nRP-Application-Reason: 80108b09\r\n\r\n";
                        initConn.getOutputStream().write(resp.getBytes(StandardCharsets.US_ASCII));
                        initConn.getOutputStream().flush();
                    }
                } catch (Exception ignored) {
                }
            }, "mock-ps5-auth-fail");
            tcpMock.setDaemon(true);
            tcpMock.start();

            Ps5StreamSession.Config cfg = new Ps5StreamSession.Config(
                    true, tcpPort, 0, 1, 640, 360, 30, 2000, 1000, 4, 25);
            try (Ps5StreamSession session = new Ps5StreamSession(pairing, cfg, new Ps5StreamSession.Listener() {
                @Override public void onVideoConfig(int width, int height, byte[] codecHeader) {}
                @Override public void onVideoAccessUnit(int frameIndex, byte[] data, int length) {}
                @Override public void onDisconnected(String reason) {}
            })) {
                assertFalse(session.start());
                assertEquals(1, initAttempts.get());
                assertTrue(session.lastError().contains("80108b09"));
            }
        }
    }

    @Test
    public void sessInitInUseRetryAbortsImmediatelyWhenClosed() throws Exception {
        byte[] registKey = new byte[16];
        System.arraycopy("12345678".getBytes(StandardCharsets.US_ASCII), 0, registKey, 0, 8);
        byte[] morning = new byte[16];
        Ps5PairingRecord pairing = new Ps5PairingRecord(
                "BC33296DB6A9", "PS5-Charlie", "127.0.0.1", "bc33296db6a9", registKey, morning);
        CountDownLatch firstRejected = new CountDownLatch(1);

        try (ServerSocket tcpServer = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            int tcpPort = tcpServer.getLocalPort();
            Thread tcpMock = new Thread(() -> {
                try (Socket initConn = tcpServer.accept()) {
                    readHttpRequestHeaders(initConn.getInputStream());
                    String resp = "HTTP/1.1 403 Forbidden\r\nRP-Application-Reason: 80108b10\r\n\r\n";
                    initConn.getOutputStream().write(resp.getBytes(StandardCharsets.US_ASCII));
                    initConn.getOutputStream().flush();
                    firstRejected.countDown();
                } catch (Exception ignored) {
                }
            }, "mock-ps5-inuse-close");
            tcpMock.setDaemon(true);
            tcpMock.start();

            Ps5StreamSession.Config cfg = new Ps5StreamSession.Config(
                    true, tcpPort, 0, 1, 640, 360, 30, 2000, 1000, 4, 10_000);
            Ps5StreamSession session = new Ps5StreamSession(pairing, cfg, new Ps5StreamSession.Listener() {
                @Override public void onVideoConfig(int width, int height, byte[] codecHeader) {}
                @Override public void onVideoAccessUnit(int frameIndex, byte[] data, int length) {}
                @Override public void onDisconnected(String reason) {}
            });
            Thread closer = new Thread(() -> {
                try {
                    if (firstRejected.await(2, TimeUnit.SECONDS)) {
                        Thread.sleep(60);
                        session.close();
                    }
                } catch (InterruptedException ignored) {
                }
            }, "mock-ps5-closer");
            closer.setDaemon(true);
            closer.start();

            long startMs = System.currentTimeMillis();
            assertFalse(session.start());
            long elapsedMs = System.currentTimeMillis() - startMs;
            assertTrue("Expected immediate abort on close(), took " + elapsedMs + "ms",
                    elapsedMs < 2000);
        }
    }

    @Test
    public void passiveVideoOnlyModeReceivesH264WithoutClaimingVirtualControllerOrSendingFeedback() throws Exception {
        byte[] registKey = new byte[16];
        System.arraycopy("12345678".getBytes(StandardCharsets.US_ASCII), 0, registKey, 0, 8);
        byte[] morning = new byte[16];
        for (int i = 0; i < 16; i++) {
            morning[i] = (byte) (0x41 + i);
        }
        Ps5PairingRecord pairing = new Ps5PairingRecord(
                "BC33296DB6A9", "PS5-Charlie", "127.0.0.1", "bc33296db6a9", registKey, morning);

        byte[] nonce = Ps5Codec.decodeHex("98112233445566a48899aabbccddeeff");
        Ps5RpCrypt serverRpCrypt = Ps5RpCrypt.forAuth(nonce, morning);
        byte[] spsPps = new byte[]{0, 0, 0, 1, 0x67, 0x42, 0, 0x1e, 0, 0, 0, 1, 0x68, (byte) 0xce, 0x3c, (byte) 0x80};
        byte[] idrNal = new byte[]{0, 0, 0, 1, 0x65, (byte) 0x88, (byte) 0x84, 0x21, 0x33, 0x44};

        CountDownLatch gotFrame = new CountDownLatch(1);
        CountDownLatch gotCongestion = new CountDownLatch(1);
        AtomicReference<String> ctrlHeaders = new AtomicReference<>("");
        AtomicReference<String> decodedLaunchSpec = new AtomicReference<>("");
        AtomicInteger controllerConnCount = new AtomicInteger();
        AtomicInteger micStreamInfoCount = new AtomicInteger();
        AtomicInteger feedbackStateCount = new AtomicInteger();
        AtomicInteger streamInfoAckCount = new AtomicInteger();

        try (ServerSocket tcpServer = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
             DatagramSocket udpStream = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            int tcpPort = tcpServer.getLocalPort();
            int streamPort = udpStream.getLocalPort();

            Thread tcpMock = new Thread(() -> {
                try {
                    try (Socket initConn = tcpServer.accept()) {
                        readHttpRequestHeaders(initConn.getInputStream());
                        String resp = "HTTP/1.1 200 OK\r\nRP-Nonce: "
                                + Ps5Codec.encodeBase64(nonce) + "\r\n\r\n";
                        initConn.getOutputStream().write(resp.getBytes(StandardCharsets.US_ASCII));
                        initConn.getOutputStream().flush();
                    }
                    try (Socket ctrlConn = tcpServer.accept()) {
                        InputStream in = ctrlConn.getInputStream();
                        OutputStream out = ctrlConn.getOutputStream();
                        ctrlHeaders.set(readHttpRequestHeaders(in));
                        byte[] serverType = new byte[16];
                        serverType[0] = 2;
                        String resp = "HTTP/1.1 200 OK\r\nRP-Server-Type: "
                                + Ps5Codec.encodeBase64(serverRpCrypt.encrypt(0, serverType)) + "\r\n\r\n";
                        out.write(resp.getBytes(StandardCharsets.US_ASCII));
                        String sessionId = "sessionPassiveVideoOnly1234";
                        byte[] sessRaw = new byte[1 + sessionId.length()];
                        sessRaw[0] = 0x4a;
                        System.arraycopy(sessionId.getBytes(StandardCharsets.US_ASCII), 0,
                                sessRaw, 1, sessionId.length());
                        writeCtrlFrame(out, 0x33, serverRpCrypt.encrypt(1, sessRaw));
                        out.flush();
                        Thread.sleep(900);
                    }
                } catch (Exception ignored) {
                }
            }, "mock-ps5-passive-tcp");
            tcpMock.setDaemon(true);
            tcpMock.start();

            Thread udpMock = new Thread(() -> {
                try {
                    udpStream.setSoTimeout(3000);
                    byte[] buf = new byte[2048];
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);

                    udpStream.receive(pkt);
                    int clientTag = readBe32(buf, 1 + 0x10);
                    int serverTag = 0x66778899;
                    int serverSeq = serverTag;
                    byte[] cookie = new byte[32];
                    Arrays.fill(cookie, (byte) 0x33);

                    byte[] initAck = new byte[1 + 0x10 + 0x10 + 32];
                    initAck[0] = 0x00;
                    writeTakionHeader(initAck, 1, clientTag, 0, 2, 0, 0x10 + 32);
                    writeBe32(serverTag, initAck, 17);
                    writeBe32(0x19000, initAck, 21);
                    writeBe16(0x64, initAck, 25);
                    writeBe16(0x64, initAck, 27);
                    writeBe32(serverSeq, initAck, 29);
                    System.arraycopy(cookie, 0, initAck, 33, 32);
                    udpStream.send(new DatagramPacket(initAck, initAck.length,
                            pkt.getAddress(), pkt.getPort()));

                    udpStream.receive(pkt);
                    byte[] cookieAck = new byte[1 + 0x10];
                    cookieAck[0] = 0x00;
                    writeTakionHeader(cookieAck, 1, clientTag, 0, 0x0b, 0, 0);
                    udpStream.send(new DatagramPacket(cookieAck, cookieAck.length,
                            pkt.getAddress(), pkt.getPort()));

                    java.io.ByteArrayOutputStream bigReassembled = new java.io.ByteArrayOutputStream();
                    boolean firstChunk = true;
                    while (true) {
                        udpStream.receive(pkt);
                        if ((buf[0] & 0x0f) != 0 || buf[13] != 0) {
                            continue;
                        }
                        int flags = buf[14] & 0xff;
                        int hdrSkip = firstChunk ? (1 + 16 + 9) : (1 + 16 + 8);
                        bigReassembled.write(buf, hdrSkip, pkt.getLength() - hdrSkip);
                        firstChunk = false;
                        if (flags == 1) {
                            break;
                        }
                    }

                    byte[] bigBytes = bigReassembled.toByteArray();
                    String launchB64 = extractBigStringField(bigBytes, 3);
                    byte[] clientPub = extractBigBytesField(bigBytes, 5);
                    byte[] clientSig = extractBigBytesField(bigBytes, 6);
                    byte[] encLaunch = Ps5Codec.decodeBase64(launchB64);
                    byte[] ksZeros = serverRpCrypt.encrypt(0, new byte[encLaunch.length]);
                    for (int i = 0; i < encLaunch.length; i++) {
                        encLaunch[i] ^= ksZeros[i];
                    }
                    String launchJson = new String(encLaunch, 0, encLaunch.length - 1, StandardCharsets.UTF_8);
                    decodedLaunchSpec.set(launchJson);
                    String hsPrefix = "\"handshakeKey\":\"";
                    int hsIdx = launchJson.indexOf(hsPrefix) + hsPrefix.length();
                    byte[] handshakeKey = Ps5Codec.decodeBase64(
                            launchJson.substring(hsIdx, launchJson.indexOf('"', hsIdx)));

                    Ps5EcDh serverEcdh = Ps5EcDh.generate();
                    byte[] sharedSecret = serverEcdh.deriveSecret(clientPub, handshakeKey, clientSig);
                    byte[] bangPb = TakionProto.encodeBangForTest(12, true, true,
                            "sessionPassiveVideoOnly1234",
                            serverEcdh.publicKeyUncompressed(),
                            serverEcdh.signPublicKey(handshakeKey));
                    byte[] bangPkt = buildServerDataPacket(clientTag, serverSeq++, 1, bangPb, null, 0);
                    udpStream.send(new DatagramPacket(bangPkt, bangPkt.length,
                            pkt.getAddress(), pkt.getPort()));

                    Ps5GkCrypt serverSendCrypt = new Ps5GkCrypt(3, handshakeKey, sharedSecret);
                    byte[] siPb = TakionProto.encodeStreamInfoForTest(640, 360, spsPps);
                    byte[] siPkt = buildServerDataPacket(clientTag, serverSeq++, 1, siPb,
                            serverSendCrypt, 0);
                    udpStream.send(new DatagramPacket(siPkt, siPkt.length,
                            pkt.getAddress(), pkt.getPort()));

                    byte[] unit0 = new byte[2 + idrNal.length];
                    System.arraycopy(idrNal, 0, unit0, 2, idrNal.length);
                    byte[] videoPkt = Ps5VideoFrameAssembler.buildSignedVideoPacketForTest(
                            serverSendCrypt, 1, 1, 0, 1, 0, 0, 0x200, unit0);
                    udpStream.send(new DatagramPacket(videoPkt, videoPkt.length,
                            pkt.getAddress(), pkt.getPort()));

                    long inspectUntil = System.currentTimeMillis() + 600;
                    udpStream.setSoTimeout(250);
                    while (System.currentTimeMillis() < inspectUntil) {
                        try {
                            udpStream.receive(pkt);
                        } catch (java.net.SocketTimeoutException ignored) {
                            continue;
                        }
                        int baseType = buf[0] & 0x0f;
                        if (baseType == 0x06) {
                            feedbackStateCount.incrementAndGet();
                        } else if (baseType == 0x05) {
                            gotCongestion.countDown();
                        } else if (baseType == 0x00 && pkt.getLength() > 26 && buf[13] == 0 && buf[25] == 0) {
                            TakionProto.DecodedMessage decoded =
                                    TakionProto.decode(buf, 26, pkt.getLength() - 26);
                            if (decoded != null) {
                                if (decoded.type == TakionProto.TYPE_STREAMINFOACK) {
                                    streamInfoAckCount.incrementAndGet();
                                } else if (decoded.type == TakionProto.TYPE_CONTROLLERCONNECTION) {
                                    controllerConnCount.incrementAndGet();
                                } else if (decoded.type == TakionProto.TYPE_STREAMINFO) {
                                    micStreamInfoCount.incrementAndGet();
                                }
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }, "mock-ps5-passive-udp");
            udpMock.setDaemon(true);
            udpMock.start();

            assertTrue("LAN defaults must use passive video-only mode",
                    Ps5StreamSession.Config.lanDefaults(60).passiveVideoOnly);
            Ps5StreamSession.Config cfg = new Ps5StreamSession.Config(
                    true, tcpPort, 0, streamPort, 640, 360, 30, 2000, 2500, 0, 0, true);
            try (Ps5StreamSession session = new Ps5StreamSession(pairing, cfg, new Ps5StreamSession.Listener() {
                @Override public void onVideoConfig(int width, int height, byte[] codecHeader) {}
                @Override public void onVideoAccessUnit(int frameIndex, byte[] data, int length) {
                    gotFrame.countDown();
                }
                @Override public void onDisconnected(String reason) {}
            })) {
                assertTrue(session.start());
                assertTrue("Expected H.264 access unit", gotFrame.await(3, TimeUnit.SECONDS));
                assertTrue("Expected congestion keepalive", gotCongestion.await(2, TimeUnit.SECONDS));
                udpMock.join(2000);
            }
            assertTrue("Expected STREAMINFOACK", streamInfoAckCount.get() >= 1);
            assertEquals("Passive video-only mode must not claim virtual controller",
                    0, controllerConnCount.get());
            assertEquals("Passive video-only mode must not enable virtual microphone",
                    0, micStreamInfoCount.get());
            assertEquals("Passive video-only mode must not send virtual gamepad feedback",
                    0, feedbackStateCount.get());
            assertTrue("Expected empty connectedControllers in passive mode: " + decodedLaunchSpec.get(),
                    decodedLaunchSpec.get().contains("\"connectedControllers\":[]"));
            assertTrue("Expected RP-ControllerType: 0 in passive mode: " + ctrlHeaders.get(),
                    ctrlHeaders.get().contains("RP-ControllerType: 0\r\n"));
            assertFalse("Expected no RP-PadProcNo in passive mode: " + ctrlHeaders.get(),
                    ctrlHeaders.get().contains("RP-PadProcNo:"));
        }
    }

    private static String readHttpRequestHeaders(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        int match = 0;
        while (match < 4) {
            int b = in.read();
            if (b < 0) {
                break;
            }
            buf.write(b);
            if ((match == 0 && b == '\r')
                    || (match == 1 && b == '\n')
                    || (match == 2 && b == '\r')
                    || (match == 3 && b == '\n')) {
                match++;
            } else {
                match = (b == '\r') ? 1 : 0;
            }
        }
        return new String(buf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static void writeCtrlFrame(OutputStream out, int type, byte[] payload) throws Exception {
        byte[] hdr = new byte[8];
        writeBe32(payload.length, hdr, 0);
        writeBe16(type, hdr, 4);
        out.write(hdr);
        if (payload.length > 0) {
            out.write(payload);
        }
    }

    private static byte[] buildServerDataPacket(int tagRemote, int seqNum, int channel,
                                                byte[] pb, Ps5GkCrypt crypt, int keyPos) {
        byte[] pkt = new byte[1 + 16 + 9 + pb.length];
        pkt[0] = 0x00;
        writeTakionHeader(pkt, 1, tagRemote, keyPos, 0, 1, 9 + pb.length);
        writeBe32(seqNum, pkt, 17);
        writeBe16(channel, pkt, 21);
        pkt[25] = 0; // PROTOBUF
        System.arraycopy(pb, 0, pkt, 26, pb.length);
        if (crypt != null) {
            byte[] aad = Arrays.copyOf(pkt, pkt.length);
            Arrays.fill(aad, 5, 13, (byte) 0);
            byte[] mac = crypt.gmac(keyPos, aad, 0, aad.length);
            System.arraycopy(mac, 0, pkt, 5, 4);
        }
        return pkt;
    }

    private static void writeTakionHeader(byte[] buf, int off, int tag, int keyPos,
                                          int chunkType, int chunkFlags, int payloadDataLen) {
        writeBe32(tag, buf, off);
        Arrays.fill(buf, off + 4, off + 8, (byte) 0);
        writeBe32(keyPos, buf, off + 8);
        buf[off + 12] = (byte) chunkType;
        buf[off + 13] = (byte) chunkFlags;
        writeBe16(payloadDataLen + 4, buf, off + 14);
    }

    private static String extractBigStringField(byte[] msgBytes, int subField) {
        byte[] b = extractBigBytesField(msgBytes, subField);
        return b == null ? "" : new String(b, StandardCharsets.UTF_8);
    }

    private static byte[] extractBigBytesField(byte[] msgBytes, int subField) {
        int pos = 0;
        while (pos < msgBytes.length) {
            long[] tv = readVarint(msgBytes, pos);
            pos = (int) tv[1];
            int f = (int) (tv[0] >>> 3);
            int w = (int) (tv[0] & 7);
            if (w == 0) {
                pos = (int) readVarint(msgBytes, pos)[1];
            } else if (w == 2) {
                long[] lv = readVarint(msgBytes, pos);
                pos = (int) lv[1];
                int len = (int) lv[0];
                if (f == 2) {
                    int bPos = pos;
                    int bEnd = pos + len;
                    while (bPos < bEnd) {
                        long[] btv = readVarint(msgBytes, bPos);
                        bPos = (int) btv[1];
                        int bf = (int) (btv[0] >>> 3);
                        int bw = (int) (btv[0] & 7);
                        if (bw == 0) {
                            bPos = (int) readVarint(msgBytes, bPos)[1];
                        } else if (bw == 2) {
                            long[] blv = readVarint(msgBytes, bPos);
                            bPos = (int) blv[1];
                            int blen = (int) blv[0];
                            if (bf == subField) {
                                return Arrays.copyOfRange(msgBytes, bPos, bPos + blen);
                            }
                            bPos += blen;
                        }
                    }
                }
                pos += len;
            }
        }
        return null;
    }

    private static long[] readVarint(byte[] b, int pos) {
        long r = 0;
        int shift = 0;
        while (pos < b.length) {
            int v = b[pos++] & 0xff;
            r |= (long) (v & 0x7f) << shift;
            if ((v & 0x80) == 0) {
                break;
            }
            shift += 7;
        }
        return new long[]{r, pos};
    }

    private static int readBe32(byte[] b, int off) {
        return ((b[off] & 0xff) << 24) | ((b[off + 1] & 0xff) << 16)
                | ((b[off + 2] & 0xff) << 8) | (b[off + 3] & 0xff);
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
