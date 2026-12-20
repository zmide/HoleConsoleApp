package com.tzmax.xhole.core.cdp

import com.tzmax.xhole.core.matcher.UrlPatternMatcher
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.db.ScriptRunAt
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentStartScriptBuilderTest {

    @Test
    fun toJsRegexSource_neverEmitsJavaQuoteTokensAndEscapesCorrectly() {
        val jsRegex = UrlPatternMatcher.toJsRegexSource("https://a.b.com/p?x=1&y=*")
        assertNotNull(jsRegex)
        assertFalse("JS RegExp must not contain Java \\Q token", jsRegex!!.contains("\\Q"))
        assertFalse("JS RegExp must not contain Java \\E token", jsRegex.contains("\\E"))
        assertTrue(jsRegex.contains("\\."))
        assertTrue(jsRegex.contains("\\?"))
        assertTrue(jsRegex.endsWith(".*$"))
    }

    @Test
    fun build_generatesGuardedIifeWithBindingReporterAndExclusions() {
        val script = ScriptEntity(
            id = "s-doc-start",
            name = "Early Hook",
            urlRule = "*://example.com/*",
            excludeUrlRule = "*://example.com/admin/*",
            scriptContent = "window.__EARLY__ = 1;",
            runAt = ScriptRunAt.DOCUMENT_START.name
        )
        val built = DocumentStartScriptBuilder.build(
            script = script,
            globalExcludeUrlRules = listOf("*://example.com/pay/*")
        )
        assertNotNull(built)
        assertTrue(built!!.contains("window.${DocumentStartScriptBuilder.REPORT_BINDING_NAME}"))
        assertTrue(built.contains("s-doc-start"))
        assertTrue(built.contains("window.__EARLY__ = 1;"))
        assertTrue(built.contains("admin"))
        assertTrue(built.contains("pay"))
    }
}
