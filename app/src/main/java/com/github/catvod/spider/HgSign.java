package com.github.catvod.spider;

import org.bouncycastle.crypto.digests.SM3Digest;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Signing core of the HongGuo source: V3 (x-gorgon / x-helios / x-medusa) plus the
 * custom AES_V3 carrier.  Pure JDK, Android 4.4 safe.
 */
final class HgSign {

    static final Random RND = new Random();
    private static final String HEX = "0123456789ABCDEF";

    static final byte[] CONFIG_KEY = str2bytes("f1593376766ea98d34f31b057a9d5be4");
    static final byte[] CONFIG_IV = str2bytes("1fe109a4125283f418de9e051a969e12");
    static final byte[] SIGN_KEY = str2bytes("8ebdfa3806ecc5cee79423e6029ed82540bc2218bb7eaef71cb691f7aa8aa2f5");
    static final byte[] MEDUSA_MAGIC = str2bytes("f7e85ffad7d7dc3bd62ac87057cf6118");

    private static final int SDK_VERSION = 67503104;
    private static final int CALL_TYPE = 312;
    private static final long REPORT_TS = 1728388016635L;

    private HgSign() {
    }

    // ================= byte / text helpers =================

    static byte[] str2bytes(String hex) {
        int n = hex.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    static byte[] utf8(String s) {
        try {
            return s.getBytes("UTF-8");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static byte[] slice(byte[] src, int off, int len) {
        byte[] out = new byte[len];
        System.arraycopy(src, off, out, 0, len);
        return out;
    }

    static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) {
            n += p == null ? 0 : p.length;
        }
        byte[] out = new byte[n];
        int at = 0;
        for (byte[] p : parts) {
            if (p == null) {
                continue;
            }
            System.arraycopy(p, 0, out, at, p.length);
            at += p.length;
        }
        return out;
    }

    static byte[] xor(byte[] a, byte[] b) {
        byte[] out = new byte[a.length];
        for (int i = 0; i < a.length; i++) {
            out[i] = (byte) (a[i] ^ b[i]);
        }
        return out;
    }

    static byte[] reverse(byte[] a) {
        byte[] out = new byte[a.length];
        for (int i = 0; i < a.length; i++) {
            out[i] = a[a.length - 1 - i];
        }
        return out;
    }

    static byte[] le32(long v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    static byte[] le64(long v) {
        byte[] out = new byte[8];
        for (int i = 0; i < 8; i++) {
            out[i] = (byte) (v >> (8 * i));
        }
        return out;
    }

    static long getLe32(byte[] b, int off) {
        return (b[off] & 0xFFL) | ((b[off + 1] & 0xFFL) << 8) | ((b[off + 2] & 0xFFL) << 16)
                | ((b[off + 3] & 0xFFL) << 24);
    }

    static long getLe64(byte[] b, int off) {
        long v = 0;
        for (int i = 7; i >= 0; i--) {
            v = (v << 8) | (b[off + i] & 0xFFL);
        }
        return v;
    }

    static int getBe32(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16) | ((b[off + 2] & 0xFF) << 8)
                | (b[off + 3] & 0xFF);
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(HEX.charAt((x >> 4) & 15)).append(HEX.charAt(x & 15));
        }
        return sb.toString();
    }

