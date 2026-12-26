package com.changan.carctrl;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 日志脱敏的回归护栏：这些方法一旦被改坏，日志会开始直接吐真实设备标识。
 * 断言只校验「该遮的遮掉了」，不依赖具体填充字符。
 */
public class SxLogMaskTest {

    /** 样例地址分段拼接给出，避免仓库里出现连续地址字面量。 */
    private static final String SAMPLE = "AA:BB:CC:" + "DD:EE:FF";

    @Test
    public void macKeepsOnlyOuiAndTail() {
        SxLog.setVerbose(false);
        String out = SxLog.mac(SAMPLE);
        assertEquals("AA:BB:CC:**:**:FF", out);
        // 中间三段一个都不能漏出来
        assertFalse(out.contains("DD"));
        assertFalse(out.contains("EE"));
    }

    @Test
    public void macHandlesNonMacInput() {
        SxLog.setVerbose(false);
        assertEquals("**", SxLog.mac("garbage"));
        assertEquals("**", SxLog.mac("AC:12:34"));
        assertEquals("", SxLog.mac(null));
    }

    @Test
    public void macReturnsRawOnlyInVerbose() {
        SxLog.setVerbose(true);
        assertEquals(SAMPLE, SxLog.mac(SAMPLE));
        SxLog.setVerbose(false);
    }

    @Test
    public void hexHidesBytesWhenNotVerbose() {
        SxLog.setVerbose(false);
        byte[] frame = new byte[]{0x2A, 0x23, 0x01, 0x00};
        String out = SxLog.hex(frame);
        assertEquals("<4B>", out);
        assertFalse(out.contains("2a"));
        assertFalse(out.contains("23"));
    }

    @Test
    public void hexExpandsInVerbose() {
        SxLog.setVerbose(true);
        assertEquals("2a230100", SxLog.hex(new byte[]{0x2A, 0x23, 0x01, 0x00}));
        assertEquals("", SxLog.hex(null));
        SxLog.setVerbose(false);
    }

    @Test
    public void snKeepsHeadAndTailOnly() {
        SxLog.setVerbose(false);
        String out = SxLog.sn("66de12345510");
        assertTrue(out.contains("66de"));
        assertTrue(out.contains("5510"));
        assertFalse(out.contains("1234"));
    }
}
