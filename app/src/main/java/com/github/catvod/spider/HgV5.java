package com.github.catvod.spider;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * V5 playback signature (x-khronos / x-helios / x-medusa) for the HongGuo source.
 * Pure JDK, Android 4.4 safe.
 */
final class HgV5 {

    private static final Random RND = new Random();
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final long M32 = 0xFFFFFFFFL;

    private static final int[] CON0 = {2, 0, 3, 1};
    private static final int[] CON1 = {1, 3, 2, 0};
    private static final int[] CON2 = {3, 2, 1, 0};
    private static final int[] CON3 = {2, 3, 1, 0};
    private static final int[][] CON = {CON0, CON1, CON2, CON3};

    private static final int[] ORDER0 = {0, 9, 14, 15, 4, 13, 2, 7, 8, 1, 6, 3, 12, 5, 10, 11};
    private static final int[] ORDER1 = {0, 9, 14, 11, 4, 13, 2, 3, 8, 1, 6, 15, 12, 5, 10, 7};
    private static final int[] ORDER2 = {0, 9, 14, 3, 4, 13, 2, 15, 8, 1, 6, 11, 12, 5, 10, 7};
    private static final int[] ORDER3 = {0, 9, 14, 15, 4, 13, 2, 3, 8, 1, 6, 11, 12, 5, 10, 7};
    private static final int[][] ORDER = {ORDER0, ORDER1, ORDER2, ORDER3};

    private static final int[] INITIAL = {0xbbb5de72, 0xd4638d5b, 0x92a5f73b, 0x89f8a1c9};

    static String PROCESS_NONCE = nonce18();
    static long PROCESS_STARTED = System.currentTimeMillis();

    private HgV5() {
    }

    static final class Result {
        final Map<String, String> headers;
        final String url;

        Result(Map<String, String> headers, String url) {
            this.headers = headers;
            this.url = url;
        }
    }

    private static String nonce18() {
        byte[] b = new byte[18];
        RND.nextBytes(b);
        String s = HgSign.b64(b).replace('+', '-').replace('/', '_');
        int pad = s.indexOf('=');
        return pad >= 0 ? s.substring(0, pad) : s;
    }

    private static byte[] utf8(String s) {
        return s.getBytes(UTF8);
    }

    private static byte[] md5(byte[] d) {
        return HgSign.md5(d);
    }

    private static byte[] sm3(byte[] d) {
        return HgSign.sm3(d);
    }

    private static byte[] le32(long v) {
        return HgSign.le32(v);
    }

    private static int rol32(int v, int n) {
        n &= 31;
        return (v << n) | (v >>> (32 - n));
    }

    private static long ror64(long v, int n) {
        n &= 63;
        return (v >>> n) | (v << (64 - n));
    }

