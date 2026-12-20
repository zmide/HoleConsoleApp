package com.tzmax.userscript.model

/**
 * Standard UserScript `@run-at` execution timings compatible with
 * Tampermonkey, Violentmonkey, and Greasemonkey.
 */
enum class UserScriptRunAt(val wireValue: String) {
    DOCUMENT_START("document-start"),
    DOCUMENT_BODY("document-body"),
    DOCUMENT_END("document-end"),
    DOCUMENT_IDLE("document-idle"),
    CONTEXT_MENU("context-menu");

    /**
     * Whether this timing must be installed before page scripts execute
     * (e.g., via CDP `Page.addScriptToEvaluateOnNewDocument`).
     */
    val requiresNewDocumentRegistration: Boolean
        get() = this == DOCUMENT_START || this == DOCUMENT_BODY || this == DOCUMENT_END

    companion object {
        fun parse(raw: String?): UserScriptRunAt? {
            val normalized = raw?.trim()?.lowercase()?.replace('_', '-') ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

/**
 * `@resource <name> <url>` declaration in a UserScript metadata block.
 */
data class UserScriptResource(
    val name: String,
    val url: String
)

/**
 * Known `@grant` permissions and implicit-grant scanner matching Tampermonkey conventions.
 */
object UserScriptGrant {
    const val NONE = "none"
    const val UNSAFE_WINDOW = "unsafeWindow"

    // Legacy GM_* synchronous / callback APIs
    const val GM_INFO = "GM_info"
    const val GM_GET_VALUE = "GM_getValue"
    const val GM_SET_VALUE = "GM_setValue"
    const val GM_DELETE_VALUE = "GM_deleteValue"
    const val GM_LIST_VALUES = "GM_listValues"
    const val GM_ADD_VALUE_CHANGE_LISTENER = "GM_addValueChangeListener"
    const val GM_REMOVE_VALUE_CHANGE_LISTENER = "GM_removeValueChangeListener"
    const val GM_ADD_STYLE = "GM_addStyle"
    const val GM_ADD_ELEMENT = "GM_addElement"
    const val GM_XMLHTTP_REQUEST = "GM_xmlhttpRequest"
    const val GM_GET_RESOURCE_TEXT = "GM_getResourceText"
    const val GM_GET_RESOURCE_URL = "GM_getResourceURL"
    const val GM_LOG = "GM_log"
    const val GM_OPEN_IN_TAB = "GM_openInTab"
    const val GM_SET_CLIPBOARD = "GM_setClipboard"
    const val GM_REGISTER_MENU_COMMAND = "GM_registerMenuCommand"
    const val GM_UNREGISTER_MENU_COMMAND = "GM_unregisterMenuCommand"
    const val GM_NOTIFICATION = "GM_notification"
    const val GM_DOWNLOAD = "GM_download"

    // Modern GM.* Promise APIs
    const val GM_DOT_INFO = "GM.info"
    const val GM_DOT_GET_VALUE = "GM.getValue"
    const val GM_DOT_SET_VALUE = "GM.setValue"
    const val GM_DOT_DELETE_VALUE = "GM.deleteValue"
    const val GM_DOT_LIST_VALUES = "GM.listValues"
    const val GM_DOT_ADD_VALUE_CHANGE_LISTENER = "GM.addValueChangeListener"
    const val GM_DOT_REMOVE_VALUE_CHANGE_LISTENER = "GM.removeValueChangeListener"
    const val GM_DOT_ADD_STYLE = "GM.addStyle"
    const val GM_DOT_ADD_ELEMENT = "GM.addElement"
    const val GM_DOT_XMLHTTP_REQUEST = "GM.xmlHttpRequest"
    const val GM_DOT_GET_RESOURCE_TEXT = "GM.getResourceText"
    const val GM_DOT_GET_RESOURCE_URL = "GM.getResourceUrl"
    const val GM_DOT_LOG = "GM.log"
    const val GM_DOT_OPEN_IN_TAB = "GM.openInTab"
    const val GM_DOT_SET_CLIPBOARD = "GM.setClipboard"
    const val GM_DOT_REGISTER_MENU_COMMAND = "GM.registerMenuCommand"
    const val GM_DOT_UNREGISTER_MENU_COMMAND = "GM.unregisterMenuCommand"
    const val GM_DOT_NOTIFICATION = "GM.notification"
    const val GM_DOT_DOWNLOAD = "GM.download"

    const val WINDOW_CLOSE = "window.close"
    const val WINDOW_FOCUS = "window.focus"
    const val WINDOW_ONURLCHANGE = "window.onurlchange"

    val ALL_KNOWN_GRANTS: Set<String> = linkedSetOf(
        NONE,
        UNSAFE_WINDOW,
        GM_INFO,
        GM_GET_VALUE,
        GM_SET_VALUE,
        GM_DELETE_VALUE,
        GM_LIST_VALUES,
        GM_ADD_VALUE_CHANGE_LISTENER,
        GM_REMOVE_VALUE_CHANGE_LISTENER,
        GM_ADD_STYLE,
        GM_ADD_ELEMENT,
        GM_XMLHTTP_REQUEST,
        GM_GET_RESOURCE_TEXT,
        GM_GET_RESOURCE_URL,
        GM_LOG,
        GM_OPEN_IN_TAB,
        GM_SET_CLIPBOARD,
        GM_REGISTER_MENU_COMMAND,
        GM_UNREGISTER_MENU_COMMAND,
        GM_NOTIFICATION,
        GM_DOWNLOAD,
        GM_DOT_INFO,
        GM_DOT_GET_VALUE,
        GM_DOT_SET_VALUE,
        GM_DOT_DELETE_VALUE,
        GM_DOT_LIST_VALUES,
        GM_DOT_ADD_VALUE_CHANGE_LISTENER,
        GM_DOT_REMOVE_VALUE_CHANGE_LISTENER,
        GM_DOT_ADD_STYLE,
        GM_DOT_ADD_ELEMENT,
        GM_DOT_XMLHTTP_REQUEST,
        GM_DOT_GET_RESOURCE_TEXT,
        GM_DOT_GET_RESOURCE_URL,
        GM_DOT_LOG,
        GM_DOT_OPEN_IN_TAB,
        GM_DOT_SET_CLIPBOARD,
        GM_DOT_REGISTER_MENU_COMMAND,
        GM_DOT_UNREGISTER_MENU_COMMAND,
        GM_DOT_NOTIFICATION,
        GM_DOT_DOWNLOAD,
        WINDOW_CLOSE,
        WINDOW_FOCUS,
        WINDOW_ONURLCHANGE
    )

    val HOST_BRIDGE_GRANTS: Set<String> = setOf(
        GM_GET_VALUE,
        GM_SET_VALUE,
        GM_DELETE_VALUE,
        GM_LIST_VALUES,
        GM_ADD_VALUE_CHANGE_LISTENER,
        GM_XMLHTTP_REQUEST,
        GM_OPEN_IN_TAB,
        GM_SET_CLIPBOARD,
        GM_REGISTER_MENU_COMMAND,
        GM_UNREGISTER_MENU_COMMAND,
        GM_NOTIFICATION,
        GM_DOWNLOAD,
        GM_DOT_GET_VALUE,
        GM_DOT_SET_VALUE,
        GM_DOT_DELETE_VALUE,
        GM_DOT_LIST_VALUES,
        GM_DOT_ADD_VALUE_CHANGE_LISTENER,
        GM_DOT_XMLHTTP_REQUEST,
        GM_DOT_OPEN_IN_TAB,
        GM_DOT_SET_CLIPBOARD,
        GM_DOT_REGISTER_MENU_COMMAND,
        GM_DOT_UNREGISTER_MENU_COMMAND,
        GM_DOT_NOTIFICATION,
        GM_DOT_DOWNLOAD
    )

    val STORAGE_GRANTS: Set<String> = setOf(
        GM_GET_VALUE,
        GM_SET_VALUE,
        GM_DELETE_VALUE,
        GM_LIST_VALUES,
        GM_ADD_VALUE_CHANGE_LISTENER,
        GM_REMOVE_VALUE_CHANGE_LISTENER,
        GM_DOT_GET_VALUE,
        GM_DOT_SET_VALUE,
        GM_DOT_DELETE_VALUE,
        GM_DOT_LIST_VALUES,
        GM_DOT_ADD_VALUE_CHANGE_LISTENER,
        GM_DOT_REMOVE_VALUE_CHANGE_LISTENER
    )

    private val IMPLICIT_SCAN_CANDIDATES: List<String> = ALL_KNOWN_GRANTS
        .filter { it != NONE && !it.startsWith("window.") }

    /**
     * Scans script code for implicit `GM_*` / `GM.*` / `unsafeWindow` usage when no `@grant`
     * directive is explicitly declared (matching Tampermonkey legacy auto-grant behavior).
     */
    fun detectImplicitGrants(scriptBody: String): Set<String> {
        if (scriptBody.isBlank()) return emptySet()
        val found = LinkedHashSet<String>()
        for (grant in IMPLICIT_SCAN_CANDIDATES) {
            val escaped = Regex.escape(grant)
            val pattern = Regex("""(?<![A-Za-z0-9_$])$escaped(?![A-Za-z0-9_$])""")
            if (pattern.containsMatchIn(scriptBody)) {
                found.add(grant)
            }
        }
        return found
    }

    fun requiresHostBridge(grants: Set<String>): Boolean {
        return grants.any { it in HOST_BRIDGE_GRANTS }
    }

    fun usesStorage(grants: Set<String>): Boolean {
        return grants.any { it in STORAGE_GRANTS }
    }
}

/**
 * Parsed `// ==UserScript== ... // ==/UserScript==` metadata block.
 */
data class UserScriptMetadata(
    val name: String = "",
    val localizedNames: Map<String, String> = emptyMap(),
    val namespace: String? = null,
    val version: String? = null,
    val description: String? = null,
    val localizedDescriptions: Map<String, String> = emptyMap(),
    val author: String? = null,
    val homepage: String? = null,
    val icon: String? = null,
    val matches: List<String> = emptyList(),
    val includes: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val excludeMatches: List<String> = emptyList(),
    val runAt: UserScriptRunAt? = null,
    val grants: List<String> = emptyList(),
    val requires: List<String> = emptyList(),
    val resources: List<UserScriptResource> = emptyList(),
    val connects: List<String> = emptyList(),
    val noFrames: Boolean = false,
    val unwrap: Boolean = false,
    val updateUrl: String? = null,
    val downloadUrl: String? = null,
    val supportUrl: String? = null,
    val tags: List<String> = emptyList(),
    val rawHeaders: List<Pair<String, String>> = emptyList()
) {
    val hasAnyUrlRules: Boolean
        get() = matches.isNotEmpty() || includes.isNotEmpty()

    /**
     * Resolves localized `@name:<locale>` with fallback to language prefix and default `@name`.
     */
    fun resolveName(localeTag: String? = null): String {
        val localized = resolveLocalized(localizedNames, localeTag)
        return localized ?: name
    }

    /**
     * Resolves localized `@description:<locale>` with fallback to language prefix and default `@description`.
     */
    fun resolveDescription(localeTag: String? = null): String? {
        val localized = resolveLocalized(localizedDescriptions, localeTag)
        return localized ?: description
    }

    private fun resolveLocalized(map: Map<String, String>, localeTag: String?): String? {
        if (map.isEmpty() || localeTag.isNullOrBlank()) return null
        val normalized = localeTag.trim().replace('_', '-').lowercase()
        map.entries.firstOrNull { it.key.lowercase() == normalized }?.let { return it.value }
        val lang = normalized.substringBefore('-')
        map.entries.firstOrNull { it.key.lowercase() == lang }?.let { return it.value }
        map.entries.firstOrNull { it.key.lowercase().startsWith("$lang-") }?.let { return it.value }
        return null
    }
}

/**
 * Full result of parsing a raw script string (either a UserScript or a plain JS snippet).
 */
data class ParsedUserScript(
    val hasMetadataBlock: Boolean,
    val metadata: UserScriptMetadata,
    val rawSource: String,
    val body: String,
    val rawMetadataBlock: String?,
    val effectiveGrants: Set<String>
) {
    val isGrantNone: Boolean
        get() = effectiveGrants.isEmpty() ||
            (effectiveGrants.size == 1 && effectiveGrants.first() == UserScriptGrant.NONE)

    val requiresHostBridge: Boolean
        get() = UserScriptGrant.requiresHostBridge(effectiveGrants)

    val usesStorage: Boolean
        get() = UserScriptGrant.usesStorage(effectiveGrants)

    val usesAssets: Boolean
        get() = metadata.requires.isNotEmpty() || metadata.resources.isNotEmpty()
}

/**
 * Host-independent script descriptor used for matching, asset resolution, and runtime compilation.
 */
data class UserScriptDocument(
    val id: String,
    val parsed: ParsedUserScript,
    val displayName: String = parsed.metadata.name.ifBlank { id },
    val runAtOverride: UserScriptRunAt? = null,
    val extraIncludes: List<String> = emptyList(),
    val extraExcludes: List<String> = emptyList(),
    val updatedAt: Long = 0L,
    val enabled: Boolean = true
) {
    val effectiveRunAt: UserScriptRunAt
        get() = runAtOverride ?: parsed.metadata.runAt ?: UserScriptRunAt.DOCUMENT_IDLE

    val isUserScript: Boolean
        get() = parsed.hasMetadataBlock || parsed.effectiveGrants.any { it != UserScriptGrant.NONE }
}

/**
 * Pre-fetched `@require` script source code ready to inline inside the script sandbox.
 */
data class ResolvedRequire(
    val url: String,
    val code: String
)

/**
 * Pre-fetched `@resource` asset ready for `GM_getResourceText` / `GM_getResourceURL`.
 */
data class ResolvedResource(
    val name: String,
    val url: String,
    val text: String? = null,
    val dataUrl: String? = null,
    val mimeType: String? = null
)

/**
 * Pre-resolved external assets and storage snapshot hydrated into a compiled UserScript bundle.
 */
data class ResolvedScriptAssets(
    val requires: List<ResolvedRequire> = emptyList(),
    val resources: Map<String, ResolvedResource> = emptyMap(),
    val storageSnapshot: Map<String, String> = emptyMap(),
    val revisionHash: String = "0"
)
