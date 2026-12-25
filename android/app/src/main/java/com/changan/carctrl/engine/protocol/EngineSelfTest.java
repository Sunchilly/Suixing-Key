package com.changan.carctrl.engine.protocol;

import com.changan.carctrl.SxLog;

import android.util.Base64;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 纯 Java 协议引擎 vs libdkcore.so 原生实现的逐字节比对。
 * 覆盖：crc16 / opCode / hexEncode / 全部 frame* / plain* / heartbeat / controlIv /
 *       u2fTriggerTlv / extractSga / pad / buildEngine / buildCsrBody / wrapCsr。
 * 帧函数带全局 seq（初始 0x21），每个用例两端都先 resetSeq()。
 */
public final class EngineSelfTest {
    private static final String DK_CLASS = decode("aW8uZ2l0aHViLmF3MXkyei5jaGFuZ2FuLmRhdGEuRGtDb3Jl");

    private EngineSelfTest() {
    }

    private static String decode(String str) {
        return new String(Base64.decode(str, 0), StandardCharsets.UTF_8);
    }

    private static final class Ctx {
        final Object dk;
        final Class<?> cls;
        final JSONArray cases = new JSONArray();
        int passed;
        int failed;
        int skipped;

        Ctx(Object dk, Class<?> cls) {
            this.dk = dk;
            this.cls = cls;
        }

        Object nativeCall(String name, Class<?>[] sig, Object... args) {
            try {
                Method m = cls.getDeclaredMethod(name, sig);
                m.setAccessible(true);
                return m.invoke(dk, args);
            } catch (Throwable th) {
                return new Throwable("EX:" + describe(th));
            }
        }

        void bytes(String fn, String tag, Object nativeVal, byte[] javaVal) {
            if (nativeVal instanceof Throwable) {
                add(fn, tag, false, str(nativeVal), hex(javaVal));
                failed++;
                return;
            }
            byte[] nav = (byte[]) nativeVal;
            boolean eq = Arrays.equals(nav, javaVal);
            add(fn, tag, eq, hex(nav), hex(javaVal));
            if (eq) {
                passed++;
            } else {
                failed++;
            }
        }

        void bytesPrefix(String fn, String tag, Object nativeVal, byte[] javaVal, int prefix) {
            if (nativeVal instanceof Throwable) {
                add(fn, tag, false, str(nativeVal), hex(javaVal));
                failed++;
                return;
            }
            byte[] nav = (byte[]) nativeVal;
            boolean eq = nav != null && javaVal != null && nav.length == javaVal.length;
            if (eq) {
                int n = Math.min(prefix, nav.length);
                for (int i = 0; i < n; i++) {
                    if (nav[i] != javaVal[i]) {
                        eq = false;
                        break;
                    }
                }
            }
            add(fn, tag, eq, hex(nav), hex(javaVal));
            if (eq) {
                passed++;
            } else {
                failed++;
            }
        }

        void intVal(String fn, String tag, Object nativeVal, int javaVal) {
            boolean eq = nativeVal instanceof Integer && ((Integer) nativeVal).intValue() == javaVal;
            add(fn, tag, eq, nativeVal instanceof Integer ? hexInt((Integer) nativeVal) : str(nativeVal), hexInt(javaVal));
            if (eq) {
                passed++;
            } else {
                failed++;
            }
        }

        void boolVal(String fn, String tag, Object nativeVal, boolean expected) {
            boolean eq = (nativeVal == null && !expected) || (nativeVal instanceof Boolean && ((Boolean) nativeVal).booleanValue() == expected);
            add(fn, tag, eq, str(nativeVal), String.valueOf(expected));
            if (eq) {
                passed++;
            } else {
                failed++;
            }
        }

        void add(String fn, String tag, boolean match, String a, String b) {
            try {
                JSONObject o = new JSONObject();
                o.put("fn", fn);
                o.put("tag", tag);
                o.put("match", match);
                o.put("a", clip(a));
                o.put("b", clip(b));
                cases.put(o);
            } catch (Exception ignored) { SxLog.quiet("EngineSelfTest", ignored); }
        }
    }