    private static byte[] varint(long value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (value > 0x7F) {
            out.write((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        out.write((int) value);
        return out.toByteArray();
    }

    /** V5 proto field: kind null = length-delimited, "sint" = zigzag scalar. */
    private static byte[] pField(int tag, Object value, String kind) {
        if (value == null) {
            return new byte[0];
        }
        if ("sint".equals(kind)) {
            long v = ((Number) value).longValue();
            long z = v >= 0 ? (v << 1) : ((v << 1) ^ -1L);
            return HgSign.concat(varint(tag * 8), varint(z));
        }
        byte[] raw;
        if (value instanceof byte[]) {
            raw = (byte[]) value;
        } else {
            raw = utf8((String) value);
        }
        if (raw.length == 0) {
            return new byte[0];
        }
        return HgSign.concat(varint(tag * 8 + 2), varint(raw.length), raw);
    }

    private static byte[] proto(Object[]... fields) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Object[] f : fields) {
            byte[] part = pField((Integer) f[0], f[1], f.length > 2 ? (String) f[2] : null);
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    private static int getIv(int initial, byte[] data) {
        int value = initial;
        for (int i = 0; i < data.length; i++) {
            int b = data[i] & 0xFF;
            if ((i & 1) == 0) {
                value = (value >>> 4) ^ value ^ (value << 6) ^ b;
            } else {
                value = ~((value >>> 7) ^ value ^ (b | (value << 12)));
            }
        }
        return value;
    }

    private static int branch(byte[] queryHash, byte[] bodyHash, long ts) {
        int value = getIv(getIv(0x20230928, queryHash), bodyHash);
        return getIv(value, le32(ts)) & 15;
    }

    static byte[] hashF13(byte[] queryHash, byte[] bodyHash, long ts) {
        if (branch(queryHash, bodyHash, ts) != 12) {
            throw new RuntimeException("Unsupported v5 hash branch");
        }
        int seed = 0x9d4a97c2;
        int count = (int) ((seed + ts) & M32);
        int[] table = new int[64];
        for (int i = 0; i < 64; i++) {
            table[i] = rol32(V5_HASH_TABLE[i], -(count + 1));
        }
        int shift = (count + 2) & 7;
        byte[] pad = new byte[4];
        int[] padSeed = {0xfa, 0x45, 0x61, 0xd7};
        for (int i = 0; i < 4; i++) {
            int v = padSeed[i] | (padSeed[i] << 8);
            pad[i] = (byte) ((v >>> shift) & 0xFF);
        }
        byte[] data = HgSign.concat(queryHash, bodyHash, le32(ts), pad, HgSign.str2bytes("00000000000001a0"));
        int[] schedule = new int[128];
        for (int i = 0; i < 16; i++) {
            schedule[i] = ((data[i * 4] & 0xFF) << 24) | ((data[i * 4 + 1] & 0xFF) << 16)
                    | ((data[i * 4 + 2] & 0xFF) << 8) | (data[i * 4 + 3] & 0xFF);
        }
        for (int i = 0; i < 112; i++) {
            int x = schedule[i + 1];
            int y = schedule[i + 14];
            schedule[i + 16] = schedule[i] + schedule[i + 9] + (rol32(x, 14) ^ rol32(x, 25) ^ (x >>> 3))
                    + (rol32(y, 13) ^ rol32(y, 15) ^ (y >>> 10));
        }
        int[] initial = new int[8];
        int[] initSrc = {0x7aba4fc8, 0x67166507, 0x6403fa00, 0x340f512f, 984304912, (int) 3005047866L,
                (int) 2874125293L, (int) 2152413264L};
        for (int i = 0; i < 8; i++) {
            initial[i] = rol32(initSrc[i], -count);
        }
        int[] state = initial.clone();
        for (int i = 0; i < 96; i++) {
            int base = seed + i;
            int n1 = ((state[4] ^ state[0]) & state[1]) ^ state[4];
            int n2 = rol32(state[1], 26) ^ rol32(state[1], 21) ^ rol32(state[1], 7);
            int n4 = schedule[base & 127] + n1 + n2 + table[base & 63] + state[6];
            int n5 = rol32(state[3], 30) ^ rol32(state[3], 19) ^ rol32(state[3], 10);
            int n6 = (state[3] & state[5]) | ((state[3] | state[5]) & state[2]);
            int old = state[7];
            int[] ns = new int[8];
            ns[0] = old;
            System.arraycopy(state, 0, ns, 1, 7);
            ns[7] = n5 + n6 + n4;
            ns[0] = old + n4;
            state = ns;
        }
        byte[] out = new byte[32];
        for (int i = 0; i < 8; i++) {
            int v = state[i] + initial[i];
            out[i * 4] = (byte) (v >>> 24);
            out[i * 4 + 1] = (byte) (v >>> 16);
            out[i * 4 + 2] = (byte) (v >>> 8);
            out[i * 4 + 3] = (byte) v;
        }
        byte[] folded = HgSign.xor(HgSign.slice(out, 0, 16), HgSign.slice(out, 16, 16));
        return HgSign.concat(folded, le32(HgSign.sumMd5(folded) | 0x20));
    }

    // ============ V5 carrier ============

    static final class Carrier {
        private final byte[] box;
        private final int[] con;
        private final int[] order;
        private final byte[][] keys;

        Carrier(byte[] key, long ts) {
            if (key.length != 16) {
                throw new RuntimeException("V5 carrier requires a 16-byte key");
            }
            int word = (int) (ts & 3);
            box = HgSign.slice(V5_SBOX, word * 256, 256);
            con = CON[word];
            order = ORDER[word];
            int initial = INITIAL[word];
            byte[] expanded = new byte[48];
            byte[] seed = le32(initial & M32);
            for (int i = 0; i < 16; i++) {
                expanded[i] = seed[i & 3];
            }
            for (int i = 0; i < 16; i++) {
                expanded[i] ^= key[i];
            }
            int rounds = 8;
            for (int i = 4; i < 12; i++) {
                int at = 4 * (i - 1);
                int a = expanded[at] & 0xFF;
                int b = expanded[at + 1] & 0xFF;
                int c = expanded[at + 2] & 0xFF;
                int d = expanded[at + 3] & 0xFF;
                if ((i & 3) == 0) {
                    int na = ((initial >> (rounds & 24)) ^ (box[b] & 0xFF)) & 0xFF;
                    b = box[c] & 0xFF;
                    c = box[d] & 0xFF;
                    d = box[a] & 0xFF;
                    a = na;
                }
                rounds += 2;
                expanded[at + 4] = (byte) (a ^ expanded[at - 12]);
                expanded[at + 5] = (byte) (b ^ expanded[at - 11]);
                expanded[at + 6] = (byte) (c ^ expanded[at - 10]);
                expanded[at + 7] = (byte) (d ^ expanded[at - 9]);
            }
            keys = new byte[12][4];
            for (int i = 0; i < 12; i++) {
                System.arraycopy(expanded, i * 4, keys[i], 0, 4);
            }
        }

        private byte[] block(byte[] value) {
            if (value.length != 16) {
                throw new RuntimeException("V5 carrier block must be 16 bytes");
            }
            int[][] rows = new int[4][4];
            for (int i = 0; i < 4; i++) {
                for (int j = 0; j < 4; j++) {
                    rows[i][j] = value[i * 4 + j] & 0xFF;
                }
            }
            add(rows, 0);
            for (int roundNo = 1; roundNo <= 2; roundNo++) {
                int[][] before = new int[4][4];
                for (int i = 0; i < 4; i++) {
                    for (int j = 0; j < 4; j++) {
                        before[i][j] = box[rows[i][j]] & 0xFF;
                    }
                }
                int[] flat = new int[16];
                int n = 0;
                for (int i = 0; i < 4; i++) {
                    for (int j = 0; j < 4; j++) {
                        flat[n++] = before[con[i]][j];
                    }
                }
                int[][] next = new int[4][4];
                for (int i = 0; i < 4; i++) {
                    for (int j = 0; j < 4; j++) {
                        next[i][j] = flat[order[i * 4 + j]];
                    }
                }
                rows = next;
                if (roundNo == 1) {
                    for (int i = 0; i < 4; i++) {
                        int[] row = rows[i];
                        rows[i] = new int[]{row[con[0]], row[con[1]], row[con[2]], row[con[3]]};
                    }
                    for (int i = 0; i < 4; i++) {
                        int t = rows[0][i] ^ rows[1][i] ^ rows[2][i] ^ rows[3][i];
                        int u = rows[0][i];
                        rows[0][i] ^= t ^ xt(rows[0][i] ^ rows[1][i]);
                        rows[1][i] ^= t ^ xt(rows[1][i] ^ rows[2][i]);
                        rows[2][i] ^= t ^ xt(rows[2][i] ^ rows[3][i]);
                        rows[3][i] ^= t ^ xt(rows[3][i] ^ u);
                    }
                }
                add(rows, roundNo * 4);
            }
            byte[] out = new byte[16];
            for (int i = 0; i < 4; i++) {
                for (int j = 0; j < 4; j++) {
                    out[i * 4 + j] = (byte) (rows[i][j] ^ keys[4 + i][j]);
                }
            }
            return out;
        }

        private void add(int[][] rows, int offset) {
            for (int i = 0; i < 4; i++) {
                for (int j = 0; j < 4; j++) {
                    rows[i][j] ^= keys[offset + i][con[j]] & 0xFF;
                }
            }
        }

        private static int xt(int x) {
            return ((x << 1) ^ ((x & 0x80) != 0 ? 0x1B : 0)) & 0xFF;
        }

        byte[] encrypt(byte[] source, byte[] iv) {
            if (source.length < 248 || iv.length != 16) {
                throw new RuntimeException("V5 carrier requires >=248 source bytes and a 16-byte IV");
            }
            int[] wire = {6, 5, 3, 4, 2, 7, 1, 0};
            int[] compact = {1, 7, 3, 6, 2, 0, 4, 5};
            byte[] plain = new byte[32];
            for (int i = 0; i < 31; i++) {
                for (int j = 0; j < 8; j++) {
                    plain[i] |= (byte) ((((source[i * 8 + j] & 0xFF) >>> wire[j]) & 1) << compact[j]);
                }
            }
            plain[31] = 1;
            byte[] first = block(HgSign.xor(HgSign.slice(plain, 0, 16), iv));
            byte[] key = HgSign.concat(first, block(HgSign.xor(HgSign.slice(plain, 16, 16), first)));
            byte[] output = source.clone();
            for (int i = 0; i < 31; i++) {
                for (int j = 0; j < 8; j++) {
                    int at = i * 8 + j;
                    output[at] = (byte) ((output[at] & ~(1 << wire[j]))
                            | ((((key[i] & 0xFF) >>> compact[j]) & 1) << wire[j]));
                }
            }
            return HgSign.concat(new byte[]{key[31]}, output);
        }
    }

    // ============ V5 medusa / helios ============

    static byte[] xmxor(byte[] data, byte[] key) {
        byte[] encoded = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            int at = (i * 4) & 28;
            int d0 = key[at] & 0xFF;
            int d1 = key[at + 1] & 0xFF;
            int b = data[i] & 0xFF;
            int value = (~((((b << 4) | (b >>> 4)) & 0xFF) + d0)) ^ d1;
            value = ((((value & 0xFF) << 3) | ((value & 0xFF) >>> 5)) & 0xFF);
            encoded[data.length - i - 1] = (byte) ((~(((value + d1) & 0xFF) ^ d0)) & 0xFF);
        }
        int last = (encoded[encoded.length - 1] ^ encoded[encoded.length - 2]) & 0xFF;
        int first = encoded[0] & 0xFF;
        encoded[0] = (byte) (((~last) + first) & 0xFF);
        encoded[1] = (byte) ((((encoded[0] & 0xFF) ^ (encoded[encoded.length - 1] & 0xFF) ^ 254)
                + (encoded[1] & 0xFF)) & 0xFF);
        encoded[2] = (byte) (((encoded[2] & 0xFF)
                + ((last - first) ^ ((((encoded[1] & 0xFF) << 3) | ((encoded[1] & 0xFF) >>> 5)) & 0xFF) ^ 2)) & 0xFF);
        for (int i = 0; i < encoded.length - 4; i++) {
            int temp = ((((encoded[i + 2] & 0xFF) << 3) | ((encoded[i + 2] & 0xFF) >>> 5)) & 0xFF)
                    ^ (encoded[i + 1] & 0xFF) ^ (i + 3);
            encoded[i + 3] = (byte) (((~temp) + (encoded[i + 3] & 0xFF)) & 0xFF);
        }
        encoded[encoded.length - 1] ^= encoded[encoded.length - 2];
        int sum = 0;
        for (int i = 1; i < encoded.length; i++) {
            sum = (sum + (encoded[i] & 0xFF)) & 0xFF;
        }
        encoded[0] = (byte) ((((encoded[0] & 0xFF) ^ (encoded[1] & 0xFF)) + sum) & 0xFF);
        return encoded;
    }

    static String medusa(byte[] queryHash, byte[] f13, long ts, Map<String, String> who, int field21, int[] r) {
        int randField = r != null ? r[0] : RND.nextInt();
        byte[] flags = new byte[8];
        byte[] device = proto(
                new Object[]{1, 1, "sint"}, new Object[]{2, 2, "sint"}, new Object[]{3, "8662"},
                new Object[]{4, who.get("device_id")}, new Object[]{5, PROCESS_NONCE},
                new Object[]{6, "!noperm!"}, new Object[]{12, "Asia/Shanghai,8"}, new Object[]{13, "zh_CN"},
                new Object[]{22, who.get("os_version")}, new Object[]{25, PROCESS_STARTED, "sint"},
                new Object[]{30, who.get("device_type")}, new Object[]{31, "HONOR"},
                new Object[]{32, who.get("device_type")}, new Object[]{34, "HONOR"});
        byte[] env = proto(new Object[]{6, "v04.10.03.04-bugfix"}, new Object[]{8, who.get("channel")},
                new Object[]{12, device}, new Object[]{14, who.get("version_name")});
        byte[] message = proto(
                new Object[]{1, V5_MAGIC}, new Object[]{2, 5, "sint"},
                new Object[]{3, randField & M32, "sint"}, new Object[]{4, "8662"},
                new Object[]{5, who.get("device_id")}, new Object[]{6, "646637794"},
                new Object[]{7, who.get("version_name")}, new Object[]{8, "v04.10.03-ml-android"},
                new Object[]{9, 0x040a0300, "sint"}, new Object[]{10, flags},
                new Object[]{12, ts, "sint"}, new Object[]{13, f13},
                new Object[]{14, HgSign.slice(queryHash, 0, 6)},
                new Object[]{15, proto(new Object[]{1, 1, "sint"}, new Object[]{2, 1, "sint"},
                        new Object[]{3, 1, "sint"}, new Object[]{5, 1, "sint"})},
                new Object[]{17, ts, "sint"}, new Object[]{20, "none"}, new Object[]{21, field21, "sint"},
                new Object[]{23, env},
                new Object[]{24, "{\"cmr\":16777216,\"cmr2\":16777216,\"un_h\":11,\"vpn\":0,\"kd\":0,"
                        + "\"dyn\":\"\",\"do\":1,\"tk\":true}"});
        int nonce = r != null ? r[1] : RND.nextInt();
        int high = (nonce >>> 16) & 0xFF;
        byte[] keyHash = sm3(HgSign.concat(V5_SIGN_KEY, le32(nonce & M32), V5_SIGN_KEY));
        byte[] seed = le32(~(((high << 11) | (nonce >>> 24)) ^ (high >>> 5) ^ high) & M32);
        byte[] combined = HgSign.concat(flags, xmxor(message, keyHash));
        byte[] transformed = HgSign.reverse(combined);
        for (int i = 0; i < transformed.length; i++) {
            transformed[i] ^= seed[(~i) & 3];
        }
        int check = 0x18000001 | ((queryHash[0] & 63) << 14) | ((f13[0] & 63) << 8);
        byte[] packed = HgSign.concat(new byte[]{(byte) 0xca}, le32((r != null ? r[2] : RND.nextInt()) & M32), le32(check & M32),
                transformed, new byte[]{(byte) ((nonce >>> 16) & 0xFF), (byte) ((nonce >>> 24) & 0xFF)});
        Carrier carrier = new Carrier(md5(HgSign.slice(V5_SIGN_KEY, 0, 16)), ts);
        byte[] encrypted = carrier.encrypt(packed, md5(HgSign.slice(V5_SIGN_KEY, 16, 16)));
        byte[] timeBytes = le32(ts);
        byte[] prefixSrc = HgSign.concat(le32(5), V5_MAGIC);
        byte[] prefix = new byte[prefixSrc.length];
        for (int i = 0; i < prefix.length; i++) {
            prefix[i] = (byte) (prefixSrc[i] ^ timeBytes[i & 3]);
        }
        byte[] tail = new byte[]{(byte) (nonce & 0xFF), (byte) ((nonce >>> 8) & 0xFF), 0, 1};
        return HgSign.b64(HgSign.concat(prefix, tail, encrypted));
    }

    static String helios(long ts, Integer nonceIn) {
        byte[] nonce = le32((nonceIn != null ? nonceIn : RND.nextInt()) & M32);
        byte[] asciiHash = utf8(HgSign.hex(md5(HgSign.concat(nonce, utf8("8662")))).toLowerCase());
        long[] words = new long[4];
        for (int i = 0; i < 4; i++) {
            words[i] = HgSign.getLe64(asciiHash, i * 8);
        }
        List<Long> table = new ArrayList<>();
        long b0 = words[0];
        long b8 = words[1];
        List<Long> queue = new ArrayList<>();
        queue.add(words[2]);
        queue.add(words[3]);
        table.add(b0);
        for (int i = 0; i < 34; i++) {
            long value = (ror64(b8, 8) + b0) ^ i;
            queue.add(value);
            value = value ^ ror64(b0, 61);
            table.add(value);
            b0 = value;
            b8 = queue.remove(0);
        }
        byte[] text = utf8(ts + "-646637794-8662");
        int padding = 16 - text.length % 16;
        byte[] pad = new byte[padding];
        for (int i = 0; i < padding; i++) {
            pad[i] = (byte) padding;
        }
        byte[] data = HgSign.concat(text, pad);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int at = 0; at < data.length; at += 16) {
            long a = HgSign.getLe64(data, at);
            long b = HgSign.getLe64(data, at + 8);
            for (int i = 0; i < 34; i++) {
                b = table.get(i) ^ (a + ror64(b, 8));
                a = b ^ ror64(a, 61);
            }
            byte[] wa = HgSign.le64(a);
            byte[] wb = HgSign.le64(b);
            out.write(wa, 0, 8);
            out.write(wb, 0, 8);
        }
        return HgSign.b64(HgSign.concat(nonce, out.toByteArray()));
    }

    // ============ public entry ============

    private static String canonicalBase(String base) {
        int q = base.indexOf('?');
        if (q >= 0) {
            base = base.substring(0, q);
        }
        int h = base.indexOf('#');
        if (h >= 0) {
            base = base.substring(0, h);
        }
        return base;
    }

    static Result sign(String base, LinkedHashMap<String, String> values, byte[] gzBody, int field21) {
        String clean = canonicalBase(base);
        long nowMs = System.currentTimeMillis();
        long ts = nowMs / 1000;
        byte[] bodyHash = md5(gzBody != null ? gzBody : new byte[0]);
        if (values.containsKey("ts")) {
            values.put("ts", String.valueOf(ts));
        }
        for (int offset = 0; offset < 1024; offset++) {
            values.put("_rticket", String.valueOf(nowMs + offset));
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : values.entrySet()) {
                if (sb.length() > 0) {
                    sb.append('&');
                }
                sb.append(HgSign.quote(e.getKey(), true)).append('=')
                        .append(HgSign.quote(e.getValue(), true));
            }
            String query = sb.toString();
            byte[] queryHash = sm3(utf8(query));
            if (branch(queryHash, bodyHash, ts) != 12) {
                continue;
            }
            byte[] f13 = hashF13(queryHash, bodyHash, ts);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("x-khronos", String.valueOf(ts));
            headers.put("x-helios", helios(ts, null));
            headers.put("x-medusa", medusa(queryHash, f13, ts, values, field21, null));
            if (gzBody != null) {
                headers.put("x-ss-stub", HgSign.hex(bodyHash).toUpperCase());
            }
            return new Result(headers, clean + "?" + query);
        }
        throw new RuntimeException("Unable to select V5 playback signature branch within 1024 tickets");
    }

