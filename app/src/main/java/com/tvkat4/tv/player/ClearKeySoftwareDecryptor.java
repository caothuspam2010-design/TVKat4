package com.tvkat4.tv.player;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.CryptoInfo;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

@OptIn(markerClass = UnstableApi.class)
public class ClearKeySoftwareDecryptor {

    private final Map<String, byte[]> keysByKidHex;
    private final byte[] fallbackKey;

    private Cipher ctrCipher;
    private Cipher cbcCipher;
    private byte[] inScratch = new byte[16384];
    private byte[] outScratch = new byte[16416];

    private ClearKeySoftwareDecryptor(Map<String, byte[]> keysByKidHex, byte[] fallbackKey) {
        this.keysByKidHex = keysByKidHex;
        this.fallbackKey = fallbackKey;
    }

    public static ClearKeySoftwareDecryptor fromLicenseKey(String licenseKey) {
        String jwkJson = TVPlayerManager.buildClearKeyJson(licenseKey);
        if (jwkJson == null || jwkJson.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement root = JsonParser.parseString(jwkJson);
            if (root == null || !root.isJsonObject()) {
                return null;
            }
            JsonArray keysArr = root.getAsJsonObject().getAsJsonArray("keys");
            if (keysArr == null || keysArr.size() == 0) {
                return null;
            }

            Map<String, byte[]> map = new LinkedHashMap<>();
            byte[] firstKey = null;
            for (JsonElement el : keysArr) {
                if (el == null || !el.isJsonObject()) continue;
                JsonObject keyObj = el.getAsJsonObject();
                String kStr = keyObj.has("k") ? keyObj.get("k").getAsString() : null;
                String kidStr = keyObj.has("kid") ? keyObj.get("kid").getAsString() : null;
                byte[] kBytes = decodeBase64Flex(kStr);
                if (kBytes == null || kBytes.length != 16) {
                    continue;
                }
                if (firstKey == null) {
                    firstKey = kBytes;
                }
                byte[] kidBytes = decodeBase64Flex(kidStr);
                if (kidBytes != null && kidBytes.length > 0) {
                    map.put(bytesToHex(kidBytes), kBytes);
                }
            }
            if (firstKey == null) {
                return null;
            }
            return new ClearKeySoftwareDecryptor(map, firstKey);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public int getKeyCount() {
        return keysByKidHex.isEmpty() ? (fallbackKey != null ? 1 : 0) : keysByKidHex.size();
    }

    public byte[] resolveKey(byte[] keyId) {
        if (keyId != null && keyId.length > 0) {
            byte[] exact = keysByKidHex.get(bytesToHex(keyId));
            if (exact != null) {
                return exact;
            }
        }
        return fallbackKey;
    }

    public synchronized boolean decryptBufferInPlace(ByteBuffer data, int startPos, int endPos, CryptoInfo cryptoInfo) {
        if (data == null || cryptoInfo == null || endPos <= startPos) {
            return false;
        }
        int mode = cryptoInfo.mode;
        if (mode == C.CRYPTO_MODE_UNENCRYPTED) {
            return true;
        }
        byte[] keyBytes = resolveKey(cryptoInfo.key);
        if (keyBytes == null || keyBytes.length != 16) {
            return false;
        }

        byte[] iv16 = new byte[16];
        if (cryptoInfo.iv != null && cryptoInfo.iv.length > 0) {
            System.arraycopy(cryptoInfo.iv, 0, iv16, 0, Math.min(cryptoInfo.iv.length, 16));
        }

        int numSubSamples = cryptoInfo.numSubSamples;
        int[] clearCounts = cryptoInfo.numBytesOfClearData;
        int[] encCounts = cryptoInfo.numBytesOfEncryptedData;
        if (numSubSamples <= 0 || clearCounts == null || encCounts == null) {
            numSubSamples = 1;
            clearCounts = new int[] { 0 };
            encCounts = new int[] { endPos - startPos };
        }

        int savedPos = data.position();
        int savedLimit = data.limit();
        try {
            if (mode == C.CRYPTO_MODE_AES_CBC) {
                decryptCbc(data, startPos, endPos, keyBytes, iv16, numSubSamples, clearCounts, encCounts,
                        cryptoInfo.encryptedBlocks, cryptoInfo.clearBlocks);
            } else {
                decryptCtr(data, startPos, endPos, keyBytes, iv16, numSubSamples, clearCounts, encCounts,
                        cryptoInfo.encryptedBlocks, cryptoInfo.clearBlocks);
            }
            return true;
        } catch (Throwable t) {
            try {
                android.util.Log.w("ClearKeyDecryptor", "Software decrypt failed: " + t.getMessage());
            } catch (Throwable ignored) {}
            return false;
        } finally {
            data.limit(savedLimit);
            data.position(savedPos);
        }
    }

    private void decryptCtr(
            ByteBuffer data,
            int startPos,
            int endPos,
            byte[] keyBytes,
            byte[] iv16,
            int numSubSamples,
            int[] clearCounts,
            int[] encCounts,
            int encBlocks,
            int clearBlocks) throws Exception {
        if (ctrCipher == null) {
            ctrCipher = Cipher.getInstance("AES/CTR/NoPadding");
        }
        ctrCipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv16));

        boolean usePattern = encBlocks > 0 && clearBlocks > 0;
        int offset = startPos;
        for (int i = 0; i < numSubSamples && offset < endPos; i++) {
            int clearLen = Math.max(0, clearCounts[i]);
            offset = Math.min(endPos, offset + clearLen);

            int encLen = Math.min(Math.max(0, encCounts[i]), endPos - offset);
            if (encLen <= 0) {
                continue;
            }

            if (!usePattern) {
                decryptSequentialRange(ctrCipher, data, offset, encLen);
            } else {
                int subOffset = offset;
                int subEnd = offset + encLen;
                while (subOffset + 16 <= subEnd) {
                    int cryptBytes = Math.min(encBlocks * 16, (subEnd - subOffset) & ~15);
                    if (cryptBytes > 0) {
                        decryptSequentialRange(ctrCipher, data, subOffset, cryptBytes);
                        subOffset += cryptBytes;
                    }
                    subOffset += clearBlocks * 16;
                }
            }
            offset += encLen;
        }
    }

