package com.tzmax.userscript.runtime

import com.google.gson.Gson
import com.tzmax.userscript.bridge.UserScriptBridgeProtocol
import com.tzmax.userscript.matcher.JsRegexSpec
import com.tzmax.userscript.matcher.UserScriptUrlMatcher
import com.tzmax.userscript.model.ResolvedScriptAssets
import com.tzmax.userscript.model.UserScriptDocument
import com.tzmax.userscript.model.UserScriptGrant
import com.tzmax.userscript.model.UserScriptRunAt

/**
 * Controls how [UserScriptRuntimeCompiler] generates the executable JavaScript payload.
 */
enum class ExecutionMode {
    /**
     * Installed before page navigation (e.g., `Page.addScriptToEvaluateOnNewDocument`).
     * Enforces URL include/exclude guards, `@noframes`, `@run-at` lifecycle timing,
     * and reports execution outcome back through the bridge binding.
     */
    NEW_DOCUMENT,

    /**
     * Evaluated immediately against an already-loaded document (e.g., `Runtime.evaluate`).
     * Plain non-UserScript snippets execute directly to preserve REPL return previews,
     * while UserScripts receive their full `GM_*` / `GM.*` / `@require` / `@resource` sandbox.
     */
    IMMEDIATE_EVAL
}

data class CompileOptions(
    val executionMode: ExecutionMode = ExecutionMode.NEW_DOCUMENT,
    val globalExcludeRules: List<String> = emptyList(),
    val bridgeBindingName: String = UserScriptBridgeProtocol.DEFAULT_BINDING_NAME,
    val legacyReportBindingName: String? = null,
    val dispatchFunctionName: String = UserScriptBridgeProtocol.DEFAULT_DISPATCH_FUNCTION,
    val runtimePropertyName: String = UserScriptBridgeProtocol.DEFAULT_RUNTIME_PROPERTY,
    val scriptHandlerName: String = "HoleUserScript",
    val scriptHandlerVersion: String = "0.1.0",
    val enforceUrlGuards: Boolean = executionMode == ExecutionMode.NEW_DOCUMENT,
    val skipPlainScriptWrapper: Boolean = true
)

/**
 * Compiles a [UserScriptDocument] + [ResolvedScriptAssets] into a self-contained, zero-race
 * JavaScript bundle compatible with Chrome, Android System WebView, and standard V8 contexts.
 */
object UserScriptRuntimeCompiler {

    private val gson = Gson()

