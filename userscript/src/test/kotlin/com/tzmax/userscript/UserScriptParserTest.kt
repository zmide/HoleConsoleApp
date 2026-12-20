package com.tzmax.userscript

import com.tzmax.userscript.model.UserScriptGrant
import com.tzmax.userscript.model.UserScriptRunAt
import com.tzmax.userscript.parser.UserScriptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserScriptParserTest {

    @Test
    fun parse_fullTampermonkeyHeaderWithBomAndCrlf() {
        val raw = "\uFEFF// ==UserScript==\r\n" +
            "// @name         Awesome Helper\r\n" +
            "// @name:zh-CN   超级助手\r\n" +
            "// @namespace    https://example.com/ns\r\n" +
            "// @version      1.2.3\r\n" +
            "// @description  Default desc\r\n" +
            "// @description:zh-CN  中文描述\r\n" +
            "// @author       Alice\r\n" +
            "// @homepageURL  https://example.com/helper\r\n" +
            "// @icon         https://example.com/icon.png\r\n" +
            "// @match        https://*.example.com/*\r\n" +
            "// @include      https://www.google.tld/search*\r\n" +
            "// @exclude      *://example.com/login*\r\n" +
            "// @exclude-match https://admin.example.com/*\r\n" +
            "// @run-at       document-body\r\n" +
            "// @require      https://cdn.example.com/lib.js\r\n" +
            "// @resource     styles\thttps://cdn.example.com/theme.css\r\n" +
            "// @connect      api.example.com\r\n" +
            "// @connect      self\r\n" +
            "// @grant        GM_getValue\r\n" +
            "// @grant        GM_setValue\r\n" +
            "// @grant        GM_xmlhttpRequest\r\n" +
            "// @noframes\r\n" +
            "// ==/UserScript==\r\n\r\n" +
            "console.log('hello');"

        assertTrue(UserScriptParser.hasMetadataBlock(raw))
        val parsed = UserScriptParser.parse(raw)

        assertTrue(parsed.hasMetadataBlock)
        assertEquals("Awesome Helper", parsed.metadata.name)
        assertEquals("超级助手", parsed.metadata.resolveName("zh-CN"))
        assertEquals("超级助手", parsed.metadata.resolveName("zh"))
        assertEquals("Awesome Helper", parsed.metadata.resolveName("fr-FR"))
        assertEquals("中文描述", parsed.metadata.resolveDescription("zh_CN"))
        assertEquals("https://example.com/ns", parsed.metadata.namespace)
        assertEquals("1.2.3", parsed.metadata.version)
        assertEquals("Alice", parsed.metadata.author)
        assertEquals("https://example.com/helper", parsed.metadata.homepage)
        assertEquals("https://example.com/icon.png", parsed.metadata.icon)
        assertEquals(listOf("https://*.example.com/*"), parsed.metadata.matches)
        assertEquals(listOf("https://www.google.tld/search*"), parsed.metadata.includes)
        assertEquals(listOf("*://example.com/login*"), parsed.metadata.excludes)
        assertEquals(listOf("https://admin.example.com/*"), parsed.metadata.excludeMatches)
        assertEquals(UserScriptRunAt.DOCUMENT_BODY, parsed.metadata.runAt)
        assertEquals(listOf("https://cdn.example.com/lib.js"), parsed.metadata.requires)
        assertEquals(1, parsed.metadata.resources.size)
        assertEquals("styles", parsed.metadata.resources[0].name)
        assertEquals("https://cdn.example.com/theme.css", parsed.metadata.resources[0].url)
        assertEquals(listOf("api.example.com", "self"), parsed.metadata.connects)
        assertTrue(parsed.metadata.noFrames)
        assertFalse(parsed.isGrantNone)
        assertTrue(parsed.requiresHostBridge)
        assertTrue(parsed.usesStorage)
        assertTrue(parsed.usesAssets)
        assertEquals("console.log('hello');", parsed.body)
        assertNotNull(parsed.rawMetadataBlock)
    }

    @Test
    fun parse_detectsImplicitGrantsWhenOmittedAndRespectsGrantNone() {
        val implicitScript = """
            // ==UserScript==
            // @name Implicit
            // @match *://*/*
            // ==/UserScript==
            GM_addStyle('body { color: red; }');
            const v = GM_getValue('k', 1);
            GM.setValue('k', v + 1);
        """.trimIndent()

        val parsedImplicit = UserScriptParser.parse(implicitScript)
        assertTrue(UserScriptGrant.GM_ADD_STYLE in parsedImplicit.effectiveGrants)
        assertTrue(UserScriptGrant.GM_GET_VALUE in parsedImplicit.effectiveGrants)
        assertTrue(UserScriptGrant.GM_DOT_SET_VALUE in parsedImplicit.effectiveGrants)
        assertFalse(parsedImplicit.isGrantNone)

        val grantNoneScript = """
            // ==UserScript==
            // @name NoneScript
            // @match *://*/*
            // @grant none
            // ==/UserScript==
            GM_addStyle('ignored');
        """.trimIndent()

        val parsedNone = UserScriptParser.parse(grantNoneScript)
        assertTrue(parsedNone.isGrantNone)
        assertEquals(setOf(UserScriptGrant.NONE), parsedNone.effectiveGrants)
        assertFalse(parsedNone.requiresHostBridge)
    }

    @Test
    fun parse_plainJavaScriptWithoutMetadataBlock() {
        val plain = "document.title = 'Patched';"
        assertFalse(UserScriptParser.hasMetadataBlock(plain))
        val parsed = UserScriptParser.parse(plain)
        assertFalse(parsed.hasMetadataBlock)
        assertNull(parsed.rawMetadataBlock)
        assertEquals(plain, parsed.body)
        assertTrue(parsed.effectiveGrants.isEmpty())
        assertTrue(parsed.isGrantNone)
    }

    @Test
    fun formatMetadataBlock_roundTripsCleanly() {
        val src = """
            // ==UserScript==
            // @name Demo
            // @version 2.0
            // @match https://example.com/*
            // @grant GM_addStyle
            // @noframes
            // ==/UserScript==
            console.log(1);
        """.trimIndent()
        val first = UserScriptParser.parse(src)
        val formatted = UserScriptParser.formatMetadataBlock(first.metadata) + "\nconsole.log(1);"
        val second = UserScriptParser.parse(formatted)
        assertEquals(first.metadata.name, second.metadata.name)
        assertEquals(first.metadata.version, second.metadata.version)
        assertEquals(first.metadata.matches, second.metadata.matches)
        assertEquals(first.metadata.grants, second.metadata.grants)
        assertEquals(first.metadata.noFrames, second.metadata.noFrames)
    }
}
