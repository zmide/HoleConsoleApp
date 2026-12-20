package com.tzmax.userscript.parser

import com.tzmax.userscript.model.ParsedUserScript
import com.tzmax.userscript.model.UserScriptGrant
import com.tzmax.userscript.model.UserScriptMetadata
import com.tzmax.userscript.model.UserScriptResource
import com.tzmax.userscript.model.UserScriptRunAt

/**
 * Parser and serializer for standard `// ==UserScript== ... // ==/UserScript==` blocks
 * compatible with Tampermonkey, Violentmonkey, and Greasemonkey.
 */
object UserScriptParser {

    private val META_START_REGEX = Regex("""^\s*//\s*==UserScript==\s*$""")
    private val META_END_REGEX = Regex("""^\s*//\s*==/UserScript==\s*$""")
    private val META_ENTRY_REGEX = Regex("""^\s*//\s*@([A-Za-z0-9_:-]+)(?:\s+(.*))?$""")
    private val WHITESPACE_SPLIT_REGEX = Regex("""\s+""")

    /**
     * Fast check for whether [source] contains a valid `==UserScript==` ... `==/UserScript==` header.
     */
    fun hasMetadataBlock(source: String): Boolean {
        val normalized = stripBom(source).replace("\r\n", "\n").replace('\r', '\n')
        var startFound = false
        for (line in normalized.lineSequence()) {
            if (!startFound) {
                if (META_START_REGEX.matches(line)) {
                    startFound = true
                }
            } else {
                if (META_END_REGEX.matches(line)) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Parses a raw script string into [ParsedUserScript].
     * Plain JavaScript snippets without a metadata block are parsed gracefully with
     * `hasMetadataBlock = false` and intact `body`.
     */
    fun parse(rawSource: String): ParsedUserScript {
        val cleanSource = stripBom(rawSource)
        val normalized = cleanSource.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')

        var startLine = -1
        var endLine = -1
        for (i in lines.indices) {
            if (startLine < 0) {
                if (META_START_REGEX.matches(lines[i])) {
                    startLine = i
                }
            } else {
                if (META_END_REGEX.matches(lines[i])) {
                    endLine = i
                    break
                }
            }
        }

        if (startLine < 0 || endLine < 0) {
            val implicitGrants = UserScriptGrant.detectImplicitGrants(cleanSource)
            return ParsedUserScript(
                hasMetadataBlock = false,
                metadata = UserScriptMetadata(),
                rawSource = cleanSource,
                body = cleanSource,
                rawMetadataBlock = null,
                effectiveGrants = implicitGrants
            )
        }

        val headerLines = lines.subList(startLine, endLine + 1)
        val rawMetadataBlock = headerLines.joinToString("\n")

        var name = ""
        val localizedNames = LinkedHashMap<String, String>()
        var namespace: String? = null
        var version: String? = null
        var description: String? = null
        val localizedDescriptions = LinkedHashMap<String, String>()
        var author: String? = null
        var homepage: String? = null
        var icon: String? = null
        val matches = mutableListOf<String>()
        val includes = mutableListOf<String>()
        val excludes = mutableListOf<String>()
        val excludeMatches = mutableListOf<String>()
        var runAt: UserScriptRunAt? = null
        val grants = mutableListOf<String>()
        val requires = mutableListOf<String>()
        val resources = mutableListOf<UserScriptResource>()
        val connects = mutableListOf<String>()
        var noFrames = false
        var unwrap = false
        var updateUrl: String? = null
        var downloadUrl: String? = null
        var supportUrl: String? = null
        val tags = mutableListOf<String>()
        val rawHeaders = mutableListOf<Pair<String, String>>()

        for (i in (startLine + 1) until endLine) {
            val match = META_ENTRY_REGEX.matchEntire(lines[i]) ?: continue
            val rawKey = match.groupValues[1].trim()
            val value = match.groupValues.getOrNull(2)?.trim().orEmpty()
            rawHeaders.add(rawKey to value)

            val lowerKey = rawKey.lowercase()
            when {
                lowerKey == "name" -> {
                    if (value.isNotEmpty() && name.isEmpty()) name = value
                }
                lowerKey.startsWith("name:") -> {
                    val locale = rawKey.substringAfter(':').trim()
                    if (locale.isNotEmpty() && value.isNotEmpty()) {
                        localizedNames[locale] = value
                    }
                }
                lowerKey == "namespace" -> {
                    if (value.isNotEmpty() && namespace == null) namespace = value
                }
                lowerKey == "version" -> {
                    if (value.isNotEmpty() && version == null) version = value
                }
                lowerKey == "description" -> {
                    if (value.isNotEmpty() && description == null) description = value
                }
                lowerKey.startsWith("description:") -> {
                    val locale = rawKey.substringAfter(':').trim()
                    if (locale.isNotEmpty() && value.isNotEmpty()) {
                        localizedDescriptions[locale] = value
                    }
                }
                lowerKey == "author" -> {
                    if (value.isNotEmpty() && author == null) author = value
                }
                lowerKey == "homepage" || lowerKey == "homepageurl" ||
                    lowerKey == "website" || lowerKey == "source" -> {
                    if (value.isNotEmpty() && homepage == null) homepage = value
                }
                lowerKey == "icon" || lowerKey == "iconurl" ||
                    lowerKey == "defaulticon" || lowerKey == "icon64" || lowerKey == "icon64url" -> {
                    if (value.isNotEmpty() && icon == null) icon = value
                }
                lowerKey == "match" -> {
                    if (value.isNotEmpty()) matches.add(value)
                }
                lowerKey == "include" -> {
                    if (value.isNotEmpty()) includes.add(value)
                }
                lowerKey == "exclude" -> {
                    if (value.isNotEmpty()) excludes.add(value)
                }
                lowerKey == "exclude-match" -> {
                    if (value.isNotEmpty()) excludeMatches.add(value)
                }
                lowerKey == "run-at" -> {
                    UserScriptRunAt.parse(value)?.let { runAt = it }
                }
                lowerKey == "grant" -> {
                    if (value.isNotEmpty()) grants.add(value)
                }
                lowerKey == "require" -> {
                    if (value.isNotEmpty()) requires.add(value)
                }
                lowerKey == "resource" -> {
                    val parts = value.split(WHITESPACE_SPLIT_REGEX, limit = 2)
                    if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                        resources.add(UserScriptResource(name = parts[0].trim(), url = parts[1].trim()))
                    }
                }
                lowerKey == "connect" -> {
                    if (value.isNotEmpty()) connects.add(value)
                }
                lowerKey == "noframes" -> {
                    noFrames = true
                }
                lowerKey == "unwrap" -> {
                    unwrap = true
                }
                lowerKey == "updateurl" -> {
                    if (value.isNotEmpty() && updateUrl == null) updateUrl = value
                }
                lowerKey == "downloadurl" -> {
                    if (value.isNotEmpty() && downloadUrl == null) downloadUrl = value
                }
                lowerKey == "supporturl" -> {
                    if (value.isNotEmpty() && supportUrl == null) supportUrl = value
                }
                lowerKey == "tag" -> {
                    if (value.isNotEmpty()) tags.add(value)
                }
            }
        }

        val bodyBuilder = StringBuilder()
        for (i in 0 until startLine) {
            if (lines[i].isNotBlank()) {
                bodyBuilder.append(lines[i]).append('\n')
            }
        }
        if (endLine + 1 < lines.size) {
            for (i in (endLine + 1) until lines.size) {
                bodyBuilder.append(lines[i])
                if (i < lines.lastIndex) bodyBuilder.append('\n')
            }
        }
        val body = bodyBuilder.toString().trimStart('\n')

        val effectiveGrants = resolveEffectiveGrants(grants, body)

        val metadata = UserScriptMetadata(
            name = name,
            localizedNames = localizedNames,
            namespace = namespace,
            version = version,
            description = description,
            localizedDescriptions = localizedDescriptions,
            author = author,
            homepage = homepage,
            icon = icon,
            matches = matches,
            includes = includes,
            excludes = excludes,
            excludeMatches = excludeMatches,
            runAt = runAt,
            grants = grants,
            requires = requires,
            resources = resources,
            connects = connects,
            noFrames = noFrames,
            unwrap = unwrap,
            updateUrl = updateUrl,
            downloadUrl = downloadUrl,
            supportUrl = supportUrl,
            tags = tags,
            rawHeaders = rawHeaders
        )

        return ParsedUserScript(
            hasMetadataBlock = true,
            metadata = metadata,
            rawSource = cleanSource,
            body = body,
            rawMetadataBlock = rawMetadataBlock,
            effectiveGrants = effectiveGrants
        )
    }

    /**
     * Generates a clean `// ==UserScript==` header block from [metadata].
     */
    fun formatMetadataBlock(metadata: UserScriptMetadata): String {
        val sb = StringBuilder()
        sb.appendLine("// ==UserScript==")
        if (metadata.name.isNotBlank()) sb.appendLine("// @name         ${metadata.name}")
        metadata.localizedNames.forEach { (k, v) -> sb.appendLine("// @name:$k      $v") }
        metadata.namespace?.takeIf { it.isNotBlank() }?.let { sb.appendLine("// @namespace    $it") }
        metadata.version?.takeIf { it.isNotBlank() }?.let { sb.appendLine("// @version      $it") }
        metadata.description?.takeIf { it.isNotBlank() }?.let { sb.appendLine("// @description  $it") }
        metadata.author?.takeIf { it.isNotBlank() }?.let { sb.appendLine("// @author       $it") }
        metadata.homepage?.takeIf { it.isNotBlank() }?.let { sb.appendLine("// @homepageURL  $it") }
        metadata.icon?.takeIf { it.isNotBlank() }?.let { sb.appendLine("// @icon         $it") }
        metadata.matches.forEach { sb.appendLine("// @match        $it") }
        metadata.includes.forEach { sb.appendLine("// @include      $it") }
        metadata.excludeMatches.forEach { sb.appendLine("// @exclude-match $it") }
        metadata.excludes.forEach { sb.appendLine("// @exclude      $it") }
        metadata.runAt?.let { sb.appendLine("// @run-at       ${it.wireValue}") }
        metadata.requires.forEach { sb.appendLine("// @require      $it") }
        metadata.resources.forEach { sb.appendLine("// @resource     ${it.name} ${it.url}") }
        metadata.connects.forEach { sb.appendLine("// @connect      $it") }
        if (metadata.grants.isEmpty()) {
            sb.appendLine("// @grant        none")
        } else {
            metadata.grants.forEach { sb.appendLine("// @grant        $it") }
        }
        if (metadata.noFrames) sb.appendLine("// @noframes")
        if (metadata.unwrap) sb.appendLine("// @unwrap")
        sb.append("// ==/UserScript==")
        return sb.toString()
    }

    private fun resolveEffectiveGrants(declaredGrants: List<String>, body: String): Set<String> {
        if (declaredGrants.isNotEmpty()) {
            val nonNone = declaredGrants.filterNot { it.equals(UserScriptGrant.NONE, ignoreCase = true) }
            if (nonNone.isEmpty()) {
                return setOf(UserScriptGrant.NONE)
            }
            return LinkedHashSet(nonNone)
        }
        val detected = UserScriptGrant.detectImplicitGrants(body)
        return if (detected.isEmpty()) setOf(UserScriptGrant.NONE) else detected
    }

    private fun stripBom(source: String): String {
        return if (source.startsWith('\uFEFF')) source.substring(1) else source
    }
}
