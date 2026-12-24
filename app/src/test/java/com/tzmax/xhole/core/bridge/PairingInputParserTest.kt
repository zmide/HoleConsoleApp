package com.tzmax.xhole.core.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingInputParserTest {

    @Test
    fun parse_sixDigitCode_usesDiscoveredPortAndFallbackHost() {
        val result = PairingInputParser.parse(
            rawInput = "123456",
            discoveredPort = 37123,
            discoveredHost = "192.168.1.18"
        )
        assertTrue(result is ParsedPairingInput.Valid)
        val valid = result as ParsedPairingInput.Valid
        assertEquals("127.0.0.1", valid.host)
        assertEquals(37123, valid.port)
        assertEquals("123456", valid.pairingCode)
        assertEquals("192.168.1.18", valid.fallbackHost)
    }

    @Test
    fun parse_spacedThreeByThreeCode_treatedAsSixDigitCodeNotPort() {
        val result = PairingInputParser.parse(
            rawInput = "123 456",
            discoveredPort = 41234
        )
        assertTrue(result is ParsedPairingInput.Valid)
        val valid = result as ParsedPairingInput.Valid
        assertEquals(41234, valid.port)
        assertEquals("123456", valid.pairingCode)
    }

    @Test
    fun parse_dashedCode_cleansSeparator() {
        val result = PairingInputParser.parse(
            rawInput = "654-321",
            discoveredPort = 38001
        )
        assertTrue(result is ParsedPairingInput.Valid)
        val valid = result as ParsedPairingInput.Valid
        assertEquals(38001, valid.port)
        assertEquals("654321", valid.pairingCode)
    }

    @Test
    fun parse_portAndCodeWithoutDiscoveredPort_supportsMultipleSeparators() {
        val samples = listOf(
            "37123 123456",
            "37123:123456",
            "37123/123456",
            "37123, 123456",
            "37123 123 456",
            "３７１２３：１２３４５６"
        )
        for (sample in samples) {
            val result = PairingInputParser.parse(rawInput = sample, discoveredPort = null)
            assertTrue("Expected valid for '$sample', got $result", result is ParsedPairingInput.Valid)
            val valid = result as ParsedPairingInput.Valid
            assertEquals("127.0.0.1", valid.host)
            assertEquals(37123, valid.port)
            assertEquals("123456", valid.pairingCode)
        }
    }

    @Test
    fun parse_explicitHostPortCode_extractsRemoteHost() {
        val result = PairingInputParser.parse(
            rawInput = "192.168.31.22:40123 987654",
            discoveredPort = 37123
        )
        assertTrue(result is ParsedPairingInput.Valid)
        val valid = result as ParsedPairingInput.Valid
        assertEquals("192.168.31.22", valid.host)
        assertEquals(40123, valid.port)
        assertEquals("987654", valid.pairingCode)
        assertNull(valid.fallbackHost)
    }

    @Test
    fun parse_fullWidthSixDigitCode_normalizesDigits() {
        val result = PairingInputParser.parse(
            rawInput = "　８８０１２３　",
            discoveredPort = 44556
        )
        assertTrue(result is ParsedPairingInput.Valid)
        val valid = result as ParsedPairingInput.Valid
        assertEquals(44556, valid.port)
        assertEquals("880123", valid.pairingCode)
    }

    @Test
    fun parse_codeOnlyWithoutDiscoveredPort_returnsHelpfulError() {
        val result = PairingInputParser.parse(rawInput = "123456", discoveredPort = null)
        assertTrue(result is ParsedPairingInput.Invalid)
        val invalid = result as ParsedPairingInput.Invalid
        assertTrue(invalid.reason.contains("端口"))
    }

    @Test
    fun parse_invalidInputs_returnInvalid() {
        assertTrue(PairingInputParser.parse("", discoveredPort = 37123) is ParsedPairingInput.Invalid)
        assertTrue(PairingInputParser.parse("12", discoveredPort = 37123) is ParsedPairingInput.Invalid)
        assertTrue(PairingInputParser.parse("99999:123456", discoveredPort = null) is ParsedPairingInput.Invalid)
        assertTrue(PairingInputParser.parse("abc def", discoveredPort = 37123) is ParsedPairingInput.Invalid)
    }

    @Test
    fun parseExplicit_handlesHostPortPastedIntoPortField() {
        val result = PairingInputParser.parseExplicit(
            hostRaw = "",
            portRaw = "192.168.1.9:39001",
            codeRaw = "112 233"
        )
        assertTrue(result is ParsedPairingInput.Valid)
        val valid = result as ParsedPairingInput.Valid
        assertEquals("192.168.1.9", valid.host)
        assertEquals(39001, valid.port)
        assertEquals("112233", valid.pairingCode)
    }
}
