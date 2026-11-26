package com.abrenoch.wledgrabber.common.network.ps5;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class Ps5DiscoveryAndPairingTest {

    @Test
    public void discoveryParsesReadyStandbyAndProbesLoopbackConsole() throws Exception {
        String readyRaw = "HTTP/1.1 200 Ok\n"
                + "host-id:BC33296DB6A9\n"
                + "host-type:PS5\n"
                + "host-name:PS5-Charlie\n"
                + "host-request-port:997\n"
                + "device-discovery-protocol-version:00030010\n"
                + "system-version:14230000\n";
        Ps5DiscoveredConsole parsed = Ps5DiscoveryClient.parseResponse(readyRaw, "10.245.0.137");
        assertNotNull(parsed);
        assertEquals(Ps5Status.READY, parsed.status());
        assertEquals("BC33296DB6A9", parsed.hostId());
        assertEquals("PS5-Charlie", parsed.hostName());
        assertEquals("PS5", parsed.hostType());
        assertEquals("14230000", parsed.systemVersion());
        assertEquals("10.245.0.137", parsed.host());

        String standbyRaw = "HTTP/1.1 620 Server Standby\r\n"
                + "host-id:BC33296DB6A9\r\n"
                + "host-type:PS5\r\n"
                + "host-name:PS5-Charlie\r\n";
        Ps5DiscoveredConsole standby = Ps5DiscoveryClient.parseResponse(standbyRaw, "10.245.0.137");
        assertNotNull(standby);
        assertEquals(Ps5Status.STANDBY, standby.status());

        // Non-PS5 host-type should be ignored
        assertNull(Ps5DiscoveryClient.parseResponse(
                "HTTP/1.1 200 Ok\nhost-id:1122\nhost-type:PS4\nhost-name:OldPS4\n",
                "10.245.0.50"));

        try (DatagramSocket server = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            int port = server.getLocalPort();
            AtomicReference<String> receivedRequest = new AtomicReference<>();
            Thread responder = new Thread(() -> {
                try {
                    byte[] buf = new byte[512];
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    server.receive(pkt);
                    receivedRequest.set(new String(pkt.getData(), 0, pkt.getLength(),
                            StandardCharsets.UTF_8));
                    byte[] reply = readyRaw.getBytes(StandardCharsets.UTF_8);
                    server.send(new DatagramPacket(reply, reply.length,
                            pkt.getAddress(), pkt.getPort()));
                } catch (Exception ignored) {
                }
            }, "mock-ps5-ddp");
            responder.setDaemon(true);
            responder.start();

            Ps5DiscoveryClient strictClient = new Ps5DiscoveryClient(false, port, 300);
            assertEquals(Ps5Status.UNREACHABLE, strictClient.probe("127.0.0.1").status());
            assertNull(receivedRequest.get());

            Ps5DiscoveryClient loopbackClient = new Ps5DiscoveryClient(true, port, 500);
            assertEquals(Ps5Status.UNREACHABLE, loopbackClient.probe("8.8.8.8").status());

            Ps5DiscoveredConsole live = loopbackClient.probe("127.0.0.1");
            assertEquals(Ps5Status.READY, live.status());
            assertEquals("PS5-Charlie", live.hostName());
            assertTrue(String.valueOf(receivedRequest.get()),
                    receivedRequest.get().startsWith("SRCH * HTTP/1.1\n"));
            assertTrue(receivedRequest.get().contains("device-discovery-protocol-version:00030010"));
        }
    }

    @Test
    public void rpCryptMatchesChiakiNgPs5ReferenceVectors() {
        byte[] ambassador = new byte[16];
        for (int i = 0; i < 16; i++) {
            ambassador[i] = (byte) (0x10 + i);
        }
        int pin = 12345678;
        int key0Off = 'A' & 0x1f;
        int key1Off = ('A' & 0xff) >>> 3;

        Ps5RpCrypt reg = Ps5RpCrypt.forRegistration(ambassador, key0Off, pin);
        assertArrayEquals(Ps5Codec.decodeHex("d860e146bdb0bd94b460070bb1f3866d"), reg.bright());
        assertArrayEquals(Ps5Codec.decodeHex("3d486bf3dfd530496659b00de3611982"), reg.generateIv(0));

        byte[] aeropause = Ps5RpCrypt.aeropause(key1Off, ambassador);
        assertArrayEquals(Ps5Codec.decodeHex("8bfa487c0ac1ea535536fd9afc68757c"), aeropause);
        assertArrayEquals(ambassador, Ps5RpCrypt.ambassadorFromAeropause(key1Off, aeropause));

        byte[] plaintext = ("Client-Type: dabfa2ec873de5839bee8d3f4c0239c4282c07c25c6077a2931afcf0adc0d34f\r\n"
                + "Np-AccountId: AAECAwQFBgc=\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] encrypted = reg.encrypt(0, plaintext);
        assertArrayEquals(Ps5Codec.decodeHex(
                "070edd92f1fdcf219873c468404a1b8fc527aecea4f5b51ffacd5d3a1672d3f0"
                        + "a9e3c21081aafd4a88b69e7b8f4f2cc6209c5503e73ae5c4cd49603d5436b3a2"
                        + "d0168d3405ad8e0e4ed39bdb2dd5ba39962de11fc00117b29220deb9d72e6649"
                        + "1919edacde25e133832a37"),
                encrypted);
        assertArrayEquals(plaintext, reg.decrypt(0, encrypted));

        byte[] nonce = Ps5Codec.decodeHex("98112233445566a48899aabbccddeeff");
        byte[] morning = new byte[16];
        for (int i = 0; i < 16; i++) {
            morning[i] = (byte) (0x21 + i);
        }
        Ps5RpCrypt auth = Ps5RpCrypt.forAuth(nonce, morning);
        assertArrayEquals(Ps5Codec.decodeHex("2eef14c1099fff8f3e5c66d407bf11e6"), auth.ambassador());
        assertArrayEquals(Ps5Codec.decodeHex("cd9a07c2cdfba1be8ccaa47dca88466a"), auth.bright());
        assertArrayEquals(Ps5Codec.decodeHex("c8fce969397faaf76f42e30b76c36e55"), auth.generateIv(3));
        assertArrayEquals(Ps5Codec.decodeHex("d7808059"),
                auth.encrypt(3, new byte[]{0x01, 0x00, 0x00, 0x00}));
    }

    @Test
    public void pairingClientExecutesSrc3AndEncryptedRgstHandshakeEndToEnd() throws Exception {
        final int expectedPin = 87654321;
        final PsnAccountId accountId = PsnAccountId.parse("AAECAwQFBgc=");
        try (DatagramSocket udpServer = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
             ServerSocket tcpServer = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            final int udpPort = udpServer.getLocalPort();
            final int tcpPort = tcpServer.getLocalPort();
            final CountDownLatch udpDone = new CountDownLatch(1);
            final AtomicReference<String> decryptedInnerReq = new AtomicReference<>();

            Thread ps5Mock = new Thread(() -> {
                try {
                    byte[] searchBuf = new byte[64];
                    DatagramPacket searchPkt = new DatagramPacket(searchBuf, searchBuf.length);
                    udpServer.receive(searchPkt);
                    if (searchPkt.getLength() == 5
                            && searchBuf[0] == 'S' && searchBuf[1] == 'R'
                            && searchBuf[2] == 'C' && searchBuf[3] == '3' && searchBuf[4] == 0) {
                        byte[] res = "RES3\0".getBytes(StandardCharsets.US_ASCII);
                        udpServer.send(new DatagramPacket(res, res.length,
                                searchPkt.getAddress(), searchPkt.getPort()));
                    }
                    udpDone.countDown();

                    try (Socket conn = tcpServer.accept()) {
                        InputStream in = conn.getInputStream();
                        ByteArrayOutputStream headerBytes = new ByteArrayOutputStream();
                        int match = 0;
                        while (match < 4) {
                            int b = in.read();
                            if (b < 0) {
                                return;
                            }
                            headerBytes.write(b);
                            if ((match == 0 && b == '\r')
                                    || (match == 1 && b == '\n')
                                    || (match == 2 && b == '\r')
                                    || (match == 3 && b == '\n')) {
                                match++;
                            } else {
                                match = (b == '\r') ? 1 : 0;
                            }
                        }
                        String headerStr = new String(headerBytes.toByteArray(), StandardCharsets.US_ASCII);
                        int contentLen = 0;
                        for (String line : headerStr.split("\r\n")) {
                            if (line.startsWith("Content-Length:")) {
                                contentLen = Integer.parseInt(line.substring("Content-Length:".length()).trim());
                            }
                        }
                        byte[] body = new byte[contentLen];
                        int off = 0;
                        while (off < contentLen) {
                            int r = in.read(body, off, contentLen - off);
                            if (r < 0) {
                                break;
                            }
                            off += r;
                        }
                        int key0Off = body[0x18d] & 0x1f;
                        int key1Off = (body[0] & 0xff) >>> 3;
                        byte[] aeropause = new byte[16];
                        System.arraycopy(body, 0x191, aeropause, 0, 8);
                        System.arraycopy(body, 0xc7, aeropause, 8, 8);
                        byte[] ambassador = Ps5RpCrypt.ambassadorFromAeropause(key1Off, aeropause);
                        Ps5RpCrypt serverCrypt = Ps5RpCrypt.forRegistration(ambassador, key0Off, expectedPin);

                        byte[] encInner = Arrays.copyOfRange(body, 0x1e0, body.length);
                        decryptedInnerReq.set(new String(serverCrypt.decrypt(0, encInner),
                                StandardCharsets.US_ASCII));

                        String respInner = "PS5-Nickname: PS5-Charlie\r\n"
                                + "PS5-Mac: bc33296db6a9\r\n"
                                + "PS5-RegistKey: 3132333435363738\r\n"
                                + "RP-KeyType: 2\r\n"
                                + "RP-Key: 00112233445566778899aabbccddeeff\r\n";
                        byte[] encResp = serverCrypt.encrypt(0,
                                respInner.getBytes(StandardCharsets.US_ASCII));
                        String respHead = "HTTP/1.1 200 OK\r\n"
                                + "Content-Length: " + encResp.length + "\r\n\r\n";
                        OutputStream out = conn.getOutputStream();
                        out.write(respHead.getBytes(StandardCharsets.US_ASCII));
                        out.write(encResp);
                        out.flush();
                    }
                } catch (Exception ignored) {
                }
            }, "mock-ps5-regist");
            ps5Mock.setDaemon(true);
            ps5Mock.start();

            Ps5PairingClient client = new Ps5PairingClient(true, udpPort, tcpPort, 1500, 10);
            Ps5PairingClient.Result result = client.pair("127.0.0.1", "BC33296DB6A9",
                    accountId, expectedPin);

            assertTrue(udpDone.await(2, TimeUnit.SECONDS));
            assertTrue(String.valueOf(result.errorDetail()), result.isSuccess());
            assertNotNull(decryptedInnerReq.get());
            assertTrue(decryptedInnerReq.get().contains("Np-AccountId: AAECAwQFBgc=\r\n"));

            Ps5PairingRecord record = result.record();
            assertEquals("BC33296DB6A9", record.hostId());
            assertEquals("PS5-Charlie", record.hostName());
            assertEquals("127.0.0.1", record.host());
            assertEquals("bc33296db6a9", record.serverMacHex());
            assertEquals("3132333435363738", record.registKeyNonZeroHex());
            assertArrayEquals(Ps5Codec.decodeHex("00112233445566778899aabbccddeeff"),
                    record.morning());
        }
    }
}