    private void decryptCbc(
            ByteBuffer data,
            int startPos,
            int endPos,
            byte[] keyBytes,
            byte[] iv16,
            int numSubSamples,
            int[] clearCounts,
            int[] encCounts,
            int encBlocks,
            int clearBlocks) throws Exception {
        if (cbcCipher == null) {
            cbcCipher = Cipher.getInstance("AES/CBC/NoPadding");
        }
        SecretKeySpec keySpec = new SecretKeySpec(keyBytes, "AES");
        IvParameterSpec ivSpec = new IvParameterSpec(iv16);
        boolean usePattern = encBlocks > 0 && clearBlocks > 0;

        int offset = startPos;
        for (int i = 0; i < numSubSamples && offset < endPos; i++) {
            int clearLen = Math.max(0, clearCounts[i]);
            offset = Math.min(endPos, offset + clearLen);

            int encLen = Math.min(Math.max(0, encCounts[i]), endPos - offset);
            if (encLen <= 0) {
                continue;
            }

            cbcCipher.init(Cipher.DECRYPT_MODE, keySpec, ivSpec);
            if (!usePattern) {
                int fullBlockLen = encLen & ~15;
                if (fullBlockLen > 0) {
                    decryptSequentialRange(cbcCipher, data, offset, fullBlockLen);
                }
            } else {
                int subOffset = offset;
                int subEnd = offset + encLen;
                while (subOffset + 16 <= subEnd) {
                    int cryptBytes = Math.min(encBlocks * 16, (subEnd - subOffset) & ~15);
                    if (cryptBytes > 0) {
                        decryptSequentialRange(cbcCipher, data, subOffset, cryptBytes);
                        subOffset += cryptBytes;
                    }
                    subOffset += clearBlocks * 16;
                }
            }
            offset += encLen;
        }
    }

    private void decryptSequentialRange(Cipher cipher, ByteBuffer data, int offset, int length) throws Exception {
        int requiredOut = Math.max(length + 32, cipher.getOutputSize(length));
        ensureScratchSize(length, requiredOut);
        data.position(offset);
        data.get(inScratch, 0, length);

        int produced = cipher.update(inScratch, 0, length, outScratch, 0);
        if (produced > 0) {
            int toWrite = Math.min(produced, length);
            data.position(offset);
            data.put(outScratch, 0, toWrite);
        }
    }

    private void ensureScratchSize(int neededIn, int neededOut) {
        if (inScratch.length < neededIn) {
            int cap = Math.max(neededIn, inScratch.length * 2);
            inScratch = new byte[cap];
        }
        if (outScratch.length < neededOut) {
            int cap = Math.max(neededOut, outScratch.length * 2);
            outScratch = new byte[cap];
        }
    }

    public static byte[] decodeBase64Flex(String raw) {
        if (raw == null) {
            return null;
        }
        StringBuilder cleaned = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '-') {
                cleaned.append('+');
            } else if (c == '_') {
                cleaned.append('/');
            } else if (!Character.isWhitespace(c) && c != '=') {
                cleaned.append(c);
            }
        }
        int len = cleaned.length();
        if (len == 0 || (len % 4) == 1) {
            return null;
        }
        int outLen = (len * 3) / 4;
        byte[] out = new byte[outLen];
        int outIdx = 0;
        int acc = 0;
        int bits = 0;
        for (int i = 0; i < len; i++) {
            int val = decodeBase64Char(cleaned.charAt(i));
            if (val < 0) {
                return null;
            }
            acc = (acc << 6) | val;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out[outIdx++] = (byte) ((acc >> bits) & 0xFF);
            }
        }
        return outIdx == out.length ? out : Arrays.copyOf(out, outIdx);
    }

    private static int decodeBase64Char(char c) {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'a' + 26;
        if (c >= '0' && c <= '9') return c - '0' + 52;
        if (c == '+') return 62;
        if (c == '/') return 63;
        return -1;
    }

    public static String bytesToHex(byte[] bytes) {
        if (bytes == null) return "";
        char[] hexChars = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hexChars[v >>> 4];
            out[i * 2 + 1] = hexChars[v & 0x0F];
        }
        return new String(out);
    }
}
