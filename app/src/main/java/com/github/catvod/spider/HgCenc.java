package com.github.catvod.spider;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * CENC (cenc / AES-CTR sample) decryption for HongGuo whole-file mp4 playback.
 * Pure JDK. Android 4.4 safe.
 */
final class HgCenc {

    private HgCenc() {
    }

    /** Returns {offset,size}; offset = -1 when absent. */
    static int[] findBox(byte[] d, int from, int to, String fourcc) {
        byte[] needle = fourcc.getBytes();
        int limit = Math.min(to, d.length) - 4;
        for (int i = Math.max(4, from); i <= limit; i++) {
            if (d[i] != needle[0] || d[i + 1] != needle[1] || d[i + 2] != needle[2] || d[i + 3] != needle[3]) {
                continue;
            }
            long size = u32(d, i - 4);
            int head = 8;
            if (size == 1 && i + 12 <= d.length) {
                size = u64(d, i + 4);
                head = 16;
            }
            if (size >= 8 && size <= 5000000L && i - 4 + size <= Math.min(to, d.length)) {
                return new int[]{i - 4, (int) size};
            }
        }
        return new int[]{-1, 0};
    }

    private static int[] boxBody(byte[] d, int from, int to, String fourcc) {
        int[] box = findBox(d, from, to, fourcc);
        if (box[0] < 0) {
            return new int[]{-1, 0};
        }
        return new int[]{box[0] + 8, box[0] + box[1]};
    }

    private static long u32(byte[] d, int at) {
        return ((long) (d[at] & 0xFF) << 24) | ((d[at + 1] & 0xFF) << 16) | ((d[at + 2] & 0xFF) << 8) | (d[at + 3] & 0xFF);
    }

    private static long u64(byte[] d, int at) {
        return (u32(d, at) << 32) | u32(d, at + 4);
    }

    private static final class Track {
        long[] sizes;
        long[] offsets;
        int[] chunkSamples;
        int[] auxSizes;
        long auxOffset;
        int sampleCount;
    }