    /**
     * Compiles [document] into executable JS. Returns `null` only when [CompileOptions.enforceUrlGuards]
     * is `true` and the script has zero valid include rules.
     */
    fun compile(
        document: UserScriptDocument,
        assets: ResolvedScriptAssets = ResolvedScriptAssets(),
        options: CompileOptions = CompileOptions()
    ): String? {
        // Fast path: plain non-UserScript expression in IMMEDIATE_EVAL preserves REPL return values
        if (options.executionMode == ExecutionMode.IMMEDIATE_EVAL &&
            options.skipPlainScriptWrapper &&
            !document.isUserScript &&
            !document.parsed.usesAssets
        ) {
            return document.parsed.body
        }

        val matchSpec = UserScriptUrlMatcher.compileJsMatchSpec(
            document = document,
            globalExcludeRules = options.globalExcludeRules
        )
        if (options.enforceUrlGuards && matchSpec.includes.isEmpty()) {
            return null
        }

        val meta = document.parsed.metadata
        val grants = document.parsed.effectiveGrants
        val runAt = document.effectiveRunAt

        val sidJson = toJsJson(document.id)
        val snameJson = toJsJson(document.displayName)
        val runAtJson = toJsJson(runAt.wireValue)
        val updatedAtJson = document.updatedAt.toString()
        val bindingJson = toJsJson(options.bridgeBindingName)
        val dispatchFnName = options.dispatchFunctionName
        val runtimePropName = options.runtimePropertyName

        val includesJson = toJsJson(matchSpec.includes.map { toGuardRegexMap(it) })
        val excludesJson = toJsJson(matchSpec.excludes.map { toGuardRegexMap(it) })
        val storageJson = toJsJson(assets.storageSnapshot)
        val resourcesJson = toJsJson(
            assets.resources.mapValues { (_, res) ->
                mapOf(
                    "name" to res.name,
                    "url" to res.url,
                    "text" to res.text,
                    "dataUrl" to res.dataUrl,
                    "mimeType" to res.mimeType
                )
            }
        )
        val gmInfoJson = toJsJson(buildGmInfoObject(document, options))
        val grantsSetJson = toJsJson(grants.toList())

        val combinedUserCode = buildCombinedCode(assets, document.parsed.body)
        val isImmediate = options.executionMode == ExecutionMode.IMMEDIATE_EVAL

        val sb = StringBuilder(combinedUserCode.length + 6_144)

        if (isImmediate) {
            sb.appendLine("(function() {")
        } else {
            sb.appendLine("(() => {")
        }

        // 1. Frame & URL guards
        if (meta.noFrames) {
            sb.appendLine("  try { if (window.top !== window.self) return; } catch (_) { return; }")
        }

        sb.appendLine("  const __sid = $sidJson;")
        sb.appendLine("  const __sname = $snameJson;")
        sb.appendLine("  const __runAt = $runAtJson;")
        sb.appendLine("  const __url = String((typeof location !== 'undefined' && location && location.href) || '');")

        if (options.enforceUrlGuards) {
            sb.appendLine(
                """
                  try {
                    const __incs = $includesJson;
                    let __matched = false;
                    for (let __i = 0; __i < __incs.length; __i++) {
                      if (new RegExp(__incs[__i].s, __incs[__i].f).test(__url)) {
                        __matched = true;
                        break;
                      }
                    }
                    if (!__matched) return;
                    const __excls = $excludesJson;
                    for (let __i = 0; __i < __excls.length; __i++) {
                      if (new RegExp(__excls[__i].s, __excls[__i].f).test(__url)) return;
                    }
                  } catch (_) {
                    return;
                  }
                """.trimIndent()
            )
        }

        // 2. Shared page runtime & host-to-page dispatcher (installed lazily once per window)
        sb.appendLine(
            """
              const __bindingName = $bindingJson;
              const __root = typeof window !== 'undefined' ? window : globalThis;
              let __rt = __root[${toJsJson(runtimePropName)}];
              if (!__rt) {
                __rt = {
                  xhrCallbacks: Object.create(null),
                  storageListeners: Object.create(null),
                  stores: Object.create(null),
                  menuCommands: Object.create(null),
                  executedDocs: Object.create(null),
                  seq: 0
                };
                try {
                  Object.defineProperty(__root, ${toJsJson(runtimePropName)}, {
                    value: __rt,
                    configurable: false,
                    enumerable: false,
                    writable: false
                  });
                } catch (_) {
                  __root[${toJsJson(runtimePropName)}] = __rt;
                }
              }
              if (typeof __root[${toJsJson(dispatchFnName)}] !== 'function') {
                const __dispatch = function(rawMsg) {
                  let msg = rawMsg;
                  if (typeof msg === 'string') {
                    try { msg = JSON.parse(msg); } catch (_) { return false; }
                  }
                  if (!msg || typeof msg !== 'object') return false;
                  if (msg.type === ${toJsJson(UserScriptBridgeProtocol.EVENT_XHR_RESPONSE)}) {
                    const cb = __rt.xhrCallbacks[msg.requestId];
                    if (typeof cb === 'function') {
                      delete __rt.xhrCallbacks[msg.requestId];
                      try { cb(msg); } catch (_) {}
                      return true;
                    }
                    return false;
                  }
                  if (msg.type === ${toJsJson(UserScriptBridgeProtocol.EVENT_STORAGE_REMOTE)}) {
                    const targetStore = __rt.stores[msg.scriptId];
                    if (targetStore) {
                      if (msg.newValueJson !== undefined) {
                        targetStore[msg.key] = msg.newValueJson;
                      } else {
                        delete targetStore[msg.key];
                      }
                    }
                    const listeners = __rt.storageListeners[msg.scriptId];
                    if (listeners) {
                      const oldVal = msg.oldValueJson !== undefined ? __tryParseJson(msg.oldValueJson) : undefined;
                      const newVal = msg.newValueJson !== undefined ? __tryParseJson(msg.newValueJson) : undefined;
                      for (const lid in listeners) {
                        const entry = listeners[lid];
                        if (entry && entry.key === msg.key && typeof entry.cb === 'function') {
                          try { entry.cb(msg.key, oldVal, newVal, true); } catch (_) {}
                        }
                      }
                    }
                    return true;
                  }
                  if (msg.type === ${toJsJson(UserScriptBridgeProtocol.EVENT_MENU_INVOKE)}) {
                    const fn = __rt.menuCommands[msg.commandId];
                    if (typeof fn === 'function') {
                      try { fn(); } catch (_) {}
                      return true;
                    }
                    return false;
                  }
                  return false;
                };
                try {
                  Object.defineProperty(__root, ${toJsJson(dispatchFnName)}, {
                    value: __dispatch,
                    configurable: false,
                    enumerable: false,
                    writable: false
                  });
                } catch (_) {
                  __root[${toJsJson(dispatchFnName)}] = __dispatch;
                }
              }
              function __tryParseJson(str) {
                try { return JSON.parse(str); } catch (_) { return undefined; }
              }
              function __sendBridge(payload) {
                try {
                  const fn = __root[__bindingName];
                  if (typeof fn === 'function') {
                    fn(JSON.stringify(payload));
                    return true;
                  }
                } catch (_) {}
                return false;
              }
              function __b64ToBytes(b64) {
                if (!b64) return new Uint8Array(0);
                if (typeof atob === 'function') {
                  const bin = atob(b64);
                  const out = new Uint8Array(bin.length);
                  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
                  return out;
                }
                if (typeof Buffer !== 'undefined') {
                  return new Uint8Array(Buffer.from(b64, 'base64'));
                }
                return new Uint8Array(0);
              }
              function __bytesToB64(bytes) {
                if (typeof Buffer !== 'undefined') {
                  return Buffer.from(bytes).toString('base64');
                }
                let bin = '';
                for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
                return typeof btoa === 'function' ? btoa(bin) : '';
              }
            """.trimIndent()
        )

        // 3. Per-script GM_* / GM.* API implementation
        sb.appendLine(
            """
              const __grants = Object.create(null);
              ($grantsSetJson).forEach(function(g) { __grants[g] = true; });
              const __GM_info = $gmInfoJson;
              const __store = Object.assign(__rt.stores[__sid] || Object.create(null), $storageJson);
              __rt.stores[__sid] = __store;
              const __resources = $resourcesJson;
              if (!__rt.storageListeners[__sid]) {
                __rt.storageListeners[__sid] = Object.create(null);
              }
              const __scriptListeners = __rt.storageListeners[__sid];

              function __notifyLocalStorage(key, oldVal, newVal) {
                for (const lid in __scriptListeners) {
                  const entry = __scriptListeners[lid];
                  if (entry && entry.key === key && typeof entry.cb === 'function') {
                    try { entry.cb(key, oldVal, newVal, false); } catch (_) {}
                  }
                }
              }

              function __impl_getValue(key, defaultValue) {
                const k = String(key);
                if (!Object.prototype.hasOwnProperty.call(__store, k)) return defaultValue;
                const parsed = __tryParseJson(__store[k]);
                return parsed === undefined ? defaultValue : parsed;
              }

              function __impl_setValue(key, value) {
                const k = String(key);
                const hadOld = Object.prototype.hasOwnProperty.call(__store, k);
                const oldVal = hadOld ? __tryParseJson(__store[k]) : undefined;
                if (value === undefined) {
                  delete __store[k];
                  __sendBridge({ type: ${toJsJson(UserScriptBridgeProtocol.TYPE_STORAGE_DELETE)}, scriptId: __sid, key: k });
                  __notifyLocalStorage(k, oldVal, undefined);
                  return;
                }
                const valueJson = JSON.stringify(value);
                __store[k] = valueJson;
                __sendBridge({ type: ${toJsJson(UserScriptBridgeProtocol.TYPE_STORAGE_SET)}, scriptId: __sid, key: k, valueJson: valueJson });
                __notifyLocalStorage(k, oldVal, __tryParseJson(valueJson));
              }

              function __impl_deleteValue(key) {
                const k = String(key);
                const hadOld = Object.prototype.hasOwnProperty.call(__store, k);
                const oldVal = hadOld ? __tryParseJson(__store[k]) : undefined;
                delete __store[k];
                __sendBridge({ type: ${toJsJson(UserScriptBridgeProtocol.TYPE_STORAGE_DELETE)}, scriptId: __sid, key: k });
                if (hadOld) __notifyLocalStorage(k, oldVal, undefined);
              }

              function __impl_listValues() {
                return Object.keys(__store);
              }

              function __impl_addValueChangeListener(name, callback) {
                const lid = 'vl_' + (++__rt.seq);
                __scriptListeners[lid] = { key: String(name), cb: callback };
                return lid;
              }

              function __impl_removeValueChangeListener(listenerId) {
                delete __scriptListeners[listenerId];
              }

              function __impl_addStyle(css) {
                const doc = __root.document;
                if (!doc) return null;
                const style = doc.createElement('style');
                style.type = 'text/css';
                style.textContent = String(css == null ? '' : css);
                const attach = function() {
                  const parent = doc.head || doc.documentElement;
                  if (parent && typeof parent.appendChild === 'function') {
                    parent.appendChild(style);
                    return true;
                  }
                  return false;
                };
                if (!attach()) {
                  if (typeof MutationObserver === 'function') {
                    const obs = new MutationObserver(function() {
                      if (attach()) { try { obs.disconnect(); } catch (_) {} }
                    });
                    try { obs.observe(doc, { childList: true, subtree: true }); } catch (_) {}
                  }
                  if (typeof doc.addEventListener === 'function') {
                    doc.addEventListener('DOMContentLoaded', attach, { once: true });
                  }
                }
                return style;
              }

              function __impl_addElement(a, b, c) {
                const doc = __root.document;
                if (!doc) return null;
                let parent = null;
                let tagName = '';
                let attrs = null;
                if (typeof a === 'string') {
                  tagName = a;
                  attrs = b || null;
                } else {
                  parent = a;
                  tagName = String(b || '');
                  attrs = c || null;
                }
                const el = doc.createElement(tagName);
                if (attrs && typeof attrs === 'object') {
                  for (const key in attrs) {
                    if (!Object.prototype.hasOwnProperty.call(attrs, key)) continue;
                    if (key === 'textContent') {
                      el.textContent = String(attrs[key]);
                    } else if (key === 'innerHTML') {
                      el.innerHTML = String(attrs[key]);
                    } else if (attrs[key] !== undefined && attrs[key] !== null) {
                      el.setAttribute(key, String(attrs[key]));
                    }
                  }
                }
                const targetParent = parent || doc.head || doc.documentElement || doc.body;
                if (targetParent && typeof targetParent.appendChild === 'function') {
                  targetParent.appendChild(el);
                }
                return el;
              }

              function __impl_getResourceText(name) {
                const res = __resources[String(name)];
                return res && res.text != null ? res.text : null;
              }

              function __impl_getResourceURL(name) {
                const res = __resources[String(name)];
                return res && res.dataUrl != null ? res.dataUrl : null;
              }

              function __impl_log() {
                const args = Array.prototype.slice.call(arguments);
                try {
                  if (typeof console !== 'undefined' && console.log) {
                    console.log.apply(console, ['[' + __sname + ']'].concat(args));
                  }
                } catch (_) {}
                __sendBridge({
                  type: ${toJsJson(UserScriptBridgeProtocol.TYPE_LOG)},
                  scriptId: __sid,
                  scriptName: __sname,
                  level: 'info',
                  message: args.map(function(x) { return typeof x === 'string' ? x : (function(){ try { return JSON.stringify(x); } catch(_) { return String(x); } })(); }).join(' ')
                });
              }

              function __impl_setClipboard(data, info, cb) {
                const text = String(data == null ? '' : data);
                const mime = typeof info === 'string' ? info : (info && info.mimetype) || 'text/plain';
                const sent = __sendBridge({
                  type: ${toJsJson(UserScriptBridgeProtocol.TYPE_CLIPBOARD_SET)},
                  scriptId: __sid,
                  data: text,
                  mimeType: mime
                });
                if (!sent && typeof navigator !== 'undefined' && navigator.clipboard && navigator.clipboard.writeText) {
                  try { navigator.clipboard.writeText(text); } catch (_) {}
                }
                if (typeof cb === 'function') { try { cb(); } catch (_) {} }
              }

              function __impl_openInTab(url, options) {
                const href = String(url || '');
                const active = typeof options === 'boolean' ? !options : (options && typeof options.active === 'boolean' ? options.active : true);
                const sent = __sendBridge({
                  type: ${toJsJson(UserScriptBridgeProtocol.TYPE_TAB_OPEN)},
                  scriptId: __sid,
                  url: href,
                  active: active
                });
                let win = null;
                if (!sent && typeof __root.open === 'function') {
                  try { win = __root.open(href, '_blank'); } catch (_) {}
                }
                return {
                  closed: false,
                  close: function() { if (win && typeof win.close === 'function') win.close(); this.closed = true; },
                  focus: function() { if (win && typeof win.focus === 'function') win.focus(); }
                };
              }

              function __impl_registerMenuCommand(caption, onClick) {
                const cid = 'menu_' + (++__rt.seq);
                __rt.menuCommands[cid] = onClick;
                __sendBridge({
                  type: ${toJsJson(UserScriptBridgeProtocol.TYPE_MENU_REGISTER)},
                  scriptId: __sid,
                  commandId: cid,
                  caption: String(caption || '')
                });
                return cid;
              }

              function __impl_unregisterMenuCommand(commandId) {
                delete __rt.menuCommands[commandId];
                __sendBridge({
                  type: ${toJsJson(UserScriptBridgeProtocol.TYPE_MENU_UNREGISTER)},
                  scriptId: __sid,
                  commandId: String(commandId || '')
                });
              }

              function __impl_notification(detailsOrText, title, image, onclick) {
                const obj = (detailsOrText && typeof detailsOrText === 'object')
                  ? detailsOrText
                  : { text: String(detailsOrText == null ? '' : detailsOrText), title: title, image: image, onclick: onclick };
                __sendBridge({
                  type: ${toJsJson(UserScriptBridgeProtocol.TYPE_NOTIFY)},
                  scriptId: __sid,
                  title: obj.title != null ? String(obj.title) : __sname,
                  text: obj.text != null ? String(obj.text) : '',
                  image: obj.image != null ? String(obj.image) : null
                });
              }

              function __impl_xmlhttpRequest(details) {
                const req = details || {};
                const requestId = 'xhr_' + Date.now() + '_' + (++__rt.seq);
                const currentHref = String((typeof location !== 'undefined' && location && location.href) || __url);
                let resolvedUrl = String(req.url || '');
                try {
                  if (typeof URL === 'function' && currentHref) {
                    resolvedUrl = new URL(resolvedUrl, currentHref).href;
                  }
                } catch (_) {}

                const headers = Object.assign({}, req.headers || {});
                let bodyText = null;
                let bodyBase64 = null;
                if (req.data != null) {
                  if (typeof req.data === 'string') {
                    bodyText = req.data;
                  } else if (typeof URLSearchParams === 'function' && req.data instanceof URLSearchParams) {
                    bodyText = req.data.toString();
                    if (!headers['Content-Type'] && !headers['content-type']) {
                      headers['Content-Type'] = 'application/x-www-form-urlencoded;charset=UTF-8';
                    }
                  } else if (req.data instanceof ArrayBuffer) {
                    bodyBase64 = __bytesToB64(new Uint8Array(req.data));
                  } else if (ArrayBuffer.isView(req.data)) {
                    bodyBase64 = __bytesToB64(new Uint8Array(req.data.buffer, req.data.byteOffset, req.data.byteLength));
                  } else {
                    bodyText = String(req.data);
                  }
                }

                const responseType = req.responseType ? String(req.responseType).toLowerCase() : '';
                let aborted = false;

                __rt.xhrCallbacks[requestId] = function(msg) {
                  if (aborted) return;
                  const respText = msg.responseText != null ? String(msg.responseText) : '';
                  let parsedResponse = respText;
                  if (!msg.error && !msg.timedOut) {
                    if (responseType === 'json') {
                      parsedResponse = __tryParseJson(respText);
                      if (parsedResponse === undefined) parsedResponse = null;
                    } else if (responseType === 'arraybuffer') {
                      parsedResponse = __b64ToBytes(msg.responseBase64 || '').buffer;
                    } else if (responseType === 'blob') {
                      const bytes = __b64ToBytes(msg.responseBase64 || '');
                      parsedResponse = typeof Blob === 'function'
                        ? new Blob([bytes], { type: req.overrideMimeType || msg.contentType || 'application/octet-stream' })
                        : bytes;
                    } else if (responseType === 'document' && typeof DOMParser === 'function') {
                      try {
                        parsedResponse = new DOMParser().parseFromString(respText, req.overrideMimeType || 'text/html');
                      } catch (_) {
                        parsedResponse = null;
                      }
                    }
                  }
                  const respObj = {
                    readyState: 4,
                    status: Number(msg.status || 0),
                    statusText: String(msg.statusText || ''),
                    responseHeaders: String(msg.responseHeaders || ''),
                    responseText: respText,
                    response: parsedResponse,
                    finalUrl: String(msg.finalUrl || resolvedUrl),
                    context: req.context,
                    error: msg.error || null
                  };
                  if (typeof req.onreadystatechange === 'function') {
                    try { req.onreadystatechange(respObj); } catch (_) {}
                  }
                  if (msg.timedOut) {
                    if (typeof req.ontimeout === 'function') { try { req.ontimeout(respObj); } catch (_) {} }
                  } else if (msg.error) {
                    if (typeof req.onerror === 'function') { try { req.onerror(respObj); } catch (_) {} }
                  } else {
                    if (typeof req.onload === 'function') { try { req.onload(respObj); } catch (_) {} }
                  }
                  if (typeof req.onloadend === 'function') {
                    try { req.onloadend(respObj); } catch (_) {}
                  }
                };

                if (typeof req.onloadstart === 'function') {
                  try { req.onloadstart({ readyState: 1, context: req.context }); } catch (_) {}
                }

                const dispatched = __sendBridge({
                  type: ${toJsJson(UserScriptBridgeProtocol.TYPE_XHR_REQUEST)},
                  requestId: requestId,
                  scriptId: __sid,
                  pageUrl: currentHref,
                  method: String(req.method || 'GET').toUpperCase(),
                  url: resolvedUrl,
                  headers: headers,
                  data: bodyText,
                  dataBase64: bodyBase64,
                  timeout: typeof req.timeout === 'number' ? req.timeout : 30000,
                  responseType: responseType || null,
                  overrideMimeType: req.overrideMimeType || null,
                  anonymous: Boolean(req.anonymous)
                });

                if (!dispatched) {
                  const cb = __rt.xhrCallbacks[requestId];
                  delete __rt.xhrCallbacks[requestId];
                  if (typeof cb === 'function') {
                    cb({ status: 0, statusText: '', responseHeaders: '', responseText: '', finalUrl: resolvedUrl, error: 'Host bridge unavailable' });
                  }
                }

                return {
                  abort: function() {
                    if (aborted) return;
                    aborted = true;
                    delete __rt.xhrCallbacks[requestId];
                    __sendBridge({ type: ${toJsJson(UserScriptBridgeProtocol.TYPE_XHR_ABORT)}, requestId: requestId });
                    if (typeof req.onabort === 'function') {
                      try { req.onabort({ readyState: 4, status: 0, statusText: '', responseHeaders: '', responseText: '', finalUrl: resolvedUrl, context: req.context }); } catch (_) {}
                    }
                  }
                };
              }

              const __GM_obj = { info: __GM_info };
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_GET_VALUE)}]) {
                __GM_obj.getValue = function(k, d) { return Promise.resolve(__impl_getValue(k, d)); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_SET_VALUE)}]) {
                __GM_obj.setValue = function(k, v) { __impl_setValue(k, v); return Promise.resolve(); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_DELETE_VALUE)}]) {
                __GM_obj.deleteValue = function(k) { __impl_deleteValue(k); return Promise.resolve(); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_LIST_VALUES)}]) {
                __GM_obj.listValues = function() { return Promise.resolve(__impl_listValues()); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_ADD_VALUE_CHANGE_LISTENER)}]) {
                __GM_obj.addValueChangeListener = function(n, cb) { return Promise.resolve(__impl_addValueChangeListener(n, cb)); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_REMOVE_VALUE_CHANGE_LISTENER)}]) {
                __GM_obj.removeValueChangeListener = function(id) { __impl_removeValueChangeListener(id); return Promise.resolve(); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_ADD_STYLE)}]) {
                __GM_obj.addStyle = function(css) { return Promise.resolve(__impl_addStyle(css)); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_ADD_ELEMENT)}]) {
                __GM_obj.addElement = function(a, b, c) { return Promise.resolve(__impl_addElement(a, b, c)); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_GET_RESOURCE_TEXT)}]) {
                __GM_obj.getResourceText = function(name) { return Promise.resolve(__impl_getResourceText(name)); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_GET_RESOURCE_URL)}]) {
                __GM_obj.getResourceUrl = function(name) { return Promise.resolve(__impl_getResourceURL(name)); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_LOG)}]) {
                __GM_obj.log = function() { __impl_log.apply(null, arguments); return Promise.resolve(); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_SET_CLIPBOARD)}]) {
                __GM_obj.setClipboard = function(d, info) { __impl_setClipboard(d, info); return Promise.resolve(); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_OPEN_IN_TAB)}]) {
                __GM_obj.openInTab = function(url, opt) { return Promise.resolve(__impl_openInTab(url, opt)); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_REGISTER_MENU_COMMAND)}]) {
                __GM_obj.registerMenuCommand = function(cap, cb) { return Promise.resolve(__impl_registerMenuCommand(cap, cb)); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_UNREGISTER_MENU_COMMAND)}]) {
                __GM_obj.unregisterMenuCommand = function(id) { __impl_unregisterMenuCommand(id); return Promise.resolve(); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_NOTIFICATION)}]) {
                __GM_obj.notification = function(d, t, img, oc) { __impl_notification(d, t, img, oc); return Promise.resolve(); };
              }
              if (__grants[${toJsJson(UserScriptGrant.GM_DOT_XMLHTTP_REQUEST)}]) {
                __GM_obj.xmlHttpRequest = function(details) {
                  let handle = null;
                  const p = new Promise(function(resolve, reject) {
                    const wrapped = Object.assign({}, details, {
                      onload: function(r) { if (details && details.onload) details.onload(r); resolve(r); },
                      onerror: function(r) { if (details && details.onerror) details.onerror(r); reject(r); },
                      ontimeout: function(r) { if (details && details.ontimeout) details.ontimeout(r); reject(r); },
                      onabort: function(r) { if (details && details.onabort) details.onabort(r); reject(r); }
                    });
                    handle = __impl_xmlhttpRequest(wrapped);
                  });
                  p.abort = function() { if (handle) handle.abort(); };
                  return p;
                };
              }
            """.trimIndent()
        )

        // 4. Execution runner + user code closure
        val paramNames = listOf(
            "unsafeWindow",
            "GM_info",
            "GM",
            "GM_getValue",
            "GM_setValue",
            "GM_deleteValue",
            "GM_listValues",
            "GM_addValueChangeListener",
            "GM_removeValueChangeListener",
            "GM_addStyle",
            "GM_addElement",
            "GM_xmlhttpRequest",
            "GM_getResourceText",
            "GM_getResourceURL",
            "GM_log",
            "GM_openInTab",
            "GM_setClipboard",
            "GM_registerMenuCommand",
            "GM_unregisterMenuCommand",
            "GM_notification"
        )

        val argExprs = listOf(
            "__root",
            "__GM_info",
            "__GM_obj",
            grantOrUndef(UserScriptGrant.GM_GET_VALUE, "__impl_getValue"),
            grantOrUndef(UserScriptGrant.GM_SET_VALUE, "__impl_setValue"),
            grantOrUndef(UserScriptGrant.GM_DELETE_VALUE, "__impl_deleteValue"),
            grantOrUndef(UserScriptGrant.GM_LIST_VALUES, "__impl_listValues"),
            grantOrUndef(UserScriptGrant.GM_ADD_VALUE_CHANGE_LISTENER, "__impl_addValueChangeListener"),
            grantOrUndef(UserScriptGrant.GM_REMOVE_VALUE_CHANGE_LISTENER, "__impl_removeValueChangeListener"),
            grantOrUndef(UserScriptGrant.GM_ADD_STYLE, "__impl_addStyle"),
            grantOrUndef(UserScriptGrant.GM_ADD_ELEMENT, "__impl_addElement"),
            grantOrUndef(UserScriptGrant.GM_XMLHTTP_REQUEST, "__impl_xmlhttpRequest"),
            grantOrUndef(UserScriptGrant.GM_GET_RESOURCE_TEXT, "__impl_getResourceText"),
            grantOrUndef(UserScriptGrant.GM_GET_RESOURCE_URL, "__impl_getResourceURL"),
            grantOrUndef(UserScriptGrant.GM_LOG, "__impl_log"),
            grantOrUndef(UserScriptGrant.GM_OPEN_IN_TAB, "__impl_openInTab"),
            grantOrUndef(UserScriptGrant.GM_SET_CLIPBOARD, "__impl_setClipboard"),
            grantOrUndef(UserScriptGrant.GM_REGISTER_MENU_COMMAND, "__impl_registerMenuCommand"),
            grantOrUndef(UserScriptGrant.GM_UNREGISTER_MENU_COMMAND, "__impl_unregisterMenuCommand"),
            grantOrUndef(UserScriptGrant.GM_NOTIFICATION, "__impl_notification")
        )

        sb.appendLine("  function __invokeUserScript() {")
        sb.appendLine("    return (function(${paramNames.joinToString(", ")}) {")
        sb.appendLine(combinedUserCode)
        sb.appendLine("    }).call(__root, ${argExprs.joinToString(", ")});")
        sb.appendLine("  }")

        if (isImmediate) {
            sb.appendLine("  return __invokeUserScript();")
            sb.appendLine("})();")
        } else {
            // NEW_DOCUMENT: report lifecycle outcome + schedule per @run-at
            sb.appendLine(
                """
                  const __dedupKey = __sid + ':' + $updatedAtJson + ':' + __url;
                  let __ran = false;
                  const __runOnce = function() {
                    if (__ran) return;
                    __ran = true;
                    if (__rt.executedDocs[__dedupKey]) return;
                    __rt.executedDocs[__dedupKey] = true;
                    const __t0 = Date.now();
                    const __report = function(ok, output) {
                      const __payloadObj = {
                        type: ${toJsJson(UserScriptBridgeProtocol.TYPE_REPORT)},
                        scriptId: __sid,
                        scriptName: __sname,
                        url: __url,
                        runAt: __runAt,
                        readyState: String((typeof document !== 'undefined' && document && document.readyState) || ''),
                        ok: ok,
                        output: output,
                        durationMs: Math.max(0, Date.now() - __t0)
                      };
                      const __sent = __sendBridge(__payloadObj);
                      ${buildLegacyReportFallback(options.legacyReportBindingName)}
                    };
                    try {
                      const __ret = __invokeUserScript();
                      __report(true, __ret === undefined ? 'undefined' : String(__ret));
                    } catch (__err) {
                      const __msg = (__err && (__err.stack || __err.message))
                        ? String(__err.stack || __err.message)
                        : String(__err);
                      __report(false, __msg);
                    }
                  };
                """.trimIndent()
            )
            sb.appendLine(buildRunAtScheduler(runAt))
            sb.appendLine("})();")
        }

        return sb.toString()
    }

