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
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Performs the one-time LAN PS5 Remote Play PIN registration handshake over UDP/TCP 9295.
 */
public final class Ps5PairingClient {
    public static final int DEFAULT_PORT = 9295;
    public static final int DEFAULT_TIMEOUT_MS = 3000;
    private static final int DEFAULT_SEARCH_SLEEP_MS = 100;
    private static final int INNER_HEADER_OFFSET = 0x1e0;
    private static final String CLIENT_TYPE =
            "dabfa2ec873de5839bee8d3f4c0239c4282c07c25c6077a2931afcf0adc0d34f";

    public static final class Result {
        private final Ps5PairingRecord record;
        private final String errorDetail;

        private Result(Ps5PairingRecord record, String errorDetail) {
            this.record = record;
            this.errorDetail = errorDetail;
        }

        public static Result success(Ps5PairingRecord record) {
            return new Result(record, null);
        }

        public static Result failure(String errorDetail) {
            return new Result(null, errorDetail == null ? "pairing failed" : errorDetail);
        }

        public boolean isSuccess() {
            return record != null;
        }

        public Ps5PairingRecord record() {
            return record;
        }

        public String errorDetail() {
            return errorDetail;
        }
    }

    private final boolean allowLoopback;
    private final int udpPort;
    private final int tcpPort;
    private final int timeoutMs;
    private final int searchSleepMs;
    private final SecureRandom random = new SecureRandom();

    public Ps5PairingClient() {
        this(false, DEFAULT_PORT, DEFAULT_PORT, DEFAULT_TIMEOUT_MS, DEFAULT_SEARCH_SLEEP_MS);
    }

    public Ps5PairingClient(boolean allowLoopback, int udpPort, int tcpPort,
                            int timeoutMs, int searchSleepMs) {
        this.allowLoopback = allowLoopback;
        this.udpPort = udpPort;
        this.tcpPort = tcpPort;
        this.timeoutMs = Math.max(250, timeoutMs);
        this.searchSleepMs = Math.max(0, searchSleepMs);
    }

    /** Parses an exact 8-digit ASCII pairing PIN (00000000..99999999), or returns -1 if invalid. */
    public static int parsePin(String rawPin) {
        if (rawPin == null) {
            return -1;
        }
        String trimmed = rawPin.trim();
        if (trimmed.length() != 8) {
            return -1;
        }
        int val = 0;
        for (int i = 0; i < 8; i++) {
            char c = trimmed.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            val = val * 10 + (c - '0');
        }
        return val;
    }