    private static Track parseTrack(byte[] moov, int base, int moovSize, int trackOffset) {
        if (trackOffset < 0) {
            return null;
        }
        int to = base + moovSize;
        int stblAbs = base + trackOffset;
        int[] stbl = findBox(moov, stblAbs + 8, to, "stbl");
        if (stbl[0] < 0) {
            return null;
        }
        int stblFrom = stbl[0];
        int stblTo = stbl[0] + stbl[1];
        int[] stsz = boxBody(moov, stblFrom, stblTo, "stsz");
        int[] stco = boxBody(moov, stblFrom, stblTo, "stco");
        int[] co64 = boxBody(moov, stblFrom, stblTo, "co64");
        int[] stsc = boxBody(moov, stblFrom, stblTo, "stsc");
        int[] saiz = boxBody(moov, stblFrom, stblTo, "saiz");
        int[] saio = boxBody(moov, stblFrom, stblTo, "saio");
        if (stsz[0] < 0 || stsc[0] < 0 || saiz[0] < 0 || saio[0] < 0 || (stco[0] < 0 && co64[0] < 0)) {
            return null;
        }
        Track t = new Track();
        long defaultSize = u32(moov, stsz[0] + 4);
        int sampleCount = (int) u32(moov, stsz[0] + 8);
        t.sampleCount = sampleCount;
        t.sizes = new long[sampleCount];
        if (defaultSize != 0) {
            for (int i = 0; i < sampleCount; i++) {
                t.sizes[i] = defaultSize;
            }
        } else {
            for (int i = 0; i < sampleCount; i++) {
                int at = stsz[0] + 12 + i * 4;
                if (at + 4 > moov.length) {
                    return null;
                }
                t.sizes[i] = u32(moov, at);
            }
        }
        int[] chunkTable = stco[0] >= 0 ? stco : co64;
        int chunkCount = (int) u32(moov, chunkTable[0] + 4);
        int width = stco[0] >= 0 ? 4 : 8;
        t.offsets = new long[chunkCount];
        for (int i = 0; i < chunkCount; i++) {
            int at = chunkTable[0] + 8 + i * width;
            if (at + width > moov.length) {
                return null;
            }
            t.offsets[i] = width == 4 ? u32(moov, at) : u64(moov, at);
        }
        int entryCount = (int) u32(moov, stsc[0] + 4);
        long[] firstChunk = new long[entryCount];
        int[] perChunk = new int[entryCount];
        for (int i = 0; i < entryCount; i++) {
            int at = stsc[0] + 8 + i * 12;
            if (at + 12 > moov.length) {
                return null;
            }
            firstChunk[i] = u32(moov, at);
            perChunk[i] = (int) u32(moov, at + 4);
        }
        t.chunkSamples = new int[chunkCount];
        for (int i = 0; i < entryCount; i++) {
            int end = i + 1 < entryCount ? (int) (firstChunk[i + 1] - 1) : chunkCount;
            for (int c = (int) (firstChunk[i] - 1); c < Math.min(end, chunkCount); c++) {
                if (c < 0) {
                    continue;
                }
                t.chunkSamples[c] = perChunk[i];
            }
        }
        long saizFlags = u32(moov, saiz[0] + 1) & 0xFFFFFF;
        int saizCursor = (saizFlags & 1) != 0 ? 12 : 4;
        int saizLen = saiz[1] - saiz[0];
        if (saizLen < saizCursor + 5) {
            return null;
        }
        int defaultAux = moov[saiz[0] + saizCursor] & 0xFF;
        int auxCount = (int) u32(moov, saiz[0] + saizCursor + 1);
        t.auxSizes = new int[auxCount];
        if (defaultAux != 0) {
            for (int i = 0; i < auxCount; i++) {
                t.auxSizes[i] = defaultAux;
            }
        } else {
            int n = 0;
            for (int i = 0; i < auxCount; i++) {
                int at = saiz[0] + saizCursor + 5 + i;
                if (at < saiz[1]) {
                    t.auxSizes[n++] = moov[at] & 0xFF;
                }
            }
            if (n != auxCount) {
                return null;
            }
        }
        long saioFlags = u32(moov, saio[0] + 1) & 0xFFFFFF;
        int saioCursor = (saioFlags & 1) != 0 ? 12 : 4;
        int offsetWidth = (moov[saio[0]] & 0xFF) == 1 ? 8 : 4;
        int saioLen = saio[1] - saio[0];
        if (saioLen < saioCursor + 4 + offsetWidth) {
            return null;
        }
        long count = u32(moov, saio[0] + saioCursor);
        if (count < 1) {
            return null;
        }
        t.auxOffset = offsetWidth == 8
                ? u64(moov, saio[0] + saioCursor + 4)
                : u32(moov, saio[0] + saioCursor + 4);
        return t;
    }

