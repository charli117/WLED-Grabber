package com.abrenoch.wledgrabber.common.network.ps5;

import com.abrenoch.wledgrabber.common.led.PlaneView;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class Ps5StreamCryptoAndFrameTest {

    @Test
    public void secp256k1EcdhMatchesOpenSslReferenceVectors() {
        byte[] privA = new byte[32];
        byte[] privB = new byte[32];
        for (int i = 0; i < 32; i++) {
            privA[i] = (byte) (i + 1);
            privB[i] = (byte) (i + 0x21);
        }
        byte[] hsKey = new byte[16];
        for (int i = 0; i < 16; i++) {
            hsKey[i] = (byte) (0xa0 + i);
        }

        Ps5EcDh alice = Ps5EcDh.fromPrivateKey(privA);
        Ps5EcDh bob = Ps5EcDh.fromPrivateKey(privB);

        assertArrayEquals(Ps5Codec.decodeHex(
                "0484bf7562262bbd6940085748f3be6afa52ae317155181ece31b66351ccffa4b0"
                        + "8cc43d63b2859d469fee15f31c9edb5324266e6fd0407e87382d60fc4511acd8"),
                alice.publicKeyUncompressed());
        assertArrayEquals(Ps5Codec.decodeHex(
                "04207bba70bc66309baa582a6ac120fd52d68026c51f6326f8ccedcbd2c1b7eb82"
                        + "8c18ff7dbee879a4335a05294dea1e99e251f4b3e3b020b507f87064993fb202"),
                bob.publicKeyUncompressed());
        assertArrayEquals(Ps5Codec.decodeHex(
                "b9432bab1940d2fdd0ab9ce7a33ab059e0525fff2ba36a8e9c1774ae8c151a7a"),
                alice.signPublicKey(hsKey));

        byte[] bobSig = bob.signPublicKey(hsKey);
        byte[] shared = alice.deriveSecret(bob.publicKeyUncompressed(), hsKey, bobSig);
        assertArrayEquals(Ps5Codec.decodeHex(
                "f40bb548d147b2c3cdcf635658c3fca87a3c1f85c7ac006e9b9e80d4dc70d84d"),
                shared);
        assertArrayEquals(shared,
                bob.deriveSecret(alice.publicKeyUncompressed(), hsKey, alice.signPublicKey(hsKey)));

        byte[] badSig = Arrays.copyOf(bobSig, bobSig.length);
        badSig[0] ^= 0x01;
        assertNull(alice.deriveSecret(bob.publicKeyUncompressed(), hsKey, badSig));
    }

    @Test
    public void gkCryptMatchesOpenSslKeystreamGmacAndKeyRefreshVectors() {
        byte[] hsKey = new byte[16];
        for (int i = 0; i < 16; i++) {
            hsKey[i] = (byte) (0xa0 + i);
        }
        byte[] secret = Ps5Codec.decodeHex(
                "f40bb548d147b2c3cdcf635658c3fca87a3c1f85c7ac006e9b9e80d4dc70d84d");

        Ps5GkCrypt gk = new Ps5GkCrypt(3, hsKey, secret);
        assertArrayEquals(Ps5Codec.decodeHex("9ae0f516eb6e7743be15067582148977"), gk.keyBase());
        assertArrayEquals(Ps5Codec.decodeHex("aa767efe21b2f261e3734dbf97a66fdf"), gk.iv());
        assertArrayEquals(Ps5Codec.decodeHex("0527432dbc23d5f27b6ea01ce9ee43c4"), gk.gmacBaseKey());

        byte[] plain = new byte[37];
        for (int i = 0; i < plain.length; i++) {
            plain[i] = (byte) (i * 7 + 3);
        }
        byte[] work = Arrays.copyOf(plain, plain.length);
        gk.cryptInPlace(21, work, 0, work.length);
        assertArrayEquals(Ps5Codec.decodeHex(
                "80ccef8585203825791c7c19af2a32a946f67e60e4e584d21be53650d93cb24106f96ed11e"),
                work);
        gk.cryptInPlace(21, work, 0, work.length);
        assertArrayEquals(plain, work);

        byte[] aad = new byte[25];
        for (int i = 0; i < aad.length; i++) {
            aad[i] = (byte) (0x30 + i);
        }
        assertArrayEquals(Ps5Codec.decodeHex("ba00c565"), gk.gmac(0, aad, 0, aad.length));
        assertArrayEquals(Ps5Codec.decodeHex("171bf4a9"), gk.gmac(45024, aad, 0, aad.length));
        assertArrayEquals(Ps5Codec.decodeHex("c1df72d4"), gk.gmac(32, aad, 0, aad.length));

        Ps5GkCrypt.KeyState ks = new Ps5GkCrypt.KeyState();
        assertEquals(0xfffffff0L, ks.requestPos(0xfffffff0, true));
        assertEquals(0x100000010L, ks.requestPos(0x00000010, true));
        assertEquals(0xfffffff8L, ks.requestPos(0xfffffff8, false));
    }

    @Test
    public void cauchyReedSolomonFecRecoversMultipleErasedUnits() {
        int k = 3;
        int m = 2;
        int unitSize = 24;
        int stride = 32;
        byte[] frameBuf = new byte[(k + m) * stride];

        byte[] u0 = new byte[unitSize];
        byte[] u1 = new byte[unitSize];
        byte[] u2 = new byte[unitSize];
        for (int i = 0; i < unitSize; i++) {
            u0[i] = (byte) (0x10 + i * 3);
            u1[i] = (byte) (0x55 ^ (i * 5));
            u2[i] = (byte) (0xa3 + i * 11);
        }
        System.arraycopy(u0, 0, frameBuf, 0 * stride, unitSize);
        System.arraycopy(u1, 0, frameBuf, 1 * stride, unitSize);
        System.arraycopy(u2, 0, frameBuf, 2 * stride, unitSize);

        Ps5FecDecoder.encodeParity(frameBuf, unitSize, stride, k, m);

        // Erase source units 0 and 2 (two erasures == m)
        Arrays.fill(frameBuf, 0 * stride, 0 * stride + unitSize, (byte) 0);
        Arrays.fill(frameBuf, 2 * stride, 2 * stride + unitSize, (byte) 0);

        assertTrue(Ps5FecDecoder.decode(frameBuf, unitSize, stride, k, m, new int[]{0, 2}));
        assertArrayEquals(u0, Arrays.copyOfRange(frameBuf, 0 * stride, 0 * stride + unitSize));
        assertArrayEquals(u1, Arrays.copyOfRange(frameBuf, 1 * stride, 1 * stride + unitSize));
        assertArrayEquals(u2, Arrays.copyOfRange(frameBuf, 2 * stride, 2 * stride + unitSize));

        // More erasures than parity units must return false
        assertFalse(Ps5FecDecoder.decode(frameBuf, unitSize, stride, k, m, new int[]{0, 1, 2}));
    }

    @Test
    public void takionProtobufEncodesAndDecodesHandshakeAndStreamInfoPayloads() {
        byte[] pub = new byte[65];
        pub[0] = 0x04;
        byte[] sig = new byte[32];
        sig[0] = 0x77;
        byte[] big = TakionProto.encodeBig(12, "sess123", "bGF1bmNo", pub, sig);
        assertTrue(big.length > 100);

        byte[] serverPub = new byte[65];
        serverPub[0] = 0x04;
        serverPub[64] = 0x42;
        byte[] serverSig = new byte[32];
        serverSig[31] = 0x19;
        byte[] bangBytes = TakionProto.encodeBangForTest(12, true, true, "sess123", serverPub, serverSig);
        TakionProto.DecodedMessage bang = TakionProto.decode(bangBytes, 0, bangBytes.length);
        assertNotNull(bang);
        assertEquals(TakionProto.TYPE_BANG, bang.type);
        assertTrue(bang.versionAccepted);
        assertTrue(bang.encryptedKeyAccepted);
        assertArrayEquals(serverPub, bang.ecdhPubKey);
        assertArrayEquals(serverSig, bang.ecdhSig);

        byte[] spsPps = new byte[]{0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1e};
        byte[] streamInfoBytes = TakionProto.encodeStreamInfoForTest(640, 360, spsPps);
        TakionProto.DecodedMessage si = TakionProto.decode(streamInfoBytes, 0, streamInfoBytes.length);
        assertNotNull(si);
        assertEquals(TakionProto.TYPE_STREAMINFO, si.type);
        assertEquals(1, si.resolutions.size());
        assertEquals(640, si.resolutions.get(0).width);
        assertEquals(360, si.resolutions.get(0).height);
        assertArrayEquals(spsPps, si.resolutions.get(0).videoHeader);
    }

    @Test
    public void videoFrameAssemblerDecryptsReassemblesAndRecoversMissingUnitViaFec() {
        byte[] hsKey = new byte[16];
        byte[] secret = new byte[32];
        Arrays.fill(hsKey, (byte) 0x22);
        Arrays.fill(secret, (byte) 0x33);
        Ps5GkCrypt remoteCrypt = new Ps5GkCrypt(3, hsKey, secret);

        List<byte[]> receivedNalUnits = new ArrayList<>();
        AtomicBoolean idrRequested = new AtomicBoolean(false);
        Ps5VideoFrameAssembler assembler = new Ps5VideoFrameAssembler(remoteCrypt, new Ps5VideoFrameAssembler.Listener() {
            @Override
            public void onVideoConfig(int width, int height, byte[] codecHeader) {
                receivedNalUnits.add(codecHeader);
            }

            @Override
            public void onAccessUnit(int frameIndex, byte[] data, int length) {
                receivedNalUnits.add(Arrays.copyOf(data, length));
            }

            @Override
            public void onNeedIdr() {
                idrRequested.set(true);
            }
        });

        byte[] sps = new byte[]{0, 0, 0, 1, 0x67, 1, 2, 3};
        assembler.setProfiles(Arrays.asList(new TakionProto.VideoResolution(640, 360, sps)));

        // Frame 1: 2 source units + 1 FEC unit, unitSize = 12 (2-byte pad + up to 10-byte payload)
        int unitSize = 12;
        int stride = 16;
        byte[] fullBuf = new byte[3 * stride];
        // Unit 0: pad=0, 10 bytes [1..10]
        fullBuf[0] = 0;
        fullBuf[1] = 0;
        for (int i = 0; i < 10; i++) {
            fullBuf[2 + i] = (byte) (i + 1);
        }
        // Unit 1: pad=4 (actual unit wire size = 8: 2 pad + 6 bytes [11..16])
        fullBuf[stride] = 0;
        fullBuf[stride + 1] = 4;
        for (int i = 0; i < 6; i++) {
            fullBuf[stride + 2 + i] = (byte) (11 + i);
        }
        Ps5FecDecoder.encodeParity(fullBuf, unitSize, stride, 2, 1);

        byte[] unit0Wire = Arrays.copyOfRange(fullBuf, 0, 12);
        byte[] unit2FecWire = Arrays.copyOfRange(fullBuf, 2 * stride, 2 * stride + 12);

        // Drop unit 1! Deliver only unit 0 and FEC unit 2!
        byte[] pkt0 = Ps5VideoFrameAssembler.buildSignedVideoPacketForTest(
                remoteCrypt, 10, 1, 0, 3, 1, 0, 0x100, unit0Wire);
        byte[] pkt2 = Ps5VideoFrameAssembler.buildSignedVideoPacketForTest(
                remoteCrypt, 12, 1, 2, 3, 1, 0, 0x140, unit2FecWire);

        assertTrue(assembler.onVideoDatagram(pkt0, pkt0.length));
        assertTrue(assembler.onVideoDatagram(pkt2, pkt2.length));

        assertFalse(idrRequested.get());
        assertEquals(2, receivedNalUnits.size());
        assertArrayEquals(sps, receivedNalUnits.get(0));
        byte[] expectedAccessUnit = new byte[16];
        for (int i = 0; i < 16; i++) {
            expectedAccessUnit[i] = (byte) (i + 1);
        }
        assertArrayEquals(expectedAccessUnit, receivedNalUnits.get(1));
    }

    @Test
    public void yuv420ConverterProducesRgbaPlaneViewCompatibleWithSampler() {
        int w = 4;
        int h = 2;
        // Pure red in BT.601 limited range: Y=81, U=90, V=240
        ByteBuffer yPlane = ByteBuffer.allocate(w * h);
        for (int i = 0; i < w * h; i++) {
            yPlane.put(i, (byte) 81);
        }
        // Semi-planar UV (pixelStride = 2, U at 0,2 and V at 1,3)
        ByteBuffer uPlane = ByteBuffer.allocate(4);
        ByteBuffer vPlane = ByteBuffer.allocate(4);
        uPlane.put(0, (byte) 90);
        uPlane.put(2, (byte) 90);
        vPlane.put(0, (byte) 240);
        vPlane.put(2, (byte) 240);

        ByteBuffer rgba = ByteBuffer.allocate(w * h * 4);
        PlaneView view = Yuv420RgbaConverter.convert(
                w, h,
                yPlane, w, 1,
                uPlane, 4, 2,
                vPlane, 4, 2,
                rgba);
        assertEquals(w, view.width());
        assertEquals(h, view.height());
        assertEquals(w * 4, view.rowStride());
        assertEquals(4, view.pixelStride());

        int r = rgba.get(0) & 0xff;
        int g = rgba.get(1) & 0xff;
        int b = rgba.get(2) & 0xff;
        int a = rgba.get(3) & 0xff;
        assertTrue("Expected bright red R=" + r, r > 240);
        assertTrue("Expected low green G=" + g, g < 15);
        assertTrue("Expected low blue B=" + b, b < 15);
        assertEquals(255, a);
    }

    @Test
    public void gkCryptVerifyGmacAndLargePacketBatchedCtrMatchReference() {
        byte[] hsKey = new byte[16];
        for (int i = 0; i < 16; i++) {
            hsKey[i] = (byte) (0xa0 + i);
        }
        byte[] secret = Ps5Codec.decodeHex(
                "f40bb548d147b2c3cdcf635658c3fca87a3c1f85c7ac006e9b9e80d4dc70d84d");
        Ps5GkCrypt gk = new Ps5GkCrypt(3, hsKey, secret);

        // Multi-block 1440-byte packet at unaligned keyPos + key refresh boundary
        byte[] packet = new byte[1440];
        for (int i = 0; i < packet.length; i++) {
            packet[i] = (byte) ((i * 31 + 17) & 0xff);
        }
        byte[] orig = Arrays.copyOf(packet, packet.length);
        gk.cryptInPlace(45013, packet, 21, packet.length - 21);
        assertFalse(Arrays.equals(orig, packet));
        gk.cryptInPlace(45013, packet, 21, packet.length - 21);
        assertArrayEquals(orig, packet);

        byte[] tag0 = gk.gmac(0, packet, 0, packet.length);
        assertTrue(gk.verifyGmac(0, packet, 0, packet.length, tag0[0], tag0[1], tag0[2], tag0[3]));
        assertFalse(gk.verifyGmac(0, packet, 0, packet.length,
                (byte) (tag0[0] ^ 1), tag0[1], tag0[2], tag0[3]));

        byte[] tagRefresh = gk.gmac(45024, packet, 0, packet.length);
        assertTrue(gk.verifyGmac(45024, packet, 0, packet.length,
                tagRefresh[0], tagRefresh[1], tagRefresh[2], tagRefresh[3]));

        // Out-of-order earlier keyIndex after refresh must still verify identically
        assertTrue(gk.verifyGmac(0, packet, 0, packet.length, tag0[0], tag0[1], tag0[2], tag0[3]));
    }

    @Test
    public void yuv420WorkspaceBulkConvertMatchesDirectScaledByteForByte() {
        int srcW = 640;
        int srcH = 360;
        int yStride = 672; // extra stride padding like MediaTek OMX buffers
        int uvStride = 672;
        ByteBuffer yDirect = ByteBuffer.allocateDirect(yStride * srcH);
        ByteBuffer uvInterleaved = ByteBuffer.allocateDirect(uvStride * (srcH / 2));
        for (int y = 0; y < srcH; y++) {
            for (int x = 0; x < srcW; x++) {
                yDirect.put(y * yStride + x, (byte) (16 + ((x + y) % 219)));
            }
        }
        for (int y = 0; y < srcH / 2; y++) {
            for (int x = 0; x < srcW / 2; x++) {
                uvInterleaved.put(y * uvStride + x * 2, (byte) (64 + (x % 128)));
                uvInterleaved.put(y * uvStride + x * 2 + 1, (byte) (192 - (y % 128)));
            }
        }
        ByteBuffer uDirect = uvInterleaved.duplicate();
        uDirect.position(0);
        ByteBuffer vDirect = uvInterleaved.duplicate();
        vDirect.position(1);

        ByteBuffer refRgba = ByteBuffer.allocate(240 * 135 * 4);
        PlaneView refView = Yuv420RgbaConverter.convertScaled(
                srcW, srcH, 240,
                yDirect, yStride, 1,
                uDirect, uvStride, 2,
                vDirect, uvStride, 2,
                refRgba);

        Yuv420RgbaConverter.Workspace ws = new Yuv420RgbaConverter.Workspace();
        PlaneView fastView = ws.convertScaled(
                srcW, srcH, 240,
                yDirect, yStride, 1,
                uDirect, uvStride, 2,
                vDirect, uvStride, 2);

        assertEquals(240, fastView.width());
        assertEquals(135, fastView.height());
        assertEquals(refView.width(), fastView.width());
        assertEquals(refView.height(), fastView.height());

        byte[] fastBytes = ws.lastRgbaBytes();
        assertEquals(240 * 135 * 4, refRgba.limit());
        for (int i = 0; i < 240 * 135 * 4; i++) {
            assertEquals("Mismatch at byte " + i, refRgba.get(i), fastBytes[i]);
        }
    }
}
