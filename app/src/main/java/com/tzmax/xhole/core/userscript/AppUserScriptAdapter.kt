package com.tzmax.xhole.core.userscript

import com.tzmax.userscript.matcher.MatchPatternConverter
import com.tzmax.userscript.matcher.ScriptMatchDetail
import com.tzmax.userscript.matcher.UserScriptUrlMatcher
import com.tzmax.userscript.model.ParsedUserScript
import com.tzmax.userscript.model.UserScriptDocument
import com.tzmax.userscript.model.UserScriptRunAt
import com.tzmax.userscript.parser.UserScriptParser
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.db.ScriptRunAt
import java.util.Locale
import java.util.UUID

/**
 * Thin adapter bridging `:app`'s Room [ScriptEntity] to the standalone `:userscript`
 * library's [UserScriptDocument], with a bounded parse cache to avoid redundant reparsing.
 */
object AppUserScriptAdapter {

    private const val MAX_CACHE_SIZE = 128

    private data class ParseCacheKey(
        val id: String,
        val updatedAt: Long,
        val contentHash: Int
    )

    private val parseCache = object : LinkedHashMap<ParseCacheKey, ParsedUserScript>(MAX_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ParseCacheKey, ParsedUserScript>?): Boolean {
            return size > MAX_CACHE_SIZE
        }
    }

    fun parseCached(script: ScriptEntity): ParsedUserScript {
        val key = ParseCacheKey(script.id, script.updatedAt, script.scriptContent.hashCode())
        synchronized(parseCache) {
            parseCache[key]?.let { return it }
        }
        val parsed = UserScriptParser.parse(script.scriptContent)
        synchronized(parseCache) {
            parseCache[key] = parsed
        }
        return parsed
    }

    fun toDocument(script: ScriptEntity): UserScriptDocument {
        val parsed = parseCached(script)
        val meta = parsed.metadata

        // Split multiline UI/DB rules and exclude duplicates already declared in metadata
        val metaIncludes = (meta.matches + meta.includes).toSet()
        val extraIncludes = UserScriptUrlMatcher.splitRules(script.urlRule)
            .filterNot { it in metaIncludes }

        val metaExcludes = (meta.excludeMatches + meta.excludes).toSet()
        val extraExcludes = UserScriptUrlMatcher.splitRules(script.excludeUrlRule)
            .filterNot { it in metaExcludes }

        val runAt = resolveEffectiveRunAt(script, parsed)

        return UserScriptDocument(
            id = script.id,
            parsed = parsed,
            displayName = script.name.ifBlank { meta.resolveName(Locale.getDefault().toLanguageTag()) }.ifBlank { script.id },
            runAtOverride = runAt,
            extraIncludes = extraIncludes,
            extraExcludes = extraExcludes,
            updatedAt = script.updatedAt,
            enabled = script.enabled
        )
    }

    fun effectiveRunAt(script: ScriptEntity): ScriptRunAt {
        return ScriptRunAt.fromUserScriptRunAt(toDocument(script).effectiveRunAt)
    }

    fun requiresPersistentSession(script: ScriptEntity): Boolean {
        val doc = toDocument(script)
        return doc.effectiveRunAt.requiresNewDocumentRegistration || doc.parsed.requiresHostBridge
    }

    fun matchesScript(script: ScriptEntity, url: String?): ScriptMatchDetail {
        return UserScriptUrlMatcher.matchesDocument(toDocument(script), url)
    }

    /**
     * Converts raw `.user.js` source code into a ready-to-save [ScriptEntity].
     */
    fun fromUserScriptSource(
        rawSource: String,
        groupName: String = ScriptEntity.DEFAULT_GROUP,
        existingId: String? = null,
        fallbackName: String = "未命名 UserScript",
        localeTag: String? = Locale.getDefault().toLanguageTag(),
        now: Long = System.currentTimeMillis()
    ): ScriptEntity {
        val parsed = UserScriptParser.parse(rawSource)
        val meta = parsed.metadata
        val resolvedName = meta.resolveName(localeTag).ifBlank { fallbackName }
        val resolvedDesc = meta.resolveDescription(localeTag)

        val includeRules = (meta.matches + meta.includes).distinct()
        val excludeRules = (meta.excludeMatches + meta.excludes).distinct()

        val urlRuleText = if (includeRules.isNotEmpty()) {
            includeRules.joinToString("\n")
        } else {
            MatchPatternConverter.ALL_URLS_TOKEN
        }
        val excludeRuleText = excludeRules.takeIf { it.isNotEmpty() }?.joinToString("\n")
        val runAt = ScriptRunAt.fromUserScriptRunAt(meta.runAt ?: UserScriptRunAt.DOCUMENT_IDLE)

        return ScriptEntity(
            id = existingId ?: UUID.randomUUID().toString(),
            name = resolvedName,
            urlRule = urlRuleText,
            scriptContent = rawSource,
            groupName = groupName.trim().ifEmpty { ScriptEntity.DEFAULT_GROUP },
            enabled = true,
            author = meta.author,
            website = meta.homepage ?: meta.supportUrl,
            createdAt = now,
            updatedAt = now,
            runAt = runAt.name,
            excludeUrlRule = excludeRuleText,
            targetPackages = "",
            isUserScript = parsed.hasMetadataBlock,
            namespace = meta.namespace,
            version = meta.version,
            description = resolvedDesc
        )
    }

    private fun resolveEffectiveRunAt(script: ScriptEntity, parsed: ParsedUserScript): UserScriptRunAt {
        val entityRunAt = script.runAtMode
        if (entityRunAt == ScriptRunAt.DOCUMENT_IDLE &&
            parsed.hasMetadataBlock &&
            parsed.metadata.runAt != null &&
            !script.isUserScript
        ) {
            return parsed.metadata.runAt!!
        }
        return entityRunAt.toUserScriptRunAt()
    }
}
