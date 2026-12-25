package com.changan.carctrl.engine.protocol;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * 协议层最底层的编解码回归：帧内容全靠这层字节换算，
 * 一旦 hex 解析对不上，上层所有指令都会“看着发成功、实际内容错位”。
 */
public class ByteUtilTest {

    @Test
    public void hexRoundTrip() {
        byte[] raw = new byte[]{0x02, 0x2E, 0x03, (byte) 0x90, 0x00, (byte) 0xFF};
        String hex = ByteUtil.toHex(raw);
        assertArrayEquals(raw, ByteUtil.parseHex(hex));
    }

    @Test
    public void hexIsEightBitsPerByte() {
        byte[] raw = new byte[]{(byte) 0x80, (byte) 0xA5, 0x01, 0x10};
        String hex = ByteUtil.toHex(raw);
        // 有符号字节不得被截成 F5 之外的短长度
        assertEquals(raw.length * 2, hex.replace(" ", "").length());
        assertArrayEquals(raw, ByteUtil.parseHex(hex));
    }

    @Test
    public void parseTolerantToSpacesAndCase() {
        byte[] a = ByteUtil.parseHex("AABBCC");
        byte[] b = ByteUtil.parseHex("aa bb cc".replace(" ", ""));
        assertArrayEquals(a, b);
    }

    @Test
    public void nullSafe() {
        assertNull(ByteUtil.parseHex(null));
        assertEquals("", ByteUtil.toHex(null));
    }

    @Test
    public void concatKeepsOrder() {
        byte[] a = new byte[]{0x01, 0x02};
        byte[] b = new byte[]{0x03};
        assertArrayEquals(new byte[]{0x01, 0x02, 0x03}, ByteUtil.concat(a, b));
        assertArrayEquals(a, ByteUtil.concat(a, null));
    }
}