    public Result pair(String host, String discoveredHostId, PsnAccountId accountId, int pin) {
        if (!LanEndpointValidator.isValidHostInput(host)) {
            return Result.failure("Invalid PS5 LAN host");
        }
        if (accountId == null) {
            return Result.failure("Invalid PSN Account ID");
        }
        if (pin < 0 || pin > 99_999_999) {
            return Result.failure("PIN must be an 8-digit code");
        }
        InetAddress address;
        try {
            address = InetAddress.getByName(host);
        } catch (IOException e) {
            return Result.failure("Unable to resolve PS5 host");
        }
        if (!LanEndpointValidator.isLanAddress(address, allowLoopback)) {
            return Result.failure("PS5 host must be a private LAN address");
        }

        // Step 1: UDP 9295 SRC3\0 -> RES3 search wake check while Link Device screen is open.
        try (DatagramSocket udp = new DatagramSocket()) {
            udp.setSoTimeout(timeoutMs);
            byte[] src3 = new byte[]{'S', 'R', 'C', '3', 0};
            udp.send(new DatagramPacket(src3, src3.length, address, udpPort));
            byte[] recv = new byte[128];
            DatagramPacket pkt = new DatagramPacket(recv, recv.length);
            udp.receive(pkt);
            if (pkt.getLength() < 4
                    || recv[0] != 'R' || recv[1] != 'E' || recv[2] != 'S' || recv[3] != '3') {
                return Result.failure("Unexpected PS5 registration search reply");
            }
        } catch (IOException e) {
            return Result.failure(
                    "PS5 did not respond on UDP 9295 (open Settings -> System -> Remote Play -> Link Device first)");
        }

        if (searchSleepMs > 0) {
            try {
                Thread.sleep(searchSleepMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Result.failure("Pairing interrupted");
            }
        }

        // Step 2: Build 0x1e0 filler + aeropause + encrypted inner headers.
        byte[] ambassador = new byte[Ps5RpCrypt.KEY_SIZE];
        random.nextBytes(ambassador);
        String inner = "Client-Type: " + CLIENT_TYPE + "\r\n"
                + "Np-AccountId: " + accountId.toBase64() + "\r\n";
        byte[] innerBytes = inner.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[INNER_HEADER_OFFSET + innerBytes.length];
        Arrays.fill(payload, 0, INNER_HEADER_OFFSET, (byte) 'A');

        int key0Off = payload[0x18d] & 0x1f;
        int key1Off = (payload[0] & 0xff) >>> 3;
        Ps5RpCrypt crypt = Ps5RpCrypt.forRegistration(ambassador, key0Off, pin);
        byte[] aeropause = Ps5RpCrypt.aeropause(key1Off, ambassador);
        System.arraycopy(aeropause, 8, payload, 0xc7, 8);
        System.arraycopy(aeropause, 0, payload, 0x191, 8);

        byte[] encryptedInner = crypt.encrypt(0, innerBytes);
        System.arraycopy(encryptedInner, 0, payload, INNER_HEADER_OFFSET, encryptedInner.length);

        String requestHead = "POST /sie/ps5/rp/sess/rgst HTTP/1.1\r\n HTTP/1.1\r\n"
                + "HOST: 10.0.2.15\r\n"
                + "User-Agent: remoteplay Windows\r\n"
                + "Connection: close\r\n"
                + "Content-Length: " + payload.length + "\r\n"
                + "RP-Version: 1.0\r\n\r\n";

        // Step 3: TCP 9295 registration POST and encrypted response readback.
        try (Socket tcp = new Socket()) {
            tcp.connect(new InetSocketAddress(address, tcpPort), timeoutMs);
            tcp.setSoTimeout(timeoutMs);
            OutputStream out = tcp.getOutputStream();
            out.write(requestHead.getBytes(StandardCharsets.US_ASCII));
            out.write(payload);
            out.flush();

            InputStream in = tcp.getInputStream();
            Ps5HttpHeader respHead = Ps5HttpHeader.read(in, 4096);
            if (respHead == null) {
                return Result.failure("Malformed HTTP response from PS5");
            }
            if (respHead.statusCode != 200) {
                String reason = respHead.headers.get("rp-application-reason");
                return Result.failure("PS5 rejected pairing (HTTP " + respHead.statusCode
                        + (reason != null ? ", reason=" + reason : "") + ")");
            }
            String lenRaw = respHead.headers.get("content-length");
            int contentLen = lenRaw == null ? 0 : Integer.parseInt(lenRaw);
            if (contentLen <= 0 || contentLen > 4096) {
                return Result.failure("Invalid pairing response Content-Length");
            }
            byte[] encBody = readExact(in, contentLen, respHead.prereadBody);
            if (encBody == null) {
                return Result.failure("Truncated pairing response body");
            }
            String decrypted = new String(crypt.decrypt(0, encBody), StandardCharsets.UTF_8);
            return parseRegistrationPayload(decrypted, host.trim(), discoveredHostId);
        } catch (IOException | NumberFormatException e) {
            return Result.failure("PS5 pairing connection failed: " + e.getMessage());
        }
    }

    static Result parseRegistrationPayload(String decrypted, String host, String discoveredHostId) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (String line : decrypted.replace("\r\n", "\n").split("\n")) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String k = line.substring(0, colon).trim().toLowerCase(Locale.US);
            String v = line.substring(colon + 1).trim();
            headers.put(k, v);
        }
        String registKeyHex = headers.get("ps5-registkey");
        String rpKeyHex = headers.get("rp-key");
        String macHex = headers.get("ps5-mac");
        String nickname = headers.get("ps5-nickname");
        if (registKeyHex == null || rpKeyHex == null || macHex == null) {
            return Result.failure("Pairing response missing PS5-RegistKey / RP-Key / PS5-Mac");
        }
        byte[] rawRegist = Ps5Codec.decodeHex(registKeyHex);
        byte[] morning = Ps5Codec.decodeHex(rpKeyHex);
        byte[] macBytes = Ps5Codec.decodeHex(macHex);
        if (rawRegist == null || rawRegist.length == 0 || rawRegist.length > Ps5PairingRecord.KEY_SIZE
                || morning == null || morning.length != Ps5PairingRecord.KEY_SIZE
                || macBytes == null || macBytes.length != 6) {
            return Result.failure("Pairing response contained malformed hex credentials");
        }
        byte[] paddedRegist = new byte[Ps5PairingRecord.KEY_SIZE];
        System.arraycopy(rawRegist, 0, paddedRegist, 0, rawRegist.length);
        String resolvedHostId = (discoveredHostId != null && !discoveredHostId.trim().isEmpty())
                ? discoveredHostId.trim()
                : macHex.toUpperCase(Locale.US);
        return Result.success(new Ps5PairingRecord(
                resolvedHostId,
                nickname == null ? "" : nickname,
                host,
                macHex.toLowerCase(Locale.US),
                paddedRegist,
                morning));
    }

    static byte[] readExact(InputStream in, int length, byte[] preread) throws IOException {
        byte[] out = new byte[length];
        int offset = 0;
        if (preread != null && preread.length > 0) {
            int copy = Math.min(length, preread.length);
            System.arraycopy(preread, 0, out, 0, copy);
            offset += copy;
        }
        while (offset < length) {
            int r = in.read(out, offset, length - offset);
            if (r < 0) {
                return null;
            }
            offset += r;
        }
        return out;
    }

    /** Minimal HTTP response header reader shared by pairing and session control sockets. */
    static final class Ps5HttpHeader {
        final int statusCode;
        final Map<String, String> headers;
        final byte[] prereadBody;

        private Ps5HttpHeader(int statusCode, Map<String, String> headers, byte[] prereadBody) {
            this.statusCode = statusCode;
            this.headers = headers;
            this.prereadBody = prereadBody;
        }

        static Ps5HttpHeader read(InputStream in, int maxHeaderBytes) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int match = 0;
            while (match < 4) {
                if (buf.size() >= maxHeaderBytes) {
                    return null;
                }
                int b = in.read();
                if (b < 0) {
                    return null;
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
            String raw = new String(buf.toByteArray(), StandardCharsets.US_ASCII);
            String[] lines = raw.split("\r\n");
            if (lines.length == 0 || !lines[0].startsWith("HTTP/")) {
                return null;
            }
            String[] statusParts = lines[0].split("\\s+", 3);
            if (statusParts.length < 2) {
                return null;
            }
            int code;
            try {
                code = Integer.parseInt(statusParts[1]);
            } catch (NumberFormatException e) {
                return null;
            }
            Map<String, String> headers = new LinkedHashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.US),
                            lines[i].substring(colon + 1).trim());
                }
            }
            return new Ps5HttpHeader(code, headers, new byte[0]);
        }
    }
}