    private fun buildRunAtScheduler(runAt: UserScriptRunAt): String {
        return when (runAt) {
            UserScriptRunAt.DOCUMENT_START -> {
                "  __runOnce();"
            }
            UserScriptRunAt.DOCUMENT_BODY -> {
                """
                  if (typeof document !== 'undefined' && document && document.body) {
                    __runOnce();
                  } else if (typeof document !== 'undefined' && document) {
                    let __obs = null;
                    const __checkBody = function() {
                      if (document.body) {
                        if (__obs) { try { __obs.disconnect(); } catch (_) {} __obs = null; }
                        __runOnce();
                      }
                    };
                    if (typeof MutationObserver === 'function') {
                      __obs = new MutationObserver(__checkBody);
                      try {
                        __obs.observe(document.documentElement || document, { childList: true, subtree: true });
                      } catch (_) {}
                    }
                    document.addEventListener('DOMContentLoaded', function() {
                      if (__obs) { try { __obs.disconnect(); } catch (_) {} __obs = null; }
                      __runOnce();
                    }, { once: true });
                  } else {
                    __runOnce();
                  }
                """.trimIndent()
            }
            UserScriptRunAt.DOCUMENT_END -> {
                """
                  if (typeof document === 'undefined' || !document || document.readyState === 'interactive' || document.readyState === 'complete') {
                    __runOnce();
                  } else {
                    document.addEventListener('DOMContentLoaded', __runOnce, { once: true });
                    if (typeof window !== 'undefined' && window.addEventListener) {
                      window.addEventListener('load', __runOnce, { once: true });
                    }
                  }
                """.trimIndent()
            }
            UserScriptRunAt.DOCUMENT_IDLE -> {
                """
                  const __scheduleIdle = function() { setTimeout(__runOnce, 0); };
                  if (typeof document === 'undefined' || !document || document.readyState === 'complete') {
                    __scheduleIdle();
                  } else if (document.readyState === 'interactive') {
                    __scheduleIdle();
                  } else {
                    document.addEventListener('DOMContentLoaded', __scheduleIdle, { once: true });
                    if (typeof window !== 'undefined' && window.addEventListener) {
                      window.addEventListener('load', __scheduleIdle, { once: true });
                    }
                  }
                """.trimIndent()
            }
            UserScriptRunAt.CONTEXT_MENU -> {
                "  // context-menu scripts are only triggered manually"
            }
        }
    }