    // ============ constants ============

    static final byte[] V5_MAGIC = str2bytes(
            "2d4b4fca49750d433fb5ae2c226dcc56");

    static final byte[] V5_SIGN_KEY = str2bytes(
            "b23c2a470a20d105dc3f8c4438f8272ed46d6c89ffdcdedd5108698d26e9489d");

    static final byte[] V5_SBOX = str2bytes(
            "53290fe9e51f316f90f74a7e034d367784ab49237cd0135cdc632c322fd3be0e" +
            "2624a417ecd9151a7ff64f60730a87f9445ec6ada2f865d22b696c4188f24c0d" +
            "f37b75510b939f6bc2fe6883e68bc8c722181ba0bdb08c9871b50c9a16b46eea" +
            "8eed20ba4b8a14e0fcf1468dbbef05a93e5a9d7dcf06898635c1fd99f5de287a" +
            "80c594daaab19b6279fbd75070cb52eb2555c456e39e7839853874e2f0013ac0" +
            "b64742d8ca10e4b79c955de8b843ce4ed464a6a72ed508091c92e7b3eedd1e1d" +
            "d12afac321618fa3d65f9167c982f43d66a53c6a1997585b346dbf9672ff37cd" +
            "bc073b2dae11453304df00815476b2a13fccdb30b957a8acafe1274002485912" +
            "38922563e36406d37a24100b7902a028044e218453c2a399199c9d13dc40c55b" +
            "a67e502273850ebdc1a2e2188b8f2d9e3cb909b8c46a2a9f4a6dd93007eafa65" +
            "b7b3a881aa908cc74f0ad76bbbb58617c37012ca05a469fd44e62eecf1e4272c" +
            "e860c0ae5eadf99b20d8f0234174006f3f110d7657d01645d4eff8f71471cbfe" +
            "1cb2f52648727bf3c9de55153e031b4d61757db63dbf7782eeafe9018a889136" +
            "2fb14759ac32bab03b349aeb5a377c5156be4c8dfbe13a684bda39cf836697c8" +
            "94545fe0f2491acea9fc6252f4ff1e0fe72bd2df6e67a7f635e5bcc6d1a5dd95" +
            "1d89960887a18eb40c785cdb1f80ed42299333ab98cdd67f316cd54346585dcc" +
            "d759fb722789b08807cc0fda293f7e5e1819bb0353517020b31d3d00374952be" +
            "a2c421e862040a9ec892a05b266b7a0d0cc316f483b81af39715657ffe32ad8d" +
            "e0c13077646035236ee5363e5f900e9a7cf850a81cd9960b6df73317226f99ea" +
            "a6fff15cec34acb98246639b918ab2851466a7cdfc4ad1b52c2ae95a58d3734e" +
            "47ddd5b7560193f644ef9c408b7dee39b4d6aabf4de761e3252d4c7ba3843187" +
            "745d55e6a5db05d42b45caed43c0c5d0b64bfa9d94a4a9d8f2f0e1a108dcfd28" +
            "8fd2bc1fc7bd675412138169cb09249875ba3b68cfb11180afae104fc9789571" +
            "c6dfce02413886796ae21e3c488cc21b9f423a066c2eabf98e2fdeeb5776e4f5" +
            "d09a515ba58cbbab3e37b09fd4f6d9244df80512e84cd7956be301cf64f1429d" +
            "58577cc241f3a2c655144f81aaf95a4e108da894b38970561ae9002619fbbac9" +
            "1fa922ed202bfc62cb08e0de2a7f3631435f8b47c8a3c563b4db4071ce74c46d" +
            "a6fa696a9e282d1e825d663b93bfd56c48dce1884bb10fccea063929f746443f" +
            "d830a4232e53da21a1f2d1bdfebc3a02c10a1b8ad31d04fd616590d272ac737e" +
            "98eb33af60528716bee78ec0ee8699031177277d9cff32542c67caf5f4459168" +
            "1335ae0e178f3409a7803db83892dde5b9b7f0c750e24aef077badd678a09b85" +
            "0b84ec1597e4963cb5e675df1c0d6fb618496ecd76c35c798325590c2fb27a5e");