    static byte[] decrypt(byte[] data, byte[] key) throws Exception {
        if (key.length != 16) {
            throw new IllegalArgumentException("CENC key length");
        }
        if (data.length < 16) {
            throw new IllegalArgumentException("MP4 too short");
        }
        int[] moov = findBox(data, 0, data.length, "moov");
        if (moov[0] < 0 || moov[1] < 8) {
            throw new IllegalArgumentException("MP4 moov missing");
        }
        int moovStart = moov[0];
        int moovSize = moov[1];
        List<Integer> tracks = new ArrayList<>();
        int search = 0;
        while (true) {
            int[] trak = findBox(data, moovStart + search, moovStart + moovSize, "trak");
            if (trak[0] < 0) {
                break;
            }
            tracks.add(trak[0]);
            search = trak[0] + Math.max(trak[1], 8) - moovStart;
        }
        Cipher aes = Cipher.getInstance("AES/CTR/NoPadding");
        SecretKeySpec spec = new SecretKeySpec(key, "AES");
        int decrypted = 0;
        for (int i = 0; i < tracks.size(); i++) {
            int trackOffset = tracks.get(i) - moovStart;
            Track t = parseTrack(data, moovStart, moovSize, trackOffset);
            if (t == null) {
                continue;
            }
            long auxSize = 0;
            for (int size : t.auxSizes) {
                auxSize += Math.max(size, 8);
            }
            if (t.sampleCount == 0 || t.auxOffset < 0 || t.auxOffset + auxSize > data.length) {
                continue;
            }
            int auxStart = (int) t.auxOffset;
            int auxIndex = 0;
            int sampleIndex = 0;
            for (int c = 0; c < t.offsets.length; c++) {
                long current = t.offsets[c];
                int count = t.chunkSamples[c];
                for (int k = 0; k < count; k++) {
                    if (sampleIndex >= t.sampleCount || sampleIndex >= t.sizes.length) {
                        break;
                    }
                    int size = (int) t.sizes[sampleIndex];
                    if (current + size > data.length) {
                        throw new IllegalArgumentException("MP4 sample overflow");
                    }
                    if (sampleIndex >= t.auxSizes.length) {
                        throw new IllegalArgumentException("MP4 aux short");
                    }
                    int entrySize = Math.max(t.auxSizes[sampleIndex], 8);
                    byte[] iv = new byte[16];
                    int take = Math.min(entrySize, 8);
                    for (int b = 0; b < take; b++) {
                        iv[b] = data[auxStart + auxIndex + b];
                    }
                    aes.init(Cipher.DECRYPT_MODE, spec, new IvParameterSpec(iv));
                    byte[] plain = aes.doFinal(data, (int) current, size);
                    System.arraycopy(plain, 0, data, (int) current, size);
                    current += size;
                    sampleIndex++;
                    auxIndex += entrySize;
                    decrypted++;
                }
            }
        }
        if (decrypted == 0) {
            throw new IllegalArgumentException("MP4 has no CENC samples");
        }
        replaceFourcc(data, "encv", "hvc1");
        replaceFourcc(data, "enca", "mp4a");
        replaceSinf(data);
        return data;
    }

    private static void replaceFourcc(byte[] data, String oldFourcc, String newFourcc) {
        byte[] needle = oldFourcc.getBytes();
        byte[] repl = newFourcc.getBytes();
        int position = 0;
        while (true) {
            position = indexOf(data, needle, position);
            if (position < 0) {
                return;
            }
            System.arraycopy(repl, 0, data, position, repl.length);
            position += repl.length;
        }
    }

    private static void replaceSinf(byte[] data) {
        byte[] needle = "sinf".getBytes();
        int position = 0;
        while (true) {
            position = indexOf(data, needle, position);
            if (position < 0) {
                return;
            }
            if (position >= 4) {
                long size = u32(data, position - 4);
                long end = position - 4 + size;
                if (size >= 8 && size < 50000 && end <= data.length) {
                    data[position] = 'f';
                    data[position + 1] = 'r';
                    data[position + 2] = 'e';
                    data[position + 3] = 'e';
                    for (int i = position + 4; i < end; i++) {
                        data[i] = 0;
                    }
                    position = (int) end;
                    continue;
                }
            }
            position += 4;
        }
    }