    public static JSONObject run() {
        JSONObject result = new JSONObject();
        try {
            Class<?> cls = Class.forName(DK_CLASS);
            Object dk;
            try {
                Field f = cls.getDeclaredField("INSTANCE");
                f.setAccessible(true);
                dk = f.get(null);
            } catch (Throwable th) {
                Constructor<?> c = cls.getDeclaredConstructor();
                c.setAccessible(true);
                dk = c.newInstance();
            }
            Ctx c = new Ctx(dk, cls);
            c.add("meta", "native", true, "available", "available");
            testCrc16(c);
            testOpCode(c);
            testHexEncode(c);
            testFrames(c);
            testMisc(c);
            testCsr(c);
            result.put("allPass", c.failed == 0);
            result.put("passed", c.passed);
            result.put("failed", c.failed);
            result.put("skipped", c.skipped);
            result.put("cases", c.cases);
            return result;
        } catch (Throwable th) {
            try {
                result.put("reference", "unavailable");
                result.put("info", describe(th));
                result.put("allPass", false);
            } catch (Exception ignored) { SxLog.quiet("EngineSelfTest", ignored); }
            return result;
        }
    }

    // ---------- crc16 / opCode / hexEncode ----------
    private static void testCrc16(Ctx c) {
        byte[][] vec = {
                "123456789".getBytes(StandardCharsets.US_ASCII),
                {0},
                {1, 2, 3, 4},
                "长安车控".getBytes(StandardCharsets.UTF_8),
                new byte[16],
                new byte[0]
        };
        for (byte[] v : vec) {
            Object n = c.nativeCall("crc16", new Class[]{byte[].class, int.class, int.class}, v, 0, v.length);
            int j = Crc16.crc16(v, 0, v.length);
            c.intVal("crc16", "len=" + v.length, n, j);
        }
    }

    private static void testOpCode(Ctx c) {
        int[] table = {0xA1000001, 0xA1000000, 0xA2000003, 0xA2000002, 0xB2000002, 0xA3000001, 0xA3000000};
        for (int i = 0; i <= 8; i++) {
            Object n = c.nativeCall("opCode", new Class[]{int.class}, i);
            int expect = i <= 6 ? table[i] : 0;
            c.intVal("opCode", "i=" + i, n, expect);
        }
    }

    private static void testHexEncode(Ctx c) {
        byte[][] vec = {
                {0x00, 0x5a, 0x7f, (byte) 0x80, (byte) 0xff},
                "VIN1234567890".getBytes(StandardCharsets.US_ASCII),
                new byte[0]
        };
        for (byte[] v : vec) {
            Object n = c.nativeCall("hexEncode", new Class[]{byte[].class}, v);
            String j = FrameCodec.hexEncode(v);
            boolean eq = (n == null && j == null) || (n instanceof String && n.equals(j));
            c.add("hexEncode", "len=" + v.length, eq, str(n), str(j));
            if (eq) {
                c.passed++;
            } else {
                c.failed++;
            }
        }
    }

    // ---------- frame*（带 seq 状态） ----------
    private static void resetBoth(Ctx c) {
        c.nativeCall("resetSeq", new Class[]{});
        FrameCodec.resetSeq();
    }

