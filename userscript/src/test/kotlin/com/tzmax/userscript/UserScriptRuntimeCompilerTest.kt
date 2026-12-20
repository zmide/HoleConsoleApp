package com.tzmax.userscript

import com.tzmax.userscript.model.ResolvedRequire
import com.tzmax.userscript.model.ResolvedResource
import com.tzmax.userscript.model.ResolvedScriptAssets
import com.tzmax.userscript.model.UserScriptDocument
import com.tzmax.userscript.parser.UserScriptParser
import com.tzmax.userscript.runtime.CompileOptions
import com.tzmax.userscript.runtime.ExecutionMode
import com.tzmax.userscript.runtime.UserScriptRuntimeCompiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class UserScriptRuntimeCompilerTest {

    @Test
    fun compile_plainScriptImmediateEvalPreservesRawCode() {
        val parsed = UserScriptParser.parse("1 + 2")
        val doc = UserScriptDocument(id = "plain-1", parsed = parsed, extraIncludes = listOf("<all_urls>"))
        val compiled = UserScriptRuntimeCompiler.compile(
            document = doc,
            options = CompileOptions(executionMode = ExecutionMode.IMMEDIATE_EVAL)
        )
        assertEquals("1 + 2", compiled)
    }

    @Test
    fun compile_returnsNullWhenNewDocumentHasNoIncludeRules() {
        val parsed = UserScriptParser.parse("console.log(1);")
        val doc = UserScriptDocument(id = "no-rules", parsed = parsed)
        val compiled = UserScriptRuntimeCompiler.compile(
            document = doc,
            options = CompileOptions(executionMode = ExecutionMode.NEW_DOCUMENT)
        )
        assertNull(compiled)
    }

    @Test
    fun compile_v8EndToEndExecutionVerifiesGmApisRequireResourceXhrAndGuards() {
        val nodePath = findNodeBinary()
        assumeTrue("Skipping V8 execution test because node binary is not available", nodePath != null)

        val scriptSource = """
            // ==UserScript==
            // @name         V8 Verification Script
            // @namespace    https://tzmax.test/ns
            // @version      3.1.4
            // @match        https://*.example.com/*
            // @exclude      https://example.com/blocked*
            // @run-at       document-start
            // @require      https://cdn.test/helper.js
            // @resource     tpl https://cdn.test/tpl.txt
            // @grant        GM_info
            // @grant        unsafeWindow
            // @grant        GM_getValue
            // @grant        GM_setValue
            // @grant        GM_deleteValue
            // @grant        GM_listValues
            // @grant        GM_addValueChangeListener
            // @grant        GM_addStyle
            // @grant        GM_addElement
            // @grant        GM_getResourceText
            // @grant        GM_getResourceURL
            // @grant        GM_xmlhttpRequest
            // @grant        GM.getValue
            // @grant        GM.setValue
            // @grant        GM.xmlHttpRequest
            // @noframes
            // ==/UserScript==

            const events = [];
            GM_addValueChangeListener('counter', (k, oldV, newV, remote) => {
              events.push({ k, oldV, newV, remote });
            });
            const initial = GM_getValue('counter', 0);
            GM_setValue('counter', initial + 1);
            GM_setValue('ephemeral', 'temp');
            const keysBeforeDelete = GM_listValues().slice().sort();
            GM_deleteValue('ephemeral');

            const styleEl = GM_addStyle('body { color: blue; }');
            const divEl = GM_addElement('div', { id: 'injected-box', textContent: helperGreet('world') });

            let xhrJsonResult = null;
            GM_xmlhttpRequest({
              method: 'GET',
              url: '/api/ping',
              responseType: 'json',
              onload: (res) => { xhrJsonResult = res.response; }
            });

            unsafeWindow.__TEST_OUT__ = {
              infoName: GM_info.script.name,
              infoVersion: GM_info.script.version,
              initial,
              afterSet: GM_getValue('counter'),
              keysBeforeDelete,
              keysAfterDelete: GM_listValues().slice().sort(),
              events,
              styleTag: styleEl.tagName,
              styleText: styleEl.textContent,
              divId: divEl.attrs.id,
              divText: divEl.textContent,
              resText: GM_getResourceText('tpl'),
              resUrl: GM_getResourceURL('tpl'),
              ungrantedClipboardType: typeof GM_setClipboard,
              getXhrResult: () => xhrJsonResult
            };
            // trailing comment must not break wrapper closure
        """.trimIndent()

        val parsed = UserScriptParser.parse(scriptSource)
        val doc = UserScriptDocument(id = "v8-script", parsed = parsed, updatedAt = 999L)
        val tplBytes = Base64.getEncoder().encodeToString("HELLO_RESOURCE".toByteArray())
        val assets = ResolvedScriptAssets(
            requires = listOf(ResolvedRequire("https://cdn.test/helper.js", "function helperGreet(x) { return 'hi:' + x; }")),
            resources = mapOf(
                "tpl" to ResolvedResource(
                    name = "tpl",
                    url = "https://cdn.test/tpl.txt",
                    text = "HELLO_RESOURCE",
                    dataUrl = "data:text/plain;base64,$tplBytes",
                    mimeType = "text/plain"
                )
            ),
            storageSnapshot = mapOf("counter" to "10")
        )

        val compiled = UserScriptRuntimeCompiler.compile(
            document = doc,
            assets = assets,
            options = CompileOptions(
                executionMode = ExecutionMode.NEW_DOCUMENT,
                legacyReportBindingName = "__holeReport"
            )
        )
        assertNotNull(compiled)

        val jsFile = File.createTempFile("userscript_compiled_", ".js")
        val runnerFile = File.createTempFile("userscript_runner_", ".js")
        try {
            jsFile.writeText(compiled!!)
            runnerFile.writeText(
                """
                const fs = require('fs');
                const vm = require('vm');
                const code = fs.readFileSync(${escapeJsString(jsFile.absolutePath)}, 'utf8');

                function runInMockPage(href, opts = {}) {
                  const bridgeMsgs = [];
                  const appended = [];
                  const makeEl = (tag) => ({
                    tagName: tag.toUpperCase(),
                    attrs: {},
                    textContent: '',
                    children: [],
                    setAttribute(k, v) { this.attrs[k] = v; },
                    appendChild(c) { this.children.push(c); appended.push(c); return c; }
                  });
                  const head = makeEl('head');
                  const listeners = {};
                  const document = {
                    readyState: opts.readyState || 'loading',
                    head: opts.nullHead ? null : head,
                    documentElement: opts.nullHead ? null : makeEl('html'),
                    body: opts.body || null,
                    createElement: makeEl,
                    addEventListener(ev, fn) { (listeners[ev] = listeners[ev] || []).push(fn); }
                  };
                  const win = {
                    location: { href },
                    document,
                    URL,
                    Buffer,
                    Date,
                    RegExp,
                    JSON,
                    Promise,
                    Object,
                    Array,
                    String,
                    Number,
                    Boolean,
                    Uint8Array,
                    ArrayBuffer,
                    setTimeout,
                    console,
                    __usBridge: (payload) => bridgeMsgs.push(JSON.parse(payload))
                  };
                  win.window = win;
                  win.globalThis = win;
                  win.self = win;
                  win.top = opts.isIframe ? {} : win;

                  vm.runInNewContext(code, win);

                  // Simulate host responding to xhr.request via window.__usDispatch
                  const xhrReq = bridgeMsgs.find(m => m.type === 'xhr.request');
                  if (xhrReq) {
                    win.__usDispatch({
                      type: 'xhr.response',
                      requestId: xhrReq.requestId,
                      status: 200,
                      statusText: 'OK',
                      responseHeaders: 'content-type: application/json\r\n',
                      responseText: JSON.stringify({ pong: 123 }),
                      finalUrl: xhrReq.url
                    });
                  }
                  // Simulate remote storage update via window.__usDispatch
                  if (win.__usDispatch) {
                    win.__usDispatch({
                      type: 'storage.remote',
                      scriptId: 'v8-script',
                      key: 'counter',
                      oldValueJson: '11',
                      newValueJson: '99'
                    });
                  }
                  return { win, bridgeMsgs, appended, listeners };
                }

                // 1. Matching URL top-level window
                const r1 = runInMockPage('https://sub.example.com/page');
                const out = r1.win.__TEST_OUT__;
                if (!out) throw new Error('Script did not execute on matching URL');
                if (out.infoName !== 'V8 Verification Script') throw new Error('Bad GM_info.name: ' + out.infoName);
                if (out.infoVersion !== '3.1.4') throw new Error('Bad GM_info.version');
                if (out.initial !== 10 || out.afterSet !== 11) throw new Error('Storage round-trip failed');
                if (out.keysBeforeDelete.join(',') !== 'counter,ephemeral') throw new Error('Bad listValues before delete');
                if (out.keysAfterDelete.join(',') !== 'counter') throw new Error('Bad listValues after delete');
                if (out.events.length !== 2) throw new Error('Expected local + remote value change events, got ' + out.events.length);
                if (out.events[0].remote !== false || out.events[1].remote !== true || out.events[1].newV !== 99) {
                  throw new Error('Bad value change listener payload: ' + JSON.stringify(out.events));
                }
                if (out.styleTag !== 'STYLE' || out.styleText !== 'body { color: blue; }') throw new Error('GM_addStyle failed');
                if (out.divId !== 'injected-box' || out.divText !== 'hi:world') throw new Error('@require + GM_addElement failed');
                if (out.resText !== 'HELLO_RESOURCE' || !out.resUrl.startsWith('data:text/plain;base64,')) throw new Error('@resource failed');
                if (out.ungrantedClipboardType !== 'undefined') throw new Error('Ungranted API leaked: ' + out.ungrantedClipboardType);
                if (!out.getXhrResult() || out.getXhrResult().pong !== 123) throw new Error('GM_xmlhttpRequest dispatch failed');
                const xhrReqMsg = r1.bridgeMsgs.find(m => m.type === 'xhr.request');
                if (xhrReqMsg.url !== 'https://sub.example.com/api/ping') throw new Error('Relative URL resolution failed: ' + xhrReqMsg.url);
                const reportMsg = r1.bridgeMsgs.find(m => m.type === 'report');
                if (!reportMsg || !reportMsg.ok) throw new Error('Missing ok report: ' + JSON.stringify(reportMsg));

                // 2. Excluded URL must NOT execute
                const r2 = runInMockPage('https://example.com/blocked/secret');
                if (r2.win.__TEST_OUT__) throw new Error('Script executed on excluded URL');

                // 3. Iframe must NOT execute (@noframes)
                const r3 = runInMockPage('https://sub.example.com/frame', { isIframe: true });
                if (r3.win.__TEST_OUT__) throw new Error('Script executed in iframe despite @noframes');

                console.log('V8_ALL_CHECKS_PASSED');
                """.trimIndent()
            )

            val process = ProcessBuilder(nodePath!!, runnerFile.absolutePath)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            assertEquals("Node V8 check failed:\n$output", 0, exitCode)
            assertTrue("Expected V8_ALL_CHECKS_PASSED in output:\n$output", output.contains("V8_ALL_CHECKS_PASSED"))
        } finally {
            jsFile.delete()
            runnerFile.delete()
        }
    }

    @Test
    fun compile_v8DocumentEndDefersUntilDomContentLoadedAndReportsExceptions() {
        val nodePath = findNodeBinary()
        assumeTrue("Skipping V8 execution test because node binary is not available", nodePath != null)

        val scriptSource = """
            // ==UserScript==
            // @name DeferredBoom
            // @match https://example.com/*
            // @run-at document-end
            // @grant none
            // ==/UserScript==
            window.__RAN_ON_END__ = true;
            throw new Error('intentional-boom');
        """.trimIndent()

        val doc = UserScriptDocument(id = "doc-end-1", parsed = UserScriptParser.parse(scriptSource))
        val compiled = UserScriptRuntimeCompiler.compile(doc, options = CompileOptions(executionMode = ExecutionMode.NEW_DOCUMENT))!!

        val jsFile = File.createTempFile("userscript_end_", ".js")
        val runnerFile = File.createTempFile("userscript_end_runner_", ".js")
        try {
            jsFile.writeText(compiled)
            runnerFile.writeText(
                """
                const fs = require('fs');
                const vm = require('vm');
                const code = fs.readFileSync(${escapeJsString(jsFile.absolutePath)}, 'utf8');
                const reports = [];
                const listeners = {};
                const win = {
                  location: { href: 'https://example.com/test' },
                  document: {
                    readyState: 'loading',
                    addEventListener(ev, fn) { (listeners[ev] = listeners[ev] || []).push(fn); }
                  },
                  addEventListener() {},
                  Date, RegExp, JSON, Object, Array, String, Number, Boolean, Error,
                  __usBridge: (s) => reports.push(JSON.parse(s))
                };
                win.window = win;
                win.self = win;
                win.top = win;
                vm.runInNewContext(code, win);

                if (win.__RAN_ON_END__) throw new Error('Should NOT run before DOMContentLoaded');
                win.document.readyState = 'interactive';
                (listeners['DOMContentLoaded'] || []).forEach(fn => fn());

                if (!win.__RAN_ON_END__) throw new Error('Should have run on DOMContentLoaded');
                if (reports.length !== 1 || reports[0].ok !== false || !reports[0].output.includes('intentional-boom')) {
                  throw new Error('Expected failure report: ' + JSON.stringify(reports));
                }
                console.log('V8_DOC_END_PASSED');
                """.trimIndent()
            )
            val process = ProcessBuilder(nodePath!!, runnerFile.absolutePath)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            assertEquals("Node V8 check failed:\n$output", 0, exitCode)
            assertTrue(output.contains("V8_DOC_END_PASSED"))
        } finally {
            jsFile.delete()
            runnerFile.delete()
        }
    }

    private fun findNodeBinary(): String? {
        val candidates = listOf("node", "/usr/local/bin/node", "/opt/homebrew/bin/node")
        for (cmd in candidates) {
            val ok = runCatching {
                val p = ProcessBuilder(cmd, "-v").start()
                p.waitFor() == 0
            }.getOrDefault(false)
            if (ok) return cmd
        }
        return null
    }

    private fun escapeJsString(value: String): String {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