    private fun buildCombinedCode(assets: ResolvedScriptAssets, userBody: String): String {
        if (assets.requires.isEmpty()) {
            return userBody
        }
        val sb = StringBuilder()
        for (req in assets.requires) {
            sb.appendLine("// @require ${req.url}")
            sb.appendLine(req.code)
            sb.appendLine(";")
        }
        sb.appendLine("// --- UserScript body ---")
        sb.append(userBody)
        return sb.toString()
    }

    private fun buildGmInfoObject(
        document: UserScriptDocument,
        options: CompileOptions
    ): Map<String, Any?> {
        val meta = document.parsed.metadata
        return linkedMapOf(
            "script" to linkedMapOf(
                "name" to document.displayName,
                "namespace" to (meta.namespace ?: ""),
                "version" to (meta.version ?: ""),
                "description" to (meta.description ?: ""),
                "author" to (meta.author ?: ""),
                "homepage" to (meta.homepage ?: ""),
                "icon" to (meta.icon ?: ""),
                "matches" to meta.matches,
                "includes" to meta.includes,
                "excludes" to meta.excludes,
                "excludeMatches" to meta.excludeMatches,
                "grant" to document.parsed.effectiveGrants.toList(),
                "resources" to meta.resources.map { mapOf("name" to it.name, "url" to it.url) },
                "run-at" to document.effectiveRunAt.wireValue,
                "noframes" to meta.noFrames,
                "unwrap" to meta.unwrap
            ),
            "scriptMetaStr" to (document.parsed.rawMetadataBlock ?: ""),
            "scriptHandler" to options.scriptHandlerName,
            "version" to options.scriptHandlerVersion,
            "scriptWillUpdate" to false
        )
    }