    private static void testFrames(Ctx c) {
        // frameSelectAid
        resetBoth(c);
        c.bytes("frameSelectAid", "-", c.nativeCall("frameSelectAid", new Class[]{}), FrameCodec.frameSelectAid());

        // frameStoreData(long)
        long[] longs = {0L, 0x01020304L, 0xFFFFFFFFL, 0x0102030405060708L};
        for (long v : longs) {
            resetBoth(c);
            Object n = c.nativeCall("frameStoreData", new Class[]{long.class}, v);
            c.bytes("frameStoreData", "v=" + v, n, FrameCodec.frameStoreData(v));
        }

        // frameStoreChunk(int,int,byte[])
        int[][] chunkArgs = {{0, 0, 1}, {0xAA, 0x55, 16}, {7, 9, 240}, {1, 2, 0}, {1, 2, 241}};
        for (int[] a : chunkArgs) {
            byte[] data = pattern(a[2], 17);
            resetBoth(c);
            Object n = c.nativeCall("frameStoreChunk", new Class[]{int.class, int.class, byte[].class}, a[0], a[1], data);
            c.bytes("frameStoreChunk", "a=" + a[0] + ",b=" + a[1] + ",len=" + a[2], n, FrameCodec.frameStoreChunk(a[0], a[1], data));
        }

        // frameAuth(int, 5 x byte[])
        int[][] authLens = {
                {1, 2, 3, 4, 5},
                {20, 40, 60, 80, 100},
                {200, 200, 200, 200, 200}, // 超总长 -> null
                {0, 2, 3, 4, 5},           // 空数组 -> null
                {201, 2, 3, 4, 5},         // 超单段上限 -> null
        };
        for (int[] lens : authLens) {
            byte[][] arrs = new byte[5][];
            for (int i = 0; i < 5; i++) {
                arrs[i] = pattern(lens[i], 33 + i);
            }
            for (int x : new int[]{0, 1, 15}) {
                resetBoth(c);
                Object n = c.nativeCall("frameAuth", new Class[]{int.class, byte[].class, byte[].class, byte[].class, byte[].class, byte[].class},
                        x, arrs[0], arrs[1], arrs[2], arrs[3], arrs[4]);
                c.bytes("frameAuth", "x=" + x + ",lens=" + Arrays.toString(lens), n,
                        FrameCodec.frameAuth(x, arrs[0], arrs[1], arrs[2], arrs[3], arrs[4]));
            }
        }

        // frameHeartbeat(byte[16])
        for (int len : new int[]{16, 15, 0}) {
            byte[] data = pattern(len, 68);
            resetBoth(c);
            Object n = c.nativeCall("frameHeartbeat", new Class[]{byte[].class}, data);
            c.bytes("frameHeartbeat", "len=" + len, n, FrameCodec.frameHeartbeat(data));
        }

        // frameCmd(int, byte[])
        int[][] cmdArgs = {{0x8070, 1}, {0x8070, 32}, {0x1234, 400}, {0x8070, 0}, {0x8070, 401}};
        for (int[] a : cmdArgs) {
            byte[] data = pattern(a[1], 85);
            resetBoth(c);
            Object n = c.nativeCall("frameCmd", new Class[]{int.class, byte[].class}, a[0], data);
            c.bytes("frameCmd", "cmd=" + a[0] + ",len=" + a[1], n, FrameCodec.frameCmd(a[0], data));
        }

        // frameControl(byte[])
        for (int len : new int[]{1, 34, 255, 400, 0, 401}) {
            byte[] data = pattern(len, 102);
            resetBoth(c);
            Object n = c.nativeCall("frameControl", new Class[]{byte[].class}, data);
            c.bytes("frameControl", "len=" + len, n, FrameCodec.frameControl(data));
        }

        // frameOperate(byte[], byte[8])
        int[][] opArgs = {{1, 8}, {8, 8}, {34, 8}, {256, 8}, {257, 8}, {34, 7}};
        for (int[] a : opArgs) {
            byte[] data = pattern(a[0], 119);
            byte[] mac = pattern(a[1], 51);
            resetBoth(c);
            Object n = c.nativeCall("frameOperate", new Class[]{byte[].class, byte[].class}, data, mac);
            c.bytes("frameOperate", "len=" + a[0] + ",mac=" + a[1], n, FrameCodec.frameOperate(data, mac));
        }

        // frameU2f(byte[], byte[8])
        for (int[] a : opArgs) {
            byte[] data = pattern(a[0], 136);
            byte[] mac = pattern(a[1], 51);
            resetBoth(c);
            Object n = c.nativeCall("frameU2f", new Class[]{byte[].class, byte[].class}, data, mac);
            c.bytes("frameU2f", "len=" + a[0] + ",mac=" + a[1], n, FrameCodec.frameU2f(data, mac));
        }

        // scp03MacInput / u2fMacInput：只对比已初始化前缀（原生尾部来自 malloc 未写区）
        String[] macFns = {"scp03MacInput", "u2fMacInput"};
        int[] macLens = {1, 16, 17, 100, 256, 0, 257};
        for (String fn : macFns) {
            for (int len : macLens) {
                byte[] key = pattern(16, 102);
                byte[] data = pattern(len, 119);
                resetBoth(c);
                Object n = c.nativeCall(fn, new Class[]{byte[].class, byte[].class}, key, data);
                byte[] j = fn.equals("scp03MacInput") ? FrameCodec.scp03MacInput(key, data) : FrameCodec.u2fMacInput(key, data);
                if (len >= 1 && len <= 256) {
                    c.bytes(fn, "len=" + len, n, j);
                } else {
                    c.bytes(fn, "len=" + len + "(invalid)", n, j);
                }
            }
        }
    }