    static String b64(byte[] b) {
        return android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP);
    }

    static byte[] unb64(String s) {
        if (s == null) return new byte[0];
        String t = s.trim();
        if (t.length() == 0) return new byte[0];
        try {
            return android.util.Base64.decode(t, android.util.Base64.DEFAULT);
        } catch (IllegalArgumentException e) {
            String u = t.replace('-', '+').replace('_', '/');
            int pad = u.length() % 4;
            if (pad != 0) {
                StringBuilder sb = new StringBuilder(u);
                for (int i = 0; i < 4 - pad; i++) sb.append('=');
                u = sb.toString();
            }
            return android.util.Base64.decode(u, android.util.Base64.DEFAULT);
        }
    }

    static byte[] md5(byte[] d) {
        try {
            return MessageDigest.getInstance("MD5").digest(d);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static byte[] sha512(byte[] d) {
        try {
            return MessageDigest.getInstance("SHA-512").digest(d);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static byte[] sm3(byte[] d) {
        SM3Digest dig = new SM3Digest();
        dig.update(d, 0, d.length);
        byte[] out = new byte[32];
        dig.doFinal(out, 0);
        return out;
    }

    static String md5HexUpper(byte[] d) {
        return hex(md5(d));
    }

    // ---- bit ops ----

    static int rol32(int v, int n) {
        n &= 31;
        return (v << n) | (v >>> (32 - n));
    }

    static int ror32(int v, int n) {
        n &= 31;
        return (v >>> n) | (v << (32 - n));
    }

    static long ror64(long v, int n) {
        n &= 63;
        return (v >>> n) | (v << (64 - n));
    }

    static int rl8(int x, int k) {
        int s = k & 7;
        return ((x << s) | (x >>> (8 - s))) & 0xFF;
    }

    static int reverseBits(int value) {
        int out = 0;
        for (int i = 0; i < 8; i++) {
            out = (out << 1) | ((value >> i) & 1);
        }
        return out;
    }

    /** Python urlencode() + the two literal replacements used by the source. */
    static String urlEncode(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(quotePlus(e.getKey())).append('=').append(quotePlus(e.getValue()));
        }
        return sb.toString().replace("+", "%20").replace("%2A", "*");
    }

    static String quotePlus(String s) {
        return quote(s, false);
    }

    static String quote(String s, boolean keepStar) {
        byte[] raw = utf8(s);
        StringBuilder sb = new StringBuilder(raw.length * 3);
        for (byte b : raw) {
            int c = b & 0xFF;
            boolean plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '.' || c == '-' || c == '~' || (keepStar && c == '*');
            if (plain) {
                sb.append((char) c);
            } else if (c == ' ' && !keepStar) {
                sb.append('+');
            } else {
                sb.append('%').append(HEX.charAt((c >> 4) & 15)).append(HEX.charAt(c & 15));
            }
        }
        return sb.toString();
    }

    // ================= md5sum_v3 =================

    private static int F(int x, int y, int z) {
        return (x & y) | ((~x) & z);
    }

    private static int G(int x, int y, int z) {
        return (x & z) | (y & (~z));
    }

    private static int H(int x, int y, int z) {
        return x ^ y ^ z;
    }

    private static int I(int x, int y, int z) {
        return y ^ (x | (~z));
    }

    static int sumMd5(byte[] data) {
        int checkSum = 0x20220420;
        for (int i = 0; i < 12; i++) {
            int temp;
            int d = data[i] & 0xFF;
            if (i % 2 == 0) {
                temp = (checkSum >>> 3) ^ checkSum;
                checkSum = d ^ (checkSum << 7);
            } else {
                temp = (checkSum >>> 5) ^ checkSum;
                checkSum = d | (checkSum << 11);
                checkSum ^= 0xFFFFFFFF;
            }
            checkSum ^= temp;
        }
        checkSum |= 4;
        checkSum ^= 0x1000000;
        return checkSum;
    }

    /** md5sum_v3: a keyed MD5 variant whose bytes come from SV2 rotated by count_v1. */
    static byte[] md5sumV3(byte[] msg, long countV2, byte[] orders, int countV1) {
        int count = (int) (countV2 & 0xFF);
        int[] sv = new int[64];
        for (int i = 0; i < 64; i++) {
            sv[i] = ror32(SV2[i], countV1);
        }
        int A = ror32(0x79e0f2fb, count);
        int B = ror32(0xc8b52570, count);
        int C = ror32(0xebc2f8cd, count);
        int D = ror32(0x7c104d93, count);
        int c2 = (int) ((countV2 + 6) & 0xFF);
        int[] end = {ror32(0x19be4866, c2), ror32(0xe85986b4, c2), ror32(0xe19b326e, c2),
                ror32(0x71d1d7d4, c2)};

        int a = A, b = B, c = C, d = D;
        int[] M = new int[16];
        for (int i = 0; i < 16; i++) {
            M[i] = (int) getLe32(msg, i * 4);
        }

        a = FF(a, b, c, d, M[orders[0] & 0xFF], 7, sv[0]);
        d = FF(d, a, b, c, M[orders[1] & 0xFF], 12, sv[1]);
        c = FF(c, d, a, b, M[orders[2] & 0xFF], 17, sv[2]);
        b = FF(b, c, d, a, M[orders[3] & 0xFF], 22, sv[3]);
        a = FF(a, b, c, d, M[orders[4] & 0xFF], 7, sv[4]);
        d = FF(d, a, b, c, M[orders[5] & 0xFF], 12, sv[5]);
        c = FF(c, d, a, b, M[orders[6] & 0xFF], 17, sv[6]);
        b = FF(b, c, d, a, M[orders[7] & 0xFF], 22, sv[7]);
        a = FF(a, b, c, d, M[orders[8] & 0xFF], 7, sv[8]);
        d = FF(d, a, b, c, M[orders[9] & 0xFF], 12, sv[9]);
        c = FF(c, d, a, b, M[orders[10] & 0xFF], 17, sv[10]);
        b = FF(b, c, d, a, M[orders[11] & 0xFF], 22, sv[11]);
        a = FF(a, b, c, d, M[orders[12] & 0xFF], 7, sv[12]);
        d = FF(d, a, b, c, M[orders[13] & 0xFF], 12, sv[13]);
        c = FF(c, d, a, b, M[orders[14] & 0xFF], 17, sv[14]);
        b = FF(b, c, d, a, M[orders[15] & 0xFF], 22, sv[15]);

        a = GG(a, b, c, d, M[orders[16] & 0xFF], 5, sv[16]);
        d = GG(d, a, b, c, M[orders[17] & 0xFF], 9, sv[17]);
        c = GG(c, d, a, b, M[orders[18] & 0xFF], 14, sv[18]);
        b = GG(b, c, d, a, M[orders[19] & 0xFF], 20, sv[19]);
        a = GG(a, b, c, d, M[orders[20] & 0xFF], 5, sv[20]);
        d = GG(d, a, b, c, M[orders[21] & 0xFF], 9, sv[21]);
        c = GG(c, d, a, b, M[orders[22] & 0xFF], 14, sv[22]);
        b = GG(b, c, d, a, M[orders[23] & 0xFF], 20, sv[23]);
        a = GG(a, b, c, d, M[orders[24] & 0xFF], 5, sv[24]);
        d = GG(d, a, b, c, M[orders[25] & 0xFF], 9, sv[25]);
        c = GG(c, d, a, b, M[orders[26] & 0xFF], 14, sv[26]);
        b = GG(b, c, d, a, M[orders[27] & 0xFF], 20, sv[27]);
        a = GG(a, b, c, d, M[orders[28] & 0xFF], 5, sv[28]);
        d = GG(d, a, b, c, M[orders[29] & 0xFF], 9, sv[29]);
        c = GG(c, d, a, b, M[orders[30] & 0xFF], 14, sv[30]);
        b = GG(b, c, d, a, M[orders[31] & 0xFF], 20, sv[31]);

        a = HH(a, b, c, d, M[orders[32] & 0xFF], 4, sv[32]);
        d = HH(d, a, b, c, M[orders[33] & 0xFF], 11, sv[33]);
        c = HH(c, d, a, b, M[orders[34] & 0xFF], 16, sv[34]);
        b = HH(b, c, d, a, M[orders[35] & 0xFF], 23, sv[35]);
        a = HH(a, b, c, d, M[orders[36] & 0xFF], 4, sv[36]);
        d = HH(d, a, b, c, M[orders[37] & 0xFF], 11, sv[37]);
        c = HH(c, d, a, b, M[orders[38] & 0xFF], 16, sv[38]);
        b = HH(b, c, d, a, M[orders[39] & 0xFF], 23, sv[39]);
        a = HH(a, b, c, d, M[orders[40] & 0xFF], 4, sv[40]);
        d = HH(d, a, b, c, M[orders[41] & 0xFF], 11, sv[41]);
        c = HH(c, d, a, b, M[orders[42] & 0xFF], 16, sv[42]);
        b = HH(b, c, d, a, M[orders[43] & 0xFF], 23, sv[43]);
        a = HH(a, b, c, d, M[orders[44] & 0xFF], 4, sv[44]);
        d = HH(d, a, b, c, M[orders[45] & 0xFF], 11, sv[45]);
        c = HH(c, d, a, b, M[orders[46] & 0xFF], 16, sv[46]);
        b = HH(b, c, d, a, M[orders[47] & 0xFF], 23, sv[47]);

        a = II(a, b, c, d, M[orders[48] & 0xFF], 6, sv[48]);
        d = II(d, a, b, c, M[orders[49] & 0xFF], 10, sv[49]);
        c = II(c, d, a, b, M[orders[50] & 0xFF], 15, sv[50]);
        b = II(b, c, d, a, M[orders[51] & 0xFF], 21, sv[51]);
        a = II(a, b, c, d, M[orders[52] & 0xFF], 6, sv[52]);
        d = II(d, a, b, c, M[orders[53] & 0xFF], 10, sv[53]);
        c = II(c, d, a, b, M[orders[54] & 0xFF], 15, sv[54]);
        b = II(b, c, d, a, M[orders[55] & 0xFF], 21, sv[55]);
        a = II(a, b, c, d, M[orders[56] & 0xFF], 6, sv[56]);
        d = II(d, a, b, c, M[orders[57] & 0xFF], 10, sv[57]);
        c = II(c, d, a, b, M[orders[58] & 0xFF], 15, sv[58]);
        b = II(b, c, d, a, M[orders[59] & 0xFF], 21, sv[59]);
        a = II(a, b, c, d, M[orders[60] & 0xFF], 6, sv[60]);
        d = II(d, a, b, c, M[orders[61] & 0xFF], 10, sv[61]);
        c = II(c, d, a, b, M[orders[62] & 0xFF], 15, sv[62]);
        b = II(b, c, d, a, M[orders[63] & 0xFF], 21, sv[63]);

        int ra = (A + a) ^ end[0];
        int rb = (B + b) ^ end[1];
        int rc = (C + c) ^ end[2];
        int rd = (D + d) ^ end[3];

        byte[] result = concat(le32(ra & 0xFFFFFFFFL), le32(rb & 0xFFFFFFFFL), le32(rc & 0xFFFFFFFFL),
                le32(rd & 0xFFFFFFFFL));
        return concat(result, le32(sumMd5(result) & 0xFFFFFFFFL));
    }

    private static int FF(int a, int b, int c, int d, int m, int s, int t) {
        return b + rol32(a + F(b, c, d) + m + t, s);
    }

    private static int GG(int a, int b, int c, int d, int m, int s, int t) {
        return b + rol32(a + G(b, c, d) + m + t, s);
    }

    private static int HH(int a, int b, int c, int d, int m, int s, int t) {
        return b + rol32(a + H(b, c, d) + m + t, s);
    }

    private static int II(int a, int b, int c, int d, int m, int s, int t) {
        return b + rol32(a + I(b, c, d) + m + t, s);
    }

    // ================= branches =================

    static int getIv(int iv, byte[] data) {
        int value = iv;
        for (int i = 0; i < data.length; i++) {
            if ((i & 1) == 0) {
                value = (value >>> 4) ^ value ^ (value << 6) ^ (data[i] & 0xFF);
            } else {
                value = ~((value >>> 7) ^ value ^ ((data[i] & 0xFF) | (value << 12)));
            }
        }
        return value;
    }

    private static byte[] branch0(int ivV0, long khronos, byte[] querySm3, byte[] bodyMd5, byte[] tsBytes) {
        int[] tt01 = {0xc4a78580, 0xb3c0fd39, 0xc58c5686, 0xc9aa3ba7, 0xf5a7adf2, 0x963c2ed1};
        int ivV1 = tt01[ivV0];

        int countV1 = (int) ((ivV1 + khronos + 1) & 0xFF);
        long countV2 = (ivV1 + khronos) & 0xFFFFFFFFL;

        int[] tt03 = new int[64];
        for (int i = 0; i < 64; i++) {
            tt03[i] = ror32(TT02[i], countV1);
        }

        int n0 = (int) ((countV2 + 2) & 7);
        byte[] pad = new byte[4];
        int[] seed = {0xfa, 0x45, 0x61, 0xd7};
        for (int i = 0; i < 4; i++) {
            int v = seed[i] | (seed[i] << 8);
            pad[i] = (byte) ((v >>> n0) & 0xFF);
        }

        int count = (int) (countV2 & 0xFF);
        int[] initValue = {
                ror32(0x7aba4fc8, count), ror32(0x67166507, count), ror32(0x6403fa00, count),
                ror32(0x340f512f, count), ror32(984304912, count), ror32((int) 3005047866L, count),
                ror32((int) 2874125293L, count), ror32((int) 2152413264L, count)};

        byte[] data = concat(querySm3, bodyMd5, tsBytes, pad, str2bytes("00000000000001a0"));
        int[] ext = new int[128];
        int base = data.length / 4;
        for (int i = 0; i < base; i++) {
            ext[i] = getBe32(data, i * 4);
        }
        int prev = ext[0];
        for (int i = 0; i < 112; i++) {
            int di1 = ext[i + 1];
            int di14 = ext[i + 14];
            int r1 = rol32(di1, 14) ^ rol32(di1, 25) ^ (di1 >>> 3);
            int r2 = rol32(di14, 13) ^ rol32(di14, 15) ^ (di14 >>> 10);
            prev = prev + ext[i + 9] + r1 + r2;
            ext[i + base] = prev;
            prev = di1;
        }

        int[] vJ;
        if (ivV0 == 5) {
            vJ = branch0Xor(initValue, ivV1, ext, tt03, 100, 2, 0, 3, 5, 4, 6, 7, 2, 1, 5);
        } else if (ivV0 == 4) {
            vJ = branch0Xor(initValue, ivV1, ext, tt03, 96, 0, 5, 6, 7, 3, 1, 2, 5, 4, 4);
        } else if (ivV0 == 3) {
            vJ = branch0Xor(initValue, ivV1, ext, tt03, 99, 3, 6, 2, 4, 5, 1, 0, 0, 7, 6);
        } else if (ivV0 == 2) {
            vJ = branch0Xor(initValue, ivV1, ext, tt03, 96, 7, 6, 2, 1, 4, 0, 5, 4, 3, 5);
        } else if (ivV0 == 1) {
            vJ = branch0Xor(initValue, ivV1, ext, tt03, 96, 0, 6, 7, 5, 3, 2, 1, 5, 4, 4);
        } else {
            vJ = branch0Xor(initValue, ivV1, ext, tt03, 101, 5, 7, 6, 3, 2, 1, 0, 5, 4, 3);
        }

        byte[] ret = new byte[32];
        for (int i = 0; i < 8; i++) {
            byte[] w = be32((vJ[i] + initValue[i]) & 0xFFFFFFFFL);
            ret[i * 4] = w[0];
            ret[i * 4 + 1] = w[1];
            ret[i * 4 + 2] = w[2];
            ret[i * 4 + 3] = w[3];
        }
        byte[] half = xor(slice(ret, 0, 16), slice(ret, 16, 16));
        return concat(half, le32(sumMd5(half) & 0xFFFFFFFFL));
    }

    private static int[] branch0Xor(int[] data, int base, int[] di, int[] tt03, int rounds, int x1, int x2,
            int x3, int x4, int x5, int x6, int x7, int x8, int x9, int x10) {
        int[] d = data.clone();
        for (int i = 0; i < rounds; i++) {
            int offset = base + i;
            int n0 = di[offset & 127];
            int n1 = ((d[x3] ^ d[x4]) & d[x1]) ^ d[x3];
            int n2 = rol32(d[x1], 26) ^ rol32(d[x1], 21) ^ rol32(d[x1], 7);
            int n3 = tt03[offset & 63];
            int n4 = n0 + n1 + n2 + n3 + d[x5];
            int n5 = rol32(d[x2], 30) ^ rol32(d[x2], 19) ^ rol32(d[x2], 10);
            int n6 = (d[x2] & d[x6]) | ((d[x2] | d[x6]) & d[x7]);
            int n7 = n5 + n6;
            int o = d[x9];
            int[] nd = new int[8];
            nd[0] = d[7];
            nd[1] = d[0];
            nd[2] = d[1];
            nd[3] = d[2];
            nd[4] = d[3];
            nd[5] = d[4];
            nd[6] = d[5];
            nd[7] = d[6];
            d = nd;
            d[x10] = n7 + n4;
            d[x8] = o + n4;
        }
        return d;
    }

    private static long[] swapV0(long[] src, long[] srcXor, long[] tt2, long[] table, int tableBase, byte[] order1,
            long[] typ) {
        long[] da0 = new long[8];
        long[] ha0 = srcXor.clone();
        for (int i = 0; i < 8; i++) {
            da0[i] = src[order1[i] & 0xFF] ^ srcXor[i];
        }
        for (int round = 0; round < 10; round++) {
            long[] rr = new long[8];
            for (int k = 0; k < 8; k++) {
                rr[k] = r00(ha0[k], ha0[(k + 1) & 7], ha0[(k + 2) & 7], ha0[(k + 3) & 7], ha0[(k + 4) & 7],
                        ha0[(k + 5) & 7], ha0[(k + 6) & 7], ha0[(k + 7) & 7], 0L, table, tableBase);
            }
            rr[7] = rr[7] ^ tt2[round + 1];

            long[] d = da0.clone();
            for (int k = 0; k < 8; k++) {
                da0[k] = r00(d[k], d[(k + 1) & 7], d[(k + 2) & 7], d[(k + 3) & 7], d[(k + 4) & 7],
                        d[(k + 5) & 7], d[(k + 6) & 7], d[(k + 7) & 7], rr[k], table, tableBase);
            }
            ha0 = rr;
        }
        if (typ == null) {
            src[0] = da0[0] ^ srcXor[0] ^ src[0];
            src[1] = da0[7] ^ srcXor[1] ^ src[1];
            src[2] = da0[6] ^ srcXor[2] ^ src[2];
            src[3] = da0[5] ^ srcXor[3] ^ src[3];
            src[4] = da0[4] ^ srcXor[4] ^ src[4];
            src[5] = da0[3] ^ srcXor[5] ^ src[5];
            src[6] = da0[2] ^ srcXor[6] ^ src[6];
            src[7] = da0[1] ^ srcXor[7] ^ src[7];
        } else {
            src[0] = da0[7] ^ typ[1];
            src[1] = da0[6] ^ typ[2];
            src[2] = da0[5] ^ typ[3];
            src[3] = da0[4] ^ typ[4];
            src[4] = da0[3] ^ typ[5];
            src[5] = da0[2] ^ typ[6];
            src[6] = da0[1] ^ typ[7] ^ src[7];
            src[7] = da0[0] ^ typ[0];
        }
        return src;
    }

    private static long r00(long r0, long r1, long r2, long r3, long r4, long r5, long r6, long r7, long tt,
            long[] table, int base) {
        long x = table[base + (int) ((r0 >> 56) & 0xFF)];
        r1 = (r1 >> 45) & 2040;
        if (tt != 0) {
            x = x ^ tt;
        }
        x = x ^ table[base + (int) ((r1 + 2048) >> 3)];
        r2 = (r2 >> 37) & 2040;
        x = x ^ table[base + (int) ((r2 + 4096) >> 3)];
        r3 = (r3 >> 29) & 2040;
        x = x ^ table[base + (int) ((r3 + 6144) >> 3)];
        r4 = (r4 >> 21) & 2040;
        x = x ^ table[base + (int) ((r4 + 8192) >> 3)];
        r5 = (r5 >> 13) & 2040;
        x = x ^ table[base + (int) ((r5 + 10240) >> 3)];
        r6 = (r6 >> 8) & 255;
        x = x ^ table[base + (int) ((8 * r6 + 12288) >> 3)];
        r7 = r7 & 255;
        x = x ^ table[base + (int) ((8 * r7 + 14336) >> 3)];
        return x;
    }

    private static byte[] branch1(int ivV0, long khronos, byte[] querySm3, byte[] bodyMd5, byte[] tsBytes) {
        int[] tt1i = {0x808a9c79, 0xf079807e, 0xbadf79c5, 0xa785d3ff, 0x82d8438c};
        int ivV1 = tt1i[ivV0];

        int cV1Count = (int) ((ivV1 + khronos) & 0xFF);
        long cV1 = ror64(khronos, cV1Count);

        int orderOff = ivV0 * 8;
        byte[] order1 = slice(ORDER1, orderOff, 8);

        int rot = (int) ((ivV1 + khronos + 1) & 63);
        long[] tt1 = {0x87aeea5dab37cd6bL, 0x7ff48becb4f54087L, 0xb0724c06706bbd5dL, 0x1fe5dfb1143e328dL,
                0x1a2331d00af4f1f2L, 0xcaff7131bb1e71baL, 0x33385e1042752218L, 0xff01ed65d4a441fbL,
                0x0adb1ec8828c80e8L, 0x62475d12f4e06fe7L, 0x0bd0b238da4fe72L};
        long[] tt2 = new long[11];
        for (int i = 0; i < 11; i++) {
            tt2[i] = ror64(tt1[i], rot);
        }

        byte[] toSign = concat(querySm3, bodyMd5, tsBytes, new byte[]{(byte) 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        long[] src = new long[toSign.length / 8];
        for (int i = 0; i < src.length; i++) {
            src[i] = getBe64(toSign, i * 8);
        }
        long[] srcXor = new long[8];
        for (int i = 0; i < 8; i++) {
            srcXor[i] = cV1;
        }
        long[] table = HgTable.longs();
        int tableBase = ivV0 * 2048;

        swapV0(src, srcXor, tt2, table, tableBase, order1, null);

        long[] data = new long[8];
        data[7] = 416;
        long[] srcXor2 = {src[4], src[3], src[2], src[1], src[0], src[7], src[6], src[5]};
        swapV0(data, srcXor2, tt2, table, tableBase, order1, src);

        byte[] ret = new byte[32];
        int n = 0;
        for (int i = 7; i >= 0; i--) {
            byte[] pp = le64(data[i]);
            ret[n] = pp[1];
            ret[n + 1] = pp[3];
            ret[n + 2] = pp[5];
            ret[n + 3] = pp[6];
            n += 4;
        }
        for (int i = 0; i < 16; i++) {
            ret[i] ^= ret[i + 16];
        }
        byte[] half = slice(ret, 0, 16);
        return concat(half, le32(sumMd5(half) & 0xFFFFFFFFL));
    }

    private static long getBe64(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) {
            v = (v << 8) | (b[off + i] & 0xFFL);
        }
        return v;
    }

    private static byte[] branch2(int iv, long khronos, byte[] querySm3, byte[] bodyMd5, byte[] tsBytes) {
        int n0 = (iv & 13) * 86;
        int ivV0 = ((n0 >> 15) & 0xFF) + ((n0 >> 8) & 0xFF);
        int[] t001 = {0x8980f29b, 0xeb549c7f, 0xb08726db, 0xd40cb5e6, 0xe8f559e4};
        int n1 = t001[ivV0];
        int countV1 = (int) ((n1 + khronos + 1) & 0xFF);
        long countV2 = (n1 + khronos) & 0xFFFFFFFFL;
        int shift = (int) ((countV2 + 5) & 7);
        byte[] pad = new byte[8];
        int[] seed = {0x84, 0x96, 0x77, 0x9d, 0xd4, 0x15, 0x0b, 0xf8};
        for (int i = 0; i < 8; i++) {
            int v = seed[i] | (seed[i] << 8);
            pad[i] = (byte) ((v >>> shift) & 0xFF);
        }
        byte[] data = concat(querySm3, bodyMd5, tsBytes, pad, str2bytes("a0010000"));
        int idx = ivV0 << 6;
        byte[] orders = slice(ORDER2, idx, 64);
        return md5sumV3(data, countV2, orders, countV1);
    }

    static byte[] hashF13(byte[] querySm3, byte[] bodyMd5, byte[] tsBytes, long khronos) {
        int iv = getIv(0x20230928, querySm3);
        iv = getIv(iv, bodyMd5);
        iv = getIv(iv, tsBytes);
        int ivV0 = (((iv & 15) * 171) >> 9);
        int branch = (iv & 15) - ((ivV0 * 3) & 0xFF);
        if (branch == 0) {
            return branch0(ivV0, khronos, querySm3, bodyMd5, tsBytes);
        } else if (branch == 1) {
            return branch1(ivV0, khronos, querySm3, bodyMd5, tsBytes);
        } else if (branch == 2) {
            return branch2(iv, khronos, querySm3, bodyMd5, tsBytes);
        }
        throw new RuntimeException("no branch: " + branch);
    }

    // ================= gorgon / helios / medusa =================

    private static byte[] xgRc4(byte[] data, byte[] key) {
        int[] table = new int[256];
        for (int i = 0; i < 256; i++) {
            table[i] = i;
        }
        int j = 0;
        for (int i = 0; i < 256; i++) {
            j = (j + table[i] + (key[i % key.length] & 0xFF)) & 0xFF;
            table[i] = table[j];
        }
        int i2 = 0;
        j = 0;
        byte[] out = new byte[data.length];
        for (int index = 0; index < data.length; index++) {
            i2 = (i2 + 1) & 0xFF;
            int x = table[i2];
            j = (j + x) & 0xFF;
            int y = table[j];
            table[i2] = y;
            out[index] = (byte) (data[index] ^ table[(y + y) & 0xFF]);
        }
        return out;
    }

    static String encryptGorgon(byte[] body, String query, long khronos, int xgRand, String dataType) {
        String bodyMd5 = (body != null && body.length > 0) ? md5HexUpper(body).toLowerCase() : "";
        byte[] head = slice(md5(utf8(query)), 0, 4);
        byte[] bodyHead = bodyMd5.isEmpty() ? new byte[4] : slice(str2bytes(bodyMd5), 0, 4);
        byte[] data = concat(head, bodyHead, new byte[4], le32(SDK_VERSION), be32(khronos));
        byte[] key = new byte[]{(byte) 0x4A, (byte) (320 & 0xFF), 0x16, (byte) ((xgRand >> 8) & 0xFF), 0x47, 0x6C,
                1, (byte) (xgRand & 0xFF)};
        byte[] result = xgRc4(data, key);
        for (int i = 0; i < result.length; i++) {
            int value = ((result[i] & 0xFF) >> 4) | ((result[i] & 0xFF) << 4);
            value &= 0xFF;
            int following = i + 1 < result.length ? (result[i + 1] & 0xFF) : (result[0] & 0xFF);
            result[i] = (byte) ((~(reverseBits(following ^ value) ^ 20)) & 0xFF);
        }
        byte[] out = concat(new byte[]{(byte) 0x84, 0x04}, le16(xgRand), le16(320), result);
        return hex(out);
    }

    private static byte[] be32(long v) {
        return new byte[]{(byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v};
    }

    private static byte[] le16(int v) {
        return new byte[]{(byte) v, (byte) (v >> 8)};
    }

    static String encryptHelios(long khronos, int randValue) {
        int value = randValue != 0 ? randValue : RND.nextInt();
        byte[] seed = concat(le32(value & 0xFFFFFFFFL), utf8("8662"));
        byte[] digest = md5(seed);
        byte[] keys = utf8(hex(digest).toLowerCase());
        List<Long> table = new ArrayList<>();
        List<Long> words = new ArrayList<>();
        table.add(getLe64(keys, 0));
        for (int i = 0; i < 32; i += 8) {
            words.add(getLe64(keys, i));
        }
        long first = words.get(0);
        long second = words.get(1);
        words = new ArrayList<>(words.subList(2, words.size()));
        for (int index = 0; index < 34; index++) {
            long value2 = ror64(second, 8);
            value2 = (value2 + first);
            value2 = (value2 ^ index);
            words.add(value2);
            value2 ^= ror64(first, 61);
            table.add(value2);
            first = value2;
            second = words.remove(0);
        }
        byte[] raw = utf8(khronos + "-1588093228-8662");
        int padding = 16 - raw.length % 16;
        byte[] pad = new byte[padding];
        for (int i = 0; i < padding; i++) {
            pad[i] = (byte) padding;
        }
        raw = concat(raw, pad);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int off = 0; off < raw.length; off += 16) {
            long left = getLe64(raw, off);
            long right = getLe64(raw, off + 8);
            for (int index = 0; index < 34; index++) {
                right = table.get(index) ^ (left + ror64(right, 8));
                left = right ^ ror64(left, 61);
            }
            out.write(le64(left), 0, 8);
            out.write(le64(right), 0, 8);
        }
        return b64(concat(le32(value & 0xFFFFFFFFL), out.toByteArray()));
    }

    static byte[] varint(long value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (value > 0x7F) {
            out.write((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        out.write((int) value);
        return out.toByteArray();
    }

    static long sint(long value) {
        return value >= 0 ? (value << 1) : ((value << 1) ^ -1L);
    }

    /** protoField with kind: "i" scalar sint, "b" bytes, "s" string, "f" float. */
    static byte[] pField(int field, Object value, String kind) {
        if (value == null) {
            return new byte[0];
        }
        if ("s".equals(kind)) {
            String s = (String) value;
            if (s.isEmpty()) {
                return new byte[0];
            }
            byte[] raw = utf8(s);
            return concat(varint((field << 3) | 2), varint(raw.length), raw);
        }
        if ("b".equals(kind)) {
            byte[] raw = (byte[]) value;
            if (raw.length == 0) {
                return new byte[0];
            }
            return concat(varint((field << 3) | 2), varint(raw.length), raw);
        }
        if ("i".equals(kind)) {
            long v = ((Number) value).longValue();
            if (v == 0) {
                return new byte[0];
            }
            return concat(varint(field << 3), varint(sint(v)));
        }
        if ("f".equals(kind)) {
            float f = ((Number) value).floatValue();
            if (f == 0f) {
                return new byte[0];
            }
            int bits = Float.floatToIntBits(f);
            return concat(varint((field << 3) | 5), le32(bits & 0xFFFFFFFFL));
        }
        throw new RuntimeException("bad proto kind " + kind);
    }

    static byte[] proto(Object[]... fields) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Object[] f : fields) {
            byte[] part = pField((Integer) f[0], f[1], (String) f[2]);
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    private static byte[] encodeRequest() {
        return proto(new Object[]{1, 111, "i"}, new Object[]{2, 10, "i"}, new Object[]{3, 694367, "i"},
                new Object[]{5, 586952199, "i"});
    }

    private static byte[] encodeDevice(Map<String, Object> d) {
        return proto(
                new Object[]{1, d.get("d1"), "i"}, new Object[]{2, d.get("collect_stat"), "i"},
                new Object[]{3, d.get("aid"), "s"}, new Object[]{4, d.get("device_id"), "s"},
                new Object[]{5, d.get("sec_device_token"), "s"}, new Object[]{6, d.get("app_version"), "s"},
                new Object[]{7, d.get("battery"), "i"}, new Object[]{8, d.get("battery2"), "i"},
                new Object[]{9, d.get("battery_health"), "i"}, new Object[]{10, d.get("battery_changed"), "i"},
                new Object[]{11, d.get("network"), "s"}, new Object[]{12, d.get("tz"), "s"},
                new Object[]{13, d.get("lan"), "s"}, new Object[]{14, d.get("cpu"), "i"},
                new Object[]{15, d.get("resolution"), "s"}, new Object[]{16, d.get("sdcard"), "f"},
                new Object[]{17, d.get("sdcard_used"), "f"}, new Object[]{18, d.get("memory"), "f"},
                new Object[]{19, d.get("memory2"), "f"}, new Object[]{20, d.get("data"), "f"},
                new Object[]{21, d.get("data_used"), "f"}, new Object[]{22, d.get("os_version"), "s"},
                new Object[]{23, d.get("brightness"), "i"}, new Object[]{24, d.get("volume"), "i"},
                new Object[]{25, d.get("ts"), "i"}, new Object[]{26, d.get("ts2"), "i"},
                new Object[]{27, d.get("ts3"), "i"}, new Object[]{28, d.get("ts4"), "i"},
                new Object[]{29, d.get("usb"), "i"}, new Object[]{30, d.get("hw_version"), "s"},
                new Object[]{31, d.get("brand"), "s"}, new Object[]{32, d.get("board"), "s"},
                new Object[]{33, d.get("product_name"), "s"}, new Object[]{34, d.get("product_device"), "s"},
                new Object[]{35, d.get("product_manufacturer"), "s"}, new Object[]{36, d.get("hardware"), "s"},
                new Object[]{38, d.get("unknown38"), "i"}, new Object[]{40, d.get("unknown40"), "i"});
    }

    private static byte[] encodeEnv(Map<String, Object> env) {
        Map<String, Object> report = (Map<String, Object>) env.get("report");
        byte[] reportMsg = proto(
                new Object[]{1, report.get("time"), "i"}, new Object[]{2, report.get("state"), "i"},
                new Object[]{4, report.get("code"), "i"}, new Object[]{5, report.get("times"), "i"},
                new Object[]{6, report.get("unknown6"), "i"});
        return proto(
                new Object[]{1, env.get("launch_time"), "i"}, new Object[]{2, env.get("unknown2"), "i"},
                new Object[]{3, env.get("unknown3"), "i"}, new Object[]{5, env.get("unknown5"), "i"},
                new Object[]{6, env.get("version"), "s"}, new Object[]{7, env.get("pid"), "i"},
                new Object[]{12, encodeDevice((Map<String, Object>) env.get("device")), "b"},
                new Object[]{13, reportMsg, "b"}, new Object[]{14, env.get("app_version"), "s"},
                new Object[]{15, env.get("unknown15"), "i"}, new Object[]{16, env.get("unknown16"), "i"},
                new Object[]{18, env.get("unknown18"), "i"}, new Object[]{19, env.get("unknown19"), "i"},
                new Object[]{20, env.get("unknown20"), "i"}, new Object[]{21, env.get("unknown21"), "i"});
    }

    private static byte[] encodeMedusa(Map<String, Object> v) {
        return proto(
                new Object[]{1, v.get("magic"), "b"}, new Object[]{2, v.get("version"), "i"},
                new Object[]{3, v.get("rand"), "i"}, new Object[]{4, v.get("ms_app_id"), "s"},
                new Object[]{5, v.get("device_id"), "s"}, new Object[]{6, v.get("license_id"), "s"},
                new Object[]{7, v.get("app_version"), "s"}, new Object[]{8, v.get("sdk_version_str"), "s"},
                new Object[]{9, v.get("sdk_version"), "i"}, new Object[]{10, v.get("xg_seed_bytes"), "b"},
                new Object[]{12, v.get("time"), "i"}, new Object[]{13, v.get("query_body_ts_hash"), "b"},
                new Object[]{14, v.get("query_sm3"), "b"},
                new Object[]{15, encodeRequest(), "b"}, new Object[]{16, v.get("sec_device_token"), "s"},
                new Object[]{17, v.get("time2"), "i"}, new Object[]{18, v.get("lanusk_hash"), "b"},
                new Object[]{19, v.get("query_body_hash_sm3"), "b"}, new Object[]{20, v.get("psk_version"), "s"},
                new Object[]{21, v.get("call_type"), "i"},
                new Object[]{23, encodeEnv((Map<String, Object>) v.get("env")), "b"},
                new Object[]{24, v.get("unknown24"), "s"}, new Object[]{26, v.get("original"), "s"});
    }

    static byte[] xmxorTwo(byte[] data, byte[] key) {
        byte[] encoded = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            int position = (i * 4) & 28;
            int d0 = key[position] & 0xFF;
            int d1 = key[position + 1] & 0xFF;
            int d2 = ((rl8(data[i] & 0xFF, 4) + d0) & 0xFF) ^ d1;
            d2 = rl8((~d2) & 0xFF, 3);
            d2 = (((d2 + d1) & 0xFF)) ^ d0;
            encoded[data.length - i - 1] = (byte) ((~d2) & 0xFF);
        }
        return encoded;
    }

    static byte[] xmxor(byte[] data, byte[] key) {
        byte[] value = xmxorTwo(data, key);
        int lastFlag = (value[value.length - 1] ^ value[value.length - 2]) & 0xFF;
        int data0 = value[0] & 0xFF;
        value[0] = (byte) (((~lastFlag) + (value[0] & 0xFF)) & 0xFF);
        value[1] = (byte) ((((value[0] & 0xFF) ^ (value[value.length - 1] & 0xFF) ^ 254)
                + (value[1] & 0xFF)) & 0xFF);
        value[2] = (byte) (((value[2] & 0xFF) + ((lastFlag - data0) ^ rl8(value[1] & 0xFF, 3) ^ 2)) & 0xFF);
        for (int i = 0; i < value.length - 4; i++) {
            int temp = rl8(value[i + 2] & 0xFF, 3) ^ (value[i + 1] & 0xFF) ^ (i + 3);
            value[i + 3] = (byte) (((~temp) + (value[i + 3] & 0xFF)) & 0xFF);
        }
        value[value.length - 1] ^= value[value.length - 2];
        int sum = 0;
        for (int i = 1; i < value.length; i++) {
            sum = (sum + (value[i] & 0xFF)) & 0xFF;
        }
        value[0] = (byte) ((((value[0] & 0xFF) ^ (value[1] & 0xFF)) + sum) & 0xFF);
        return value;
    }

    static String genMedusa(String url, Map<String, String> urlParams, Map<String, String> devices,
            byte[] body, long khronos, String dataType) {
        long now = System.currentTimeMillis() / 1000;
        int[] r = {RND.nextInt(), 100 + RND.nextInt(21), 10001 + RND.nextInt(1000), RND.nextInt(),
                RND.nextInt()};
        return genMedusa(url, urlParams, devices, body, khronos, dataType, now, r);
    }

    static String genMedusa(String url, Map<String, String> urlParams, Map<String, String> devices,
            byte[] body, long khronos, String dataType, long reportTime, int[] r) {
        byte[] bodyMd5 = body != null && body.length > 0 ? md5(body) : new byte[16];
        byte[] tsBytes = le32(khronos);
        String query = url.contains("?") ? url.substring(url.indexOf('?') + 1) : "";
        byte[] querySm3 = sm3(utf8(query));
        byte[] queryBodyHash = sm3(concat(utf8(query), bodyMd5, utf8("none")));

        String deviceId = first(devices.get("device_id"), urlParams.get("device_id"), urlParams.get("did"), "");
        String versionName = first(devices.get("version_name"), urlParams.get("version_name"), "7.3.5.32");
        String deviceModel = first(devices.get("device_model"), urlParams.get("device_type"), "");
        String brand = first(devices.get("device_brand"), urlParams.get("device_brand"), "");
        String secDeviceToken = first(devices.get("sec_device_token"), "");
        String deviceSecDeviceToken = first(devices.get("device_sec_device_token"), "");

        int protoRand = r[0];
        int launchTime = r[1];
        int processId = r[2];

        Map<String, Object> device = new LinkedHashMap<>();
        device.put("d1", 1);
        device.put("collect_stat", 2);
        device.put("aid", "8662");
        device.put("device_id", deviceId);
        device.put("sec_device_token", deviceSecDeviceToken);
        device.put("app_version", "!noperm!");
        device.put("battery", -888888);
        device.put("battery2", -888888);
        device.put("battery_health", 3);
        device.put("battery_changed", -888888);
        device.put("network", "!notset!");
        device.put("tz", "Asia/Shanghai,8");
        device.put("lan", "zh_CN");
        device.put("cpu", 4);
        device.put("sdcard", 255.24993896484375f);
        device.put("sdcard_used", 35.58599090576172f);
        device.put("memory", 3.467449188232422f);
        device.put("memory2", 3.467449188232422f);
        device.put("data", 255.1754913330078f);
        device.put("data_used", 42.17544174194336f);
        device.put("os_version", first(devices.get("os_version"), urlParams.get("os_version"), ""));
        device.put("brightness", 41);
        device.put("volume", 36);
        device.put("ts", REPORT_TS);
        device.put("ts2", REPORT_TS);
        device.put("ts3", REPORT_TS);
        device.put("ts4", REPORT_TS + 2);
        device.put("usb", -1);
        device.put("hw_version", deviceModel);
        device.put("brand", brand);
        device.put("board", deviceModel);
        device.put("product_name", deviceModel);
        device.put("product_device", first(devices.get("device_manufacturer"), brand));
        device.put("product_manufacturer", brand);
        device.put("hardware", brand);
        device.put("unknown38", 31);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("time", reportTime);
        report.put("state", -2);
        report.put("code", 200);
        report.put("times", 0);
        report.put("unknown6", 0);

        Map<String, Object> env = new LinkedHashMap<>();
        env.put("launch_time", launchTime);
        env.put("unknown2", 146331399);
        env.put("unknown3", 146331396);
        env.put("unknown5", 7);
        env.put("version", "v04.06.04.03-bugfix");
        env.put("pid", processId);
        env.put("device", device);
        env.put("report", report);
        env.put("app_version", versionName);

        Map<String, Object> values = new LinkedHashMap<>();
        values.put("magic", MEDUSA_MAGIC);
        values.put("version", 3);
        values.put("rand", protoRand);
        values.put("ms_app_id", "8662");
        values.put("device_id", deviceId);
        values.put("license_id", "1588093228");
        values.put("app_version", versionName);
        values.put("sdk_version_str", "v04.06.04-ml-android");
        values.put("sdk_version", SDK_VERSION);
        values.put("xg_seed_bytes", str2bytes("4001000000000000"));
        values.put("time", khronos);
        byte[] f13 = hashF13(querySm3, bodyMd5, tsBytes, khronos);
        values.put("query_body_ts_hash", f13);
        values.put("query_sm3", slice(querySm3, 0, 6));
        values.put("sec_device_token", secDeviceToken);
        values.put("time2", khronos);
        values.put("lanusk_hash", new byte[0]);
        values.put("query_body_hash_sm3", queryBodyHash);
        values.put("psk_version", "none");
        values.put("call_type", CALL_TYPE);
        values.put("env", env);
        values.put("unknown24",
                "{\"cmr\":16777216,\"cmr2\":16777216,\"un_h\":1879194040,\"vpn\":0,\"kd\":0,\"fkd\":3672518972,"
                        + "\"pd\":-1872573247,\"dyn\":\"\",\"do\":0,\"tk\":true}");

        byte[] protoBytes = encodeMedusa(values);
        int hashRand = r[3];
        int xmRand = r[4];
        byte[][] keySeed = getKeyHash(hashRand);
        byte[] mixed = xmxor(protoBytes, keySeed[0]);
        mixed = concat(str2bytes("4001000000000000"), mixed);
        mixed = reverse(mixed);
        for (int i = 0; i < mixed.length; i++) {
            mixed[i] ^= keySeed[1][(~i) & 3];
        }
        byte[] hashBytes = le32(hashRand & 0xFFFFFFFFL);
        int checkBit = ((querySm3[0] & 63) << 14) | 0x18000001 | ((f13[0] & 63) << 8);
        mixed = concat(new byte[]{0x35}, le32(xmRand & 0xFFFFFFFFL), le32(checkBit & 0xFFFFFFFFL), mixed,
                new byte[]{hashBytes[2], hashBytes[3]});
        AesV3 aes = new AesV3(CONFIG_KEY, khronos);
        mixed = aes.encrypt(mixed, CONFIG_IV);

        byte[] version = str2bytes("03000000f7e85ffad7d7dc3bd62ac87057cf6118");
        byte[] versionOr = new byte[20];
        for (int i = 0; i < 20; i += 4) {
            int v = (int) getLe32(version, i) ^ (int) khronos;
            byte[] w = le32(v & 0xFFFFFFFFL);
            System.arraycopy(w, 0, versionOr, i, 4);
        }
        return b64(concat(versionOr, new byte[]{hashBytes[0], hashBytes[1]}, le16(256), mixed));
    }

    private static String first(String a, String b) {
        if (a != null && !a.isEmpty()) {
            return a;
        }
        return b == null ? "" : b;
    }

    private static String first(String a, String b, String c) {
        if (a != null && !a.isEmpty()) {
            return a;
        }
        if (b != null && !b.isEmpty()) {
            return b;
        }
        return c == null ? "" : c;
    }

    private static String first(String a, String b, String c, String d) {
        String v = first(a, b, c);
        return v.isEmpty() ? (d == null ? "" : d) : v;
    }

    static byte[][] getKeyHash(int rand) {
        byte[] toHash = new byte[68];
        System.arraycopy(SIGN_KEY, 0, toHash, 0, 32);
        byte[] r = le32(rand & 0xFFFFFFFFL);
        System.arraycopy(r, 0, toHash, 32, 4);
        System.arraycopy(SIGN_KEY, 0, toHash, 36, 32);
        int d1 = (rand >> 16) & 0xFF;
        int d2 = (d1 << 11) | ((rand >>> 24) & 0xFF);
        d2 ^= (d1 >> 5) ^ d1;
        d2 = ~d2;
        return new byte[][]{sm3(toHash), le32(d2 & 0xFFFFFFFFL)};
    }

    // ================= AES_V3 =================

    static final class AesV3 {
        private static final int[][] R_CON = {{1, 0, 2, 3}, {1, 3, 0, 2}, {0, 1, 3, 2}, {1, 0, 2, 3}};
        private static final int[][] R_CON2 = {{1, 0, 2, 3}, {2, 0, 3, 1}, {0, 1, 3, 2}, {1, 0, 2, 3}};
        private static final int[][] R_ORDERS = {
                {0, 9, 14, 11, 4, 13, 2, 7, 8, 1, 6, 15, 12, 5, 10, 3},
                {0, 9, 14, 15, 4, 13, 2, 7, 8, 1, 6, 3, 12, 5, 10, 11},
                {0, 9, 14, 7, 4, 13, 2, 11, 8, 1, 6, 3, 12, 5, 10, 15},
                {0, 9, 14, 11, 4, 13, 2, 7, 8, 1, 6, 15, 12, 5, 10, 3}};
        private static final int[] INIT_VALUES = {0xca025ddc, 0x823dc546, 0xc9420583, 0xc298225f};

        private final int word;
        private final byte[] sbox;
        private final byte[] invSbox;
        private final int[] con;
        private final int[] con2;
        private final int[] order;
        private final byte[] keyMat;
        private final int initValue;

        AesV3(byte[] key, long khronos) {
            word = (int) (khronos & 3);
            sbox = slice(SBOX_V3, word << 8, 256);
            invSbox = slice(INV_SBOX_V3, word << 8, 256);
            con = R_CON[word];
            con2 = R_CON2[word];
            order = R_ORDERS[word];
            initValue = INIT_VALUES[word];
            keyMat = expandKey(key);
        }

        private byte[] expandKey(byte[] aesKey) {
            byte[] mk = new byte[48];
            byte[] seed = le32(initValue & 0xFFFFFFFFL);
            for (int i = 0; i < 16; i++) {
                mk[i] = seed[i & 3];
            }
            for (int i = 0; i < 16; i++) {
                mk[i] ^= aesKey[i];
            }
            int rounds = 8;
            for (int i = 4; i < 12; i++) {
                int idx = 4 * (i - 1);
                int k0 = mk[idx] & 0xFF;
                int k1 = mk[idx + 1] & 0xFF;
                int k2 = mk[idx + 2] & 0xFF;
                int k3 = mk[idx + 3] & 0xFF;
                if ((i & 3) == 0) {
                    int k00 = (initValue >> (rounds & 24)) ^ (sbox[k1] & 0xFF);
                    k1 = sbox[k2] & 0xFF;
                    k2 = sbox[k3] & 0xFF;
                    k3 = sbox[k0] & 0xFF;
                    k0 = k00 & 0xFF;
                }
                rounds += 2;
                mk[idx + 4] = (byte) (k0 ^ mk[idx - 12]);
                mk[idx + 5] = (byte) (k1 ^ mk[idx - 11]);
                mk[idx + 6] = (byte) (k2 ^ mk[idx - 10]);
                mk[idx + 7] = (byte) (k3 ^ mk[idx - 9]);
            }
            return mk;
        }

        private static byte[] sumData(byte[] data) {
            byte[] key = new byte[32];
            for (int i = 0; i < 31; i++) {
                int idx = i * 8;
                int n0 = ((data[idx] & 0xFF) >> 4) & 2;
                int n1 = n0 | ((data[idx + 1] & 0xFF) & 64);
                int n2 = n1 | ((data[idx + 2] & 0xFF) >> 2 & 1);
                int n3 = n2 | ((data[idx + 3] & 0xFF) << 3 & 0x80);
                int n4 = n3 | ((data[idx + 4] & 0xFF) >> 1 & 4);
                int n5 = n4 | ((data[idx + 5] & 0xFF) << 3 & 16);
                int n6 = n5 | ((data[idx + 6] & 0xFF) << 5 & 32);
                int n7 = n6 | ((data[idx + 7] & 0xFF) >> 4 & 8);
                key[i] = (byte) (n7 & 0xFF);
            }
            key[31] = 1;
            return key;
        }

        private static byte[] mixColumns(byte[] data, byte[] key) {
            byte[] out = data.clone();
            for (int i = 0; i < 31; i++) {
                int kk = key[i] & 0xFF;
                int idx = i * 8;
                out[idx] = (byte) (((out[idx] & 0xDF)) | ((kk << 4) & 0xFF & 32));
                out[idx + 1] = (byte) (((out[idx + 1] & 0xBF)) | (kk & 64));
                out[idx + 2] = (byte) (((out[idx + 2] & 0xFB)) | ((kk * 4) & 4));
                out[idx + 3] = (byte) (((out[idx + 3] & 0xEF)) | ((kk >> 3) & 16));
                out[idx + 4] = (byte) (((out[idx + 4] & 0xF7)) | ((kk + kk) & 8));
                out[idx + 5] = (byte) (((out[idx + 5] & 0xFD)) | ((kk >> 3) & 2));
                out[idx + 6] = (byte) (((out[idx + 6] & 0xFE)) | ((kk >> 5) & 1));
                out[idx + 7] = (byte) (((out[idx + 7] & 0x7F)) | ((kk << 4) & 0xFF & 0x80));
            }
            return out;
        }

        byte[] encrypt(byte[] data, byte[] iv) {
            byte[] plaintext = sumData(data);
            ByteArrayOutputStream keyOut = new ByteArrayOutputStream();
            byte[] previous = iv;
            for (int off = 0; off < plaintext.length; off += 16) {
                byte[] block = substr(plaintext, off, 16);
                byte[] x = xor(block, previous);
                byte[] enc = encryptBlock(x);
                keyOut.write(enc, 0, enc.length);
                previous = enc;
            }
            byte[] key = keyOut.toByteArray();
            byte[] out = mixColumns(data, key);
            return concat(new byte[]{key[key.length - 1]}, out);
        }

        private static byte[] substr(byte[] src, int off, int len) {
            byte[] out = new byte[len];
            System.arraycopy(src, off, out, 0, len);
            return out;
        }

        private byte[] encryptBlock(byte[] plaintext) {
            byte[] s = plaintext.clone();
            addRoundKeyCon(s, 0, con2);
            for (int i = 1; i <= 2; i++) {
                subBytes(s);
                shiftRows(s);
                if (i == 1) {
                    shiftRowsCon(s, con2);
                    mixState(s);
                }
                addRoundKeyCon(s, i * 16, con2);
            }
            addRoundKey(s, 16);
            return s;
        }

        private void addRoundKey(byte[] s, int kOff) {
            for (int i = 0; i < 16; i++) {
                s[i] ^= keyMat[kOff + i];
            }
        }

        private void addRoundKeyCon(byte[] s, int kOff, int[] c) {
            for (int i = 0; i < 4; i++) {
                for (int j = 0; j < 4; j++) {
                    s[i * 4 + j] ^= keyMat[kOff + i * 4 + c[j]];
                }
            }
        }

        private void subBytes(byte[] s) {
            for (int i = 0; i < 16; i++) {
                s[i] = sbox[s[i] & 0xFF];
            }
            byte[] rows = new byte[16];
            for (int i = 0; i < 4; i++) {
                System.arraycopy(s, con2[i] * 4, rows, i * 4, 4);
            }
            System.arraycopy(rows, 0, s, 0, 16);
        }

        private void shiftRows(byte[] s) {
            byte[] bs = s.clone();
            for (int i = 0; i < 16; i++) {
                s[i] = bs[order[i]];
            }
        }

        private void shiftRowsCon(byte[] s, int[] c) {
            byte[] rows = new byte[16];
            for (int i = 0; i < 4; i++) {
                for (int j = 0; j < 4; j++) {
                    rows[i * 4 + j] = s[i * 4 + c[j]];
                }
            }
            System.arraycopy(rows, 0, s, 0, 16);
        }

        private static int xtime(int a) {
            return ((a << 1) ^ ((a & 0x80) != 0 ? 0x1B : 0)) & 0xFF;
        }

        private void mixState(byte[] a) {
            for (int i = 0; i < 4; i++) {
                int t = a[i] ^ a[4 + i] ^ a[8 + i] ^ a[12 + i];
                int u = a[i] & 0xFF;
                a[i] ^= t ^ xtime((a[i] & 0xFF) ^ (a[4 + i] & 0xFF));
                a[4 + i] ^= t ^ xtime((a[4 + i] & 0xFF) ^ (a[8 + i] & 0xFF));
                a[8 + i] ^= t ^ xtime((a[8 + i] & 0xFF) ^ (a[12 + i] & 0xFF));
                a[12 + i] ^= t ^ xtime((a[12 + i] & 0xFF) ^ u);
            }
        }
    }

    // ================= request signing =================

    static final class Signed {
        final Map<String, String> headers;
        final String url;

        Signed(Map<String, String> headers, String url) {
            this.headers = headers;
            this.url = url;
        }
    }

    static final class ParamsUrl {
        final String url;
        final LinkedHashMap<String, String> params;

        ParamsUrl(String url, LinkedHashMap<String, String> params) {
            this.url = url;
            this.params = params;
        }
    }

    static ParamsUrl getParamsEncryptUrl(String url, Map<String, String> params, Map<String, String> devices) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>(params);
        for (Map.Entry<String, String> e : devices.entrySet()) {
            String k = e.getKey();
            if (result.containsKey(k)) {
                result.put(k, e.getValue());
            } else if ("device_id".equals(k) && result.containsKey("did")) {
                result.put("did", e.getValue());
            }
        }
        long now = System.currentTimeMillis() / 1000;
        result.put("ts", String.valueOf(now));
        result.put("_rticket", String.valueOf(System.currentTimeMillis()));
        int q = url.indexOf('?');
        String base = q >= 0 ? url.substring(0, q) : url;
        return new ParamsUrl(base + "?" + urlEncode(result), result);
    }

    /** Branch-0 (search) signature: ts ladder up to 128 tickets. */
    static Signed signBranch0(String base, Map<String, String> paramsIn, Map<String, String> devices,
            byte[] body, Map<String, String> headers) {
        LinkedHashMap<String, String> params = new LinkedHashMap<>(paramsIn);
        long ts = System.currentTimeMillis() / 1000;
        params.put("ts", String.valueOf(ts));
        long now = System.currentTimeMillis();
        byte[] bodyMd5 = body != null && body.length > 0 ? md5(body) : new byte[16];
        String query = null;
        for (int n = 0; n < 128; n++) {
            params.put("_rticket", String.valueOf(now + n));
            query = urlEncode(params);
            byte[] q = sm3(utf8(query));
            int iv = getIv(getIv(getIv(0x20230928, q), bodyMd5), le32(ts));
            int low = iv & 15;
            if (low - ((low * 171 >> 9) * 3) == 0) {
                break;
            }
        }
        if (query == null) {
            throw new RuntimeException("signature branch budget");
        }
        String url = base + "?" + query;
        String typ = "application/json; charset=UTF-8";
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : headers.entrySet()) {
            result.put(e.getKey().toLowerCase(), String.valueOf(e.getValue()));
        }
        if (devices.get("ua") != null) {
            result.put("user-agent", devices.get("ua"));
        }
        result.put("x-khronos", String.valueOf(ts));
        result.put("x-ladon", b64(be32(ts)));
        result.put("x-argus", b64(le32(ts)));
        result.put("x-helios", encryptHelios(ts, 0));
        result.put("x-medusa", genMedusa(url, params, devices, body, ts, typ));
        result.put("x-gorgon", encryptGorgon(body, query, ts, RND.nextInt(0x10000), typ));
        result.put("x-tt-dt", "");
        if (body != null && body.length > 0) {
            result.put("x-ss-stub", md5HexUpper(body));
        }
        return new Signed(result, url);
    }

    static Signed coreSixgod(String url, Map<String, String> params, Map<String, String> devices, byte[] body,
            String contentType, Map<String, String> header) {
        int xgRand = RND.nextInt(0x10000);
        ParamsUrl pu = getParamsEncryptUrl(url, params, devices);
        String encryptedUrl = pu.url;
        long khronos = System.currentTimeMillis() / 1000;
        String encodedQuery = urlEncode(pu.params);

        Map<String, String> signs = new LinkedHashMap<>();
        signs.put("khronos", String.valueOf(khronos));
        signs.put("ladon", b64(be32(khronos)));
        signs.put("argus", b64(le32(khronos)));
        signs.put("gorgon", encryptGorgon(body, encodedQuery, khronos, xgRand, contentType));
        signs.put("helios", encryptHelios(khronos, 0));
        signs.put("medusa", genMedusa(encryptedUrl, pu.params, devices, body, khronos, contentType));

        Map<String, String> headers = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : header.entrySet()) {
            headers.put(e.getKey().toLowerCase(), e.getValue());
        }
        headers.put("x-ladon", signs.get("ladon"));
        headers.put("x-khronos", signs.get("khronos"));
        headers.put("x-argus", signs.get("argus"));
        headers.put("x-gorgon", signs.get("gorgon"));
        headers.put("x-helios", signs.get("helios"));
        headers.put("x-medusa", signs.get("medusa"));
        if (body != null && body.length > 0) {
            headers.put("x-ss-stub", md5HexUpper(body));
        }
        if (devices.get("ua") != null) {
            headers.put("user-agent", devices.get("ua"));
        }
        headers.put("x-tt-dt", devices.get("x_tt_dt") != null ? devices.get("x_tt_dt") : "");
        return new Signed(headers, encryptedUrl);
    }

    /** Rebuild an ordered param map from the encoded query string. */
    static LinkedHashMap<String, String> urlParamsOf(String url) {
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        int q = url.indexOf('?');
        if (q < 0) {
            return out;
        }
        String query = url.substring(q + 1);
        String[] parts = query.split("&");
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            int eq = part.indexOf('=');
            if (eq < 0) {
                out.put(part, "");
            } else {
                out.put(part.substring(0, eq), part.substring(eq + 1));
            }
        }
        return out;
    }

    static final byte[] SBOX_V3 = str2bytes(
            "fa7d086b9c59b34b045f39d0384a91990067a6209ff54d827326eedf18668333" +
            "800319fbd9feaeaaa9b052c60bf379254e78b436ac5d1a279e88dbbd3c63ec49" +
            "15c1301fdcb856d46ccdca0943c835a3ef1ef496d2fc0e727b9484d1ea455a62" +
            "023fd31281342bdd7ee628f2a54613013b21f66137292a0ded8cafbf9d5cbb24" +
            "760f75e45389e1988db19a65704f544c58ab6e6f8b23c407110cbacfa0a48ed8" +
            "053d14b2da74c3d7e7bed67fde48163e8590a155b7774222c986502e17f96431" +
            "2c9bf16d1c4468e3e9a89397cb3257ebe5716aadc0ccc7c5fd601da22d47a7e2" +
            "51695e7ace0a41b6958ff7b987e03a06108ab5f85bd5f0bc92ff7c2fc2e81b40" +
            "ec1bdabdba98910cb22b83413467fb0ad876b546055961237590872ae350154c" +
            "acb179ebaee595470468f0863d518b0fca8ee4b94ef21282bc0ed5f7ef2825cf" +
            "5b5de96a5502e133be93e7f5ad9d3e3924a8e2fa1757d07a0d0830d6b8a38dfd" +
            "079ac41e6e226497d21db0bf45663f6cdddb2780a711dca6c552f8c0b6c85c00" +
            "73607ba01913aac935484bd3a4cd9f99f3104440547e29f4061fa2aba12f3cf6" +
            "af856236217f5edf201ab3b4e6ff72848f6526945a77ea4378c74acc2c146bc6" +
            "e87453fcd41cce317003188c96383289f13a5fd7f9a969b7633758c23bc371cb" +
            "9e92018a0b4d889bbb4f6d6fe0fea549de561609ed9cc12dee817dd97cd12e42" +
            "5b4dc1a65dea44fd454e1ba13fd189e17d2faadbabad59cbb1ce9a28c9e0f670" +
            "394ad7ff30f5ddbc573b118db2ee00b6e61a5a7cf9dec4cd2e80bbb94ca59f84" +
            "08c66f426cf027e78b3a9c51fb6721754131a7ca20432ab7bfd97af2b5f88c2c" +
            "23834f8f60a004133714e301c563665c7481df58bd68903dd2b334f419933229" +
            "d649ae0d4bd8079eac1e2d0b40b872ba761071a8e4561d48fee5c24791da8726" +
            "9d1f886bc098be25099733a385165e7fdc6e54e9f7a9c8e8c377d0822bec0262" +
            "8a920e3eb00f05f3f19678388636183c24cf0ab453cc6165a4c794d5157e6def" +
            "792235126a8e5206557b46645095e20cedd31703a29b99eb1cfcafd47369fa5f" +
            "f72c1ebfc8e1f39f76807148aa94ad64fb89c660c332b34dd2e044dd5fa8b1c7" +
            "682334c96d127fb7eb15bea9d17893a00c92a4d747e38ac270ab26419a79a7d8" +
            "14858fc06f56d08c11b92e3ce29dcf0ede035d463ecd38430f335ad91a656c22" +
            "3bfc30a688ea37a2b48d8e519cd640eef9f884f4ae97e9ca0a456757042f835c" +
            "d5c5c482b6a391981f4aac96816ecb1b0908af1895497d54edfa16313adab866" +
            "f5a5f1fe10010674cc63df7c2825f6ceb24f8be5bc8769bb8621070036e70b50" +
            "599b1ce862581961f2bd275eba1de699423d0d2ab5dc5b29f02d4c537b6a734e" +
            "3f75ff4ba1351755723920d3b0fdef02ec777ee42bdb90c1059e7ad4526b2413");

    static final byte[] INV_SBOX_V3 = new byte[1024];

    static final byte[] ORDER1 = str2bytes(
            "0507010204000603000502040103070605070204010603000300020406070105" +
            "04050003060201070000000000000000");

    static final byte[] ORDER2 = str2bytes(
            "0f0704000908030a060b050d0e010c020f05080c0009020103070e060b0a0d04" +
            "060500070c000a04080f010b0d09020e060b02050403080101070a000d0c090e" +
            "0d070e0f0b0208030c0509010004060a0d0902060f0b0a040807000c0503010e" +
            "0c090f07060f030e020d0405010b0a000c050a090e0802040407030f01060b00" +
            "0b0f0408020a0700090d06010e03050c0b060a0508020c03070f0e090d000104" +
            "0906080f050800040a0b030d01020c0e090d0c0604070a03030f00080105020e" +
            "01000d0f090a0b0e0402080703060c0501080a0c0f0905060b000304020e070d" +
            "04080f000c0f0e0d0a01060207090503040205080d0b0a0606000e0f070c0903" +
            "0a08040f000b01060d0c0709030e05020a070b050f00020e0108030d0c060904" +
            "0d070f08050f06040b0a0e0c090002030d0c020704010b0e0e08060f09050003");

    static final int[] SV2 = {
            0xa7aefe20, 0x7149f1d6, 0x47e4ca07, 0xe9b58f67, 0x93b924de, 0xc614d0f5, 0x38afe0ef, 0xb2bbad73,
            0xe24444c3, 0x9d3aec9b, 0xdf7b37e4, 0xd8b16d40, 0xf8ac31b8, 0x76b9a90b, 0x31d833ee, 0x953fce64,
            0x353595a4, 0x4609c13b, 0x36925008, 0x8c6d0925, 0x5df5c177, 0x1cfbf52b, 0x8a4fa7f0, 0x114ca35e,
            0x8193f984, 0x7a7a8733, 0x316ab4d5, 0x3c20cfc9, 0xa6d84453, 0x3a18500c, 0x798ec47a, 0x97a76b28,
            0x66c4ff96, 0x51716443, 0x0dd2fc3b, 0xb5696da7, 0xbbeb3ac5, 0x5c53d204, 0xd32608ce, 0x7279b9ec,
            0xf4188ecf, 0xf7d793db, 0x332cc491, 0xab76ae15, 0x9bebe727, 0x18a01384, 0x5be9f8a7, 0x5f90a754,
            0x39b663c0, 0x36673c83, 0x7c92f514, 0x9d7d94d7, 0xe2e8d9aa, 0x5f7e9ea9, 0x7abd4551, 0x569e05da,
            0x40a25632, 0x3df5a9a5, 0xbab37d80, 0x454286dc, 0x3f5d4e78, 0x03d7b75d, 0xb1fe4af7, 0xa5ab26a3};

    static final int[] TT02 = {
            0xebb64faf, 0x07aadcc2, 0xcf3187bf, 0xe01138ff, 0x6d0bfcff, 0x5a30a3be, 0xb41ad638, 0x34180eb8,
            0xf233eb6f, 0xb1a584cc, 0xccc30dc7, 0x47d1db51, 0xd55653de, 0x70a84fa1, 0x57473c12, 0xf76f0288,
            0x2c077f0a, 0xda0dcad0, 0xfbb86f6c, 0xfdc4cf00, 0x688a020d, 0xe676c6a6, 0x8cd6338b, 0x1a3c8d0e,
            0xcce8b06b, 0x6ad0ed0b, 0xa0522717, 0xdc71ac83, 0x2285db71, 0xd5b4dda6, 0x736f8650, 0x6560306c,
            0x617ce2a6, 0xe423417e, 0x0a40e143, 0x544e4032, 0x88dffb2a, 0x716c1ae0, 0x4c467a88, 0x05b23bb3,
            0xe1d0b866, 0xbaa3dcb8, 0xae3374d3, 0xc3381a50, 0x1702f75b, 0xfe6da368, 0xf0b4cf48, 0x4e0ffbb8,
            0x72aad10d, 0x26c53a3d, 0xf2bce0f6, 0xb4557581, 0x4a257fdd, 0x8c3182a2, 0xab0b3b86, 0x3d5dfb14,
            0x4f103634, 0xd37b52d7, 0x444eff16, 0xeb0a33d1, 0x6ca86f6e, 0x00284ba7, 0x08387cfa, 0x5fb37586};
}