    private fun toGuardRegexMap(spec: JsRegexSpec): Map<String, String> {
        val source = if (spec.fullMatchOnly && !spec.source.startsWith("^")) {
            "^(?:${spec.source})$"
        } else {
            spec.source
        }
        return mapOf("s" to source, "f" to spec.flags)
    }

    private fun grantOrUndef(grantName: String, implExpr: String): String {
        return "__grants[${toJsJson(grantName)}] ? $implExpr : undefined"
    }

    private fun buildLegacyReportFallback(legacyReportBindingName: String?): String {
        val clean = legacyReportBindingName?.trim().orEmpty()
        if (clean.isEmpty()) return ""
        return if (JS_IDENTIFIER_REGEX.matches(clean)) {
            "if (!__sent && typeof window !== 'undefined' && typeof window.$clean === 'function') { try { window.$clean(JSON.stringify(__payloadObj)); } catch (_) {} }"
        } else {
            val quoted = toJsJson(clean)
            "if (!__sent && typeof __root[$quoted] === 'function') { try { __root[$quoted](JSON.stringify(__payloadObj)); } catch (_) {} }"
        }
    }

    private fun toJsJson(value: Any?): String {
        return gson.toJson(value)
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
    }

    private val JS_IDENTIFIER_REGEX = Regex("""^[A-Za-z_$][A-Za-z0-9_$]*$""")
}