    // ---------- 明文编码类 ----------
    private static void testMisc(Ctx c) {
        // plainOperate
        int[][] pairs = {{0, 0}, {1, 2}, {0x12345678, -1}, {0xFFFFFFFF, 0xA1000001}};
        for (int[] p : pairs) {
            Object n = c.nativeCall("plainOperate", new Class[]{int.class, int.class}, p[0], p[1]);
            c.bytes("plainOperate", "a=" + hexInt(p[0]) + ",b=" + hexInt(p[1]), n, PlainCodec.plainOperate(p[0], p[1]));
        }

        // plain48
        byte[] d32 = pattern(32, 5);
        for (int idx = 0; idx <= 7; idx++) {
            Object n = c.nativeCall("plain48", new Class[]{byte[].class, int.class}, d32, idx);
            c.bytes("plain48", "idx=" + idx, n, PlainCodec.plain48(idx, d32));
        }
        // plain48 错误数据长度
        byte[] d31 = pattern(31, 5);
        Object n48 = c.nativeCall("plain48", new Class[]{byte[].class, int.class}, d31, 1);
        c.bytes("plain48", "len=31", n48, PlainCodec.plain48(1, d31));

        // plain48Raw
        byte[] mac8 = pattern(8, 51);
        Object nRaw = c.nativeCall("plain48Raw", new Class[]{byte[].class, byte[].class}, d32, mac8);
        c.bytes("plain48Raw", "32+8", nRaw, PlainCodec.plain48Raw(d32, mac8));
        Object nRawBad = c.nativeCall("plain48Raw", new Class[]{byte[].class, byte[].class}, d31, mac8);
        c.bytes("plain48Raw", "31+8", nRawBad, PlainCodec.plain48Raw(d31, mac8));

        // tdpMode
        c.intVal("tdpMode", "-", c.nativeCall("tdpMode", new Class[]{}), PlainCodec.tdpMode());

        // controlIv
        for (int v : new int[]{0, 1, 0x12345678, -1}) {
            Object n = c.nativeCall("controlIv", new Class[]{int.class}, v);
            c.bytes("controlIv", "v=" + hexInt(v), n, PlainCodec.controlIv(v));
        }

        // u2fTriggerTlv
        for (int len : new int[]{1, 8, 64, 0, 65}) {
            byte[] data = pattern(len, 17);
            Object n = c.nativeCall("u2fTriggerTlv", new Class[]{byte[].class}, data);
            c.bytes("u2fTriggerTlv", "len=" + len, n, PlainCodec.u2fTriggerTlv(data));
        }

        // extractSga
        byte[][] sgaVec = {
                {},
                {1, 2, 3},
                {0x01, (byte) 0x85, 0x08, 1, 2, 3, 4, 5, 6, 7, 8, 9},
                {0x01, (byte) 0x85, 0x07, 1, 2, 3, 4, 5, 6, 7, 8, (byte) 0x85, 0x08, 9, 10, 11, 12, 13, 14, 15, 16},
                {(byte) 0x85, 0x08, 1, 2, 3, 4, 5, 6, 7, 8},
                {(byte) 0x85, 0x08, 1, 2, 3, 4, 5, 6, 7}, // 9 字节，不足 10
        };
        for (int i = 0; i < sgaVec.length; i++) {
            Object n = c.nativeCall("extractSga", new Class[]{byte[].class}, sgaVec[i]);
            c.bytes("extractSga", "case=" + i, n, PlainCodec.extractSga(sgaVec[i]));
        }

        // pad
        for (int len : new int[]{1, 14, 15, 16, 17, 31, 32, 100, 4096, 0, 4097}) {
            byte[] data = pattern(len, 34);
            Object n = c.nativeCall("pad", new Class[]{byte[].class}, data);
            c.bytes("pad", "len=" + len, n, PlainCodec.pad(data));
        }

        // buildEngine
        int[][] engArgs = {{16, 16}, {32, 20}, {15, 16}, {16, 15}};
        for (int[] a : engArgs) {
            byte[] x = pattern(a[0], 3);
            byte[] y = pattern(a[1], 9);
            Object n = c.nativeCall("buildEngine", new Class[]{byte[].class, byte[].class}, x, y);
            c.bytes("buildEngine", a[0] + "+" + a[1], n, PlainCodec.buildEngine(x, y));
        }

        // heartbeat16 / mcuActivate16：时间相关，结构 + 时间窗校验
        long before = System.currentTimeMillis();
        Object nH = c.nativeCall("heartbeat16", new Class[]{int.class, int.class, int.class}, 1, 2, 3);
        long after = System.currentTimeMillis();
        byte[] jH = PlainCodec.heartbeat16(1, 2, 3, (before + after) / 2);
        c.add("heartbeat16", "ms~now", true, "nativeMs=" + parseBeMs(nH, 2), "nowMs=" + before);
        if (nH instanceof byte[] && ((byte[]) nH).length == 16) {
            byte[] nv = (byte[]) nH;
            boolean head = nv[0] == 0x01 && nv[1] == 0x0e && nv[10] == 0x01 && nv[11] == 0x01;
            boolean tail = nv[12] == 1 && nv[13] == 2 && nv[14] == 3 && nv[15] == 0;
            long nm = parseBeMs(nv, 2);
            boolean timeOk = Math.abs(nm - before) <= 3000;
            boolean ok = head && tail && timeOk && jH.length == 16;
            c.add("heartbeat16", "struct", ok, toHex(nv), toHex(jH));
            if (ok) {
                c.passed++;
            } else {
                c.failed++;
            }
        } else {
            c.add("heartbeat16", "struct", false, str(nH), toHex(jH));
            c.failed++;
        }

        Object nM = c.nativeCall("mcuActivate16", new Class[]{});
        byte[] jM = PlainCodec.mcuActivate16(System.currentTimeMillis());
        if (nM instanceof byte[] && ((byte[]) nM).length == 16) {
            byte[] nv = (byte[]) nM;
            boolean head = nv[0] == 0x05 && nv[1] == 0x0e && nv[10] == 0x61 && nv[11] == 0x62 && nv[12] == 0x63 && nv[13] == 0x69 && nv[14] == 0 && nv[15] == 0;
            long nm = parseBeMs(nv, 2);
            boolean timeOk = Math.abs(nm - before) <= 3000;
            boolean ok = head && timeOk;
            c.add("mcuActivate16", "struct", ok, toHex(nv), toHex(jM));
            if (ok) {
                c.passed++;
            } else {
                c.failed++;
            }
        } else {
            c.add("mcuActivate16", "struct", false, str(nM), toHex(jM));
            c.failed++;
        }
    }