    private static int indexOf(byte[] data, byte[] needle, int from) {
        int limit = data.length - needle.length;
        outer:
        for (int i = Math.max(0, from); i <= limit; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    /** Decode base64 (standard first, then url-safe) like the reference source. */
    static byte[] b64(String value) {
        return HgSign.unb64(value);
    }

    static byte[] deriveContentKey(String spadeB64) {
        byte[] raw = b64(spadeB64);
        if (raw.length < 4) {
            throw new IllegalArgumentException("spade length");
        }
        int marker = (raw[0] ^ raw[1] ^ raw[2]) & 0xFF;
        int prefix = marker - 48;
        int n = raw.length - marker + 47;
        if (prefix < 1 || prefix > raw.length || n < 3 || n + 1 > raw.length) {
            throw new IllegalArgumentException("spade marker");
        }
        int tail = raw.length - prefix;
        if (tail < 2) {
            throw new IllegalArgumentException("spade tail");
        }
        byte[] tag = new byte[raw.length - tail];
        for (int i = 0; i < tag.length; i++) {
            tag[i] = (byte) (raw[tail + i] ^ raw[tail - 2] ^ raw[tail - 1]);
        }
        boolean v2 = startsWith(tag, "app_v2") || startsWith(tag, "web_v2");
        int[] value = new int[n];
        for (int i = 0; i < n; i++) {
            value[i] = raw[1 + i] & 0xFF;
        }
        if (v2) {
            for (int i = 0; i + 1 < value.length; i += 2) {
                int t = value[i];
                value[i] = value[i + 1];
                value[i + 1] = t;
            }
        }
        int va = 85;
        int vb = 250;
        for (int i = 0; i < value.length; i++) {
            int ones = Integer.bitCount(i);
            int key = (i & 1) != 0 ? va : vb;
            int dec = (-21 - ones + (key ^ value[i]) - (v2 ? va : 0)) & 0xFF;
            value[i] = dec;
            if ((i & 1) != 0) {
                va = raw[1 + i] & 0xFF;
            } else {
                vb = raw[1 + i] & 0xFF;
            }
        }
        int versionLen = Character.digit((char) value[0], 16);
        if (versionLen < 1 || versionLen >= n) {
            throw new IllegalArgumentException("spade version");
        }
        int keyLen = n - versionLen - 1;
        if (keyLen <= 0) {
            throw new IllegalArgumentException("spade key length");
        }
        StringBuilder sb = new StringBuilder(keyLen);
        for (int i = 1; i <= keyLen; i++) {
            sb.append((char) value[i]);
        }
        byte[] key = HgSign.str2bytes(sb.toString());
        if (key.length != 16 && key.length != 24 && key.length != 32) {
            throw new IllegalArgumentException("spade AES length");
        }
        return key;
    }

    private static boolean startsWith(byte[] data, String prefix) {
        if (data.length < prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (data[i] != (byte) prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    static String decryptSpadeUrl(String value, byte[] keySeed) throws Exception {
        byte[] raw = b64(value);
        if (raw.length < 20 || (raw[0] & 0xFF) != 0xA8 || raw[2] != 1 || raw[3] != 0) {
            throw new IllegalArgumentException("spade url header");
        }
        int cipherLen = raw.length - 4 - (raw.length - 4) % 16;
        if (cipherLen <= 0) {
            throw new IllegalArgumentException("spade url cipher");
        }
        byte[] constants = HgSign.str2bytes("4dd4c2e6b83162090e52b3c7a6733ba4"
                + "1cb2462b829ab58a196b39db57177524f49baf7f08e8d68d26a72e37c1a95a2f"
                + "1f05a51892aef2949732b62a38aadd58");
        byte[] first = HgSign.sha512(keySeed);
        byte[] second = HgSign.sha512(HgSign.concat(first, constants));
        Cipher aes = Cipher.getInstance("AES/CBC/NoPadding");
        aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(HgSign.slice(second, 0, 16), "AES"),
                new IvParameterSpec(HgSign.slice(second, 16, 16)));
        byte[] plain = aes.doFinal(HgSign.slice(raw, 4, cipherLen));
        int end = plain.length;
        if (end > 0) {
            int padding = plain[end - 1] & 0xFF;
            if (padding >= 1 && padding <= 16 && padding <= end) {
                end -= padding;
            }
        }
        while (end > 0 && plain[end - 1] == 0) {
            end--;
        }
        try {
            return new String(plain, 0, end, "UTF-8");
        } catch (Exception e) {
            return new String(plain, 0, end);
        }
    }

    static byte[] md5(byte[] data) {
        return HgSign.md5(data);
    }

    static ByteArrayOutputStream stream() {
        return new ByteArrayOutputStream();
    }
}
