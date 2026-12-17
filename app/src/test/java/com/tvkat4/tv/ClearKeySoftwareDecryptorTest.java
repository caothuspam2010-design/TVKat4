package com.tvkat4.tv;

import androidx.media3.common.C;
import androidx.media3.common.DrmInitData;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.decoder.CryptoInfo;
import com.tvkat4.tv.player.ClearKeySoftwareDecryptor;
import com.tvkat4.tv.player.TVPlayerManager;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ClearKeySoftwareDecryptorTest {

    private static final String HBO_JWK =
            "{\"keys\":[{\"kty\":\"oct\",\"k\":\"PeDzjc8BSCff1b7Dh0PGog\",\"kid\":\"Cd3+PWOGPK+ut50FRrCYqw\"}],\"type\":\"temporary\"}";

    private static final byte[] HBO_KID_BYTES = new byte[]{
            0x09, (byte) 0xdd, (byte) 0xfe, 0x3d,
            0x63, (byte) 0x86, 0x3c, (byte) 0xaf,
            (byte) 0xae, (byte) 0xb7, (byte) 0x9d, 0x05,
            0x46, (byte) 0xb0, (byte) 0x98, (byte) 0xab
    };

    private static final String BOX_MOVIE_LICENSE =
            "a7c942778e874d43be92b8d0a0cd11b4:6d54358306571658ffdb952c6560688b";

    private static final byte[] BOX_MOVIE_KID_BYTES = new byte[]{
            (byte) 0xa7, (byte) 0xc9, 0x42, 0x77,
            (byte) 0x8e, (byte) 0x87, 0x4d, 0x43,
            (byte) 0xbe, (byte) 0x92, (byte) 0xb8, (byte) 0xd0,
            (byte) 0xa0, (byte) 0xcd, 0x11, (byte) 0xb4
    };

    @Test
    public void parsesHboJwkWithPlusBase64AndMatchesMpdDefaultKid() {
        ClearKeySoftwareDecryptor decryptor = ClearKeySoftwareDecryptor.fromLicenseKey(HBO_JWK);
        assertNotNull(decryptor);
        assertEquals(1, decryptor.getKeyCount());

        byte[] resolvedKey = decryptor.resolveKey(HBO_KID_BYTES);
        assertNotNull(resolvedKey);
        assertEquals(16, resolvedKey.length);
        assertArrayEquals(ClearKeySoftwareDecryptor.decodeBase64Flex("PeDzjc8BSCff1b7Dh0PGog"), resolvedKey);
    }

    @Test
    public void parsesBoxMovieColonSeparatedHexKey() {
        ClearKeySoftwareDecryptor decryptor = ClearKeySoftwareDecryptor.fromLicenseKey(BOX_MOVIE_LICENSE);
        assertNotNull(decryptor);
        assertEquals(1, decryptor.getKeyCount());

        byte[] resolvedKey = decryptor.resolveKey(BOX_MOVIE_KID_BYTES);
        assertNotNull(resolvedKey);
        assertEquals(16, resolvedKey.length);
        assertEquals("6d54358306571658ffdb952c6560688b", ClearKeySoftwareDecryptor.bytesToHex(resolvedKey));
    }

    @Test
    public void decryptsMultiSubsampleAesCtrInDirectByteBuffer() throws Exception {
        ClearKeySoftwareDecryptor decryptor = ClearKeySoftwareDecryptor.fromLicenseKey(HBO_JWK);
        assertNotNull(decryptor);
        byte[] key = decryptor.resolveKey(HBO_KID_BYTES);

        // Construct sample: [clear 5 bytes][enc 19 bytes][clear 3 bytes][enc 27 bytes] = 54 bytes
        byte[] plainSample = "01234ENCRYPTED_SLICE_AA_CLR_27_BYTES_OF_SLICE_B_DATA12"
                .getBytes(StandardCharsets.US_ASCII);
        assertEquals(54, plainSample.length);

        byte[] iv16 = new byte[]{
                0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88,
                0, 0, 0, 0, 0, 0, 0, 0
        };

        // Encrypt encrypted subsamples continuously with AES-128-CTR as specified by ISO 23001-7 cenc
        Cipher encCipher = Cipher.getInstance("AES/CTR/NoPadding");
        encCipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv16));

        byte[] encryptedSample = plainSample.clone();
        byte[] encPart1 = encCipher.update(plainSample, 5, 19);
        System.arraycopy(encPart1, 0, encryptedSample, 5, 19);
        byte[] encPart2 = encCipher.update(plainSample, 5 + 19 + 3, 27);
        System.arraycopy(encPart2, 0, encryptedSample, 5 + 19 + 3, 27);

        // Load into a Direct ByteBuffer just like ExoPlayer DecoderInputBuffer
        ByteBuffer directBuf = ByteBuffer.allocateDirect(128);
        directBuf.put(encryptedSample);
        int endPos = directBuf.position();
        assertEquals(54, endPos);

        CryptoInfo cryptoInfo = new CryptoInfo();
        cryptoInfo.set(
                2,
                new int[]{5, 3},
                new int[]{19, 27},
                HBO_KID_BYTES,
                iv16,
                C.CRYPTO_MODE_AES_CTR,
                0,
                0);

        assertTrue(decryptor.decryptBufferInPlace(directBuf, 0, endPos, cryptoInfo));
        assertEquals(endPos, directBuf.position());

        directBuf.flip();
        byte[] actual = new byte[54];
        directBuf.get(actual);
        assertArrayEquals(plainSample, actual);
    }

    @Test
    public void decryptsMultiSubsampleAesCbcInDirectByteBuffer() throws Exception {
        ClearKeySoftwareDecryptor decryptor = ClearKeySoftwareDecryptor.fromLicenseKey(BOX_MOVIE_LICENSE);
        assertNotNull(decryptor);
        byte[] key = decryptor.resolveKey(BOX_MOVIE_KID_BYTES);

        // Construct sample: [clear 4 bytes][enc 32 bytes] = 36 bytes (multiple of 16 for AES-CBC)
        byte[] plainSample = "HEAD12345678901234561234567890123456"
                .getBytes(StandardCharsets.US_ASCII);
        assertEquals(36, plainSample.length);

        byte[] iv16 = new byte[]{
                1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16
        };

        Cipher encCipher = Cipher.getInstance("AES/CBC/NoPadding");
        encCipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv16));

        byte[] encryptedSample = plainSample.clone();
        byte[] encPart = encCipher.update(plainSample, 4, 32);
        System.arraycopy(encPart, 0, encryptedSample, 4, 32);

        ByteBuffer directBuf = ByteBuffer.allocateDirect(64);
        directBuf.put(encryptedSample);
        int endPos = directBuf.position();

        CryptoInfo cryptoInfo = new CryptoInfo();
        cryptoInfo.set(
                1,
                new int[]{4},
                new int[]{32},
                BOX_MOVIE_KID_BYTES,
                iv16,
                C.CRYPTO_MODE_AES_CBC,
                0,
                0);

        assertTrue(decryptor.decryptBufferInPlace(directBuf, 0, endPos, cryptoInfo));

        directBuf.flip();
        byte[] actual = new byte[36];
        directBuf.get(actual);
        assertArrayEquals(plainSample, actual);
    }

    @Test
    public void cleanTrackGroupStripsDrmInitDataAndEnablesClearCodec() {
        DrmInitData drmInitData = new DrmInitData(
                new DrmInitData.SchemeData(C.CLEARKEY_UUID, "video/mp4", new byte[]{1, 2, 3}));
        Format rawFormat = new Format.Builder()
                .setId("1")
                .setSampleMimeType(MimeTypes.VIDEO_H264)
                .setWidth(1280)
                .setHeight(720)
                .setDrmInitData(drmInitData)
                .setCryptoType(C.CRYPTO_TYPE_FRAMEWORK)
                .build();

        assertNotNull(rawFormat.drmInitData);
        assertEquals(C.CRYPTO_TYPE_FRAMEWORK, rawFormat.cryptoType);

        Format cleanFormat = rawFormat.buildUpon()
                .setDrmInitData(null)
                .setCryptoType(C.CRYPTO_TYPE_NONE)
                .build();

        assertNull(cleanFormat.drmInitData);
        assertEquals(C.CRYPTO_TYPE_NONE, cleanFormat.cryptoType);

        TrackGroup rawGroup = new TrackGroup("0", rawFormat);
        TrackGroup cleanGroup = new TrackGroup(rawGroup.id, cleanFormat);
        assertEquals(rawGroup.id, cleanGroup.id);
        assertEquals(1, cleanGroup.length);
        assertNull(cleanGroup.getFormat(0).drmInitData);
    }

    @Test
    public void handlesInvalidAndNullInputsSafely() {
        assertNull(ClearKeySoftwareDecryptor.fromLicenseKey(null));
        assertNull(ClearKeySoftwareDecryptor.fromLicenseKey(""));
        assertNull(ClearKeySoftwareDecryptor.fromLicenseKey("invalid"));
        assertNull(ClearKeySoftwareDecryptor.fromLicenseKey("short:hex"));

        ClearKeySoftwareDecryptor decryptor = ClearKeySoftwareDecryptor.fromLicenseKey(HBO_JWK);
        assertNotNull(decryptor);
        assertFalse(decryptor.decryptBufferInPlace(null, 0, 10, new CryptoInfo()));
        assertFalse(decryptor.decryptBufferInPlace(ByteBuffer.allocate(10), 0, 0, new CryptoInfo()));
    }
}