    // ---------- CSR 组装 ----------
    private static void testCsr(Ctx c) {
        // buildCsrBody(byte[], String, String, String, long, long)
        Object[][] csrVec = {
                {pattern(4, 3), "10001", "vin", "tok", 1700000000L, 1800000000L},
                {pattern(130, 7), "s2", "x", "y", 0L, 1L},
                {pattern(300, 11), "A", repeat('p', 130), "z", 0x7FFFFFFFL, 0x80000000L},
                {new byte[0], "", "", "", -1L, -2L},
        };
        for (int i = 0; i < csrVec.length; i++) {
            Object[] v = csrVec[i];
            Object n = c.nativeCall("buildCsrBody",
                    new Class[]{byte[].class, String.class, String.class, String.class, long.class, long.class},
                    v[0], v[1], v[2], v[3], v[4], v[5]);
            byte[] j = CsrCodec.buildCsrBody((byte[]) v[0], (String) v[1], (String) v[2], (String) v[3], (Long) v[4], (Long) v[5]);
            c.bytes("buildCsrBody", "case=" + i, n, j);
        }

        // wrapCsr(byte[], byte[])
        int[][] wArgs = {{1, 1}, {100, 130}, {300, 0}, {5, 255}};
        for (int[] a : wArgs) {
            byte[] x = pattern(a[0], 13);
            byte[] y = pattern(a[1], 29);
            Object n = c.nativeCall("wrapCsr", new Class[]{byte[].class, byte[].class}, x, y);
            c.bytes("wrapCsr", a[0] + "+" + a[1], n, CsrCodec.wrapCsr(x, y));
        }
    }

    // ---------- helpers ----------
    private static long parseBeMs(Object v, int off) {
        if (!(v instanceof byte[]) || ((byte[]) v).length < off + 8) {
            return -1;
        }
        byte[] b = (byte[]) v;
        long r = 0;
        for (int i = 0; i < 8; i++) {
            r = (r << 8) | (b[off + i] & 0xffL);
        }
        return r;
    }

    private static String repeat(char ch, int n) {
        char[] a = new char[n];
        Arrays.fill(a, ch);
        return new String(a);
    }

    private static byte[] pattern(int len, int seed) {
        byte[] b = new byte[len];
        for (int i = 0; i < len; i++) {
            b[i] = (byte) (((i * 37) & 0xff) + seed);
        }
        return b;
    }

    private static String clip(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 150 ? s.substring(0, 150) + "…" : s;
    }

    private static String hex(byte[] b) {
        if (b == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xff));
        }
        return sb.toString();
    }

    private static String toHex(byte[] b) {
        return hex(b);
    }

    private static String hexInt(int v) {
        return String.format("0x%08X", v);
    }

    private static String str(Object o) {
        return o == null ? "null" : String.valueOf(o);
    }

    private static String describe(Throwable th) {
        if (th.getCause() != null) {
            th = th.getCause();
        }
        return th.getClass().getSimpleName() + ": " + th.getMessage();
    }
}