    static final int[] V5_HASH_TABLE = {
            0xebb64faf, 0x07aadcc2, 0xcf3187bf, 0xe01138ff, 0x6d0bfcff, 0x5a30a3be, 0xb41ad638, 0x34180eb8,
            0xf233eb6f, 0xb1a584cc, 0xccc30dc7, 0x47d1db51, 0xd55653de, 0x70a84fa1, 0x57473c12, 0xf76f0288,
            0x2c077f0a, 0xda0dcad0, 0xfbb86f6c, 0xfdc4cf00, 0x688a020d, 0xe676c6a6, 0x8cd6338b, 0x1a3c8d0e,
            0xcce8b06b, 0x6ad0ed0b, 0xa0522717, 0xdc71ac83, 0x2285db71, 0xd5b4dda6, 0x736f8650, 0x6560306c,
            0x617ce2a6, 0xe423417e, 0x0a40e143, 0x544e4032, 0x88dffb2a, 0x716c1ae0, 0x4c467a88, 0x05b23bb3,
            0xe1d0b866, 0xbaa3dcb8, 0xae3374d3, 0xc3381a50, 0x1702f75b, 0xfe6da368, 0xf0b4cf48, 0x4e0ffbb8,
            0x72aad10d, 0x26c53a3d, 0xf2bce0f6, 0xb4557581, 0x4a257fdd, 0x8c3182a2, 0xab0b3b86, 0x3d5dfb14,
            0x4f103634, 0xd37b52d7, 0x444eff16, 0xeb0a33d1, 0x6ca86f6e, 0x00284ba7, 0x08387cfa, 0x5fb37586};

    private static byte[] str2bytes(String hex) {
        return HgSign.str2bytes(hex);
    }
}
