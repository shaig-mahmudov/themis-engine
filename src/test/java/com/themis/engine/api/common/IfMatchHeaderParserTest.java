package com.themis.engine.api.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IfMatchHeaderParserTest {

    @Test
    void returnsNullWhenAbsentBlankOrWildcard() {
        assertNull(IfMatchHeaderParser.parseExpectedVersion(null));
        assertNull(IfMatchHeaderParser.parseExpectedVersion(""));
        assertNull(IfMatchHeaderParser.parseExpectedVersion("   "));
        assertNull(IfMatchHeaderParser.parseExpectedVersion("*"));
        assertNull(IfMatchHeaderParser.parseExpectedVersion(" * "));
    }

    @Test
    void parsesStrongWeakAndBareNumericEtags() {
        assertEquals(0L, IfMatchHeaderParser.parseExpectedVersion("\"0\""));
        assertEquals(7L, IfMatchHeaderParser.parseExpectedVersion("\"7\""));
        assertEquals(12L, IfMatchHeaderParser.parseExpectedVersion("W/\"12\""));
        assertEquals(12L, IfMatchHeaderParser.parseExpectedVersion("w/\"12\""));
        assertEquals(5L, IfMatchHeaderParser.parseExpectedVersion("5"));
    }

    @Test
    void rejectsMalformedOrNegativeEtags() {
        assertThrows(IllegalArgumentException.class, () -> IfMatchHeaderParser.parseExpectedVersion("\"\""));
        assertThrows(IllegalArgumentException.class, () -> IfMatchHeaderParser.parseExpectedVersion("\"abc\""));
        assertThrows(IllegalArgumentException.class, () -> IfMatchHeaderParser.parseExpectedVersion("\"-1\""));
        assertThrows(IllegalArgumentException.class, () -> IfMatchHeaderParser.parseExpectedVersion("W/\"-2\""));
    }
}
