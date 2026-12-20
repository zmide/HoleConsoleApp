package com.tzmax.xhole.ui.editor

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tzmax.userscript.matcher.MatchPatternConverter
import com.tzmax.userscript.model.ParsedUserScript
import com.tzmax.userscript.model.UserScriptRunAt
import com.tzmax.userscript.parser.UserScriptParser
import com.tzmax.xhole.HoleApplication
import com.tzmax.xhole.core.bridge.InstalledAppInfo
import com.tzmax.xhole.core.matcher.RuleValidationResult
import com.tzmax.xhole.core.matcher.UrlPatternMatcher
import com.tzmax.xhole.core.userscript.AppUserScriptAdapter
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.db.ScriptRunAt
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

data class EditorDraft(
    val id: String? = null,
    val name: String = "",
    val groupName: String = ScriptEntity.DEFAULT_GROUP,
    val enabled: Boolean = true,
    val runAt: ScriptRunAt = ScriptRunAt.DOCUMENT_IDLE,
    val urlRule: String = "",
    val excludeUrlRule: String = "",
    val targetPackages: String = "",
    val scriptContent: String = "",
    val author: String? = null,
    val website: String? = null,
    val isUserScript: Boolean = false,
    val namespace: String? = null,
    val version: String? = null,
    val description: String? = null,
    val createdAt: Long = 0L
)

data class ParsedHeaderSync(
    val name: String?,
    val runAt: ScriptRunAt?,
    val urlRule: String?,
    val excludeUrlRule: String?,
    val summary: String
)

sealed interface EditorEvent {
    data class ShowMessage(val message: String) : EditorEvent
    data object SavedAndClose : EditorEvent
}

class ScriptEditorViewModel(application: Application) : AndroidViewModel(application) {

    private val container = HoleApplication.from(application).container
    private val repo = container.scriptRepository

    private val _initialDraft = MutableStateFlow<EditorDraft?>(null)
    val initialDraft: StateFlow<EditorDraft?> = _initialDraft.asStateFlow()

    private val _availableGroups = MutableStateFlow<List<String>>(listOf(ScriptEntity.DEFAULT_GROUP))
    val availableGroups: StateFlow<List<String>> = _availableGroups.asStateFlow()

    private val _events = MutableSharedFlow<EditorEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<EditorEvent> = _events.asSharedFlow()

    private var baseline: EditorDraft = EditorDraft()

    fun load(
        scriptId: String?,
        importName: String?,
        importGroup: String?,
        importUrlRule: String?,
        importScriptContent: String?
    ) {
        if (_initialDraft.value != null) return
        viewModelScope.launch {
            val groups = (listOf(ScriptEntity.DEFAULT_GROUP) + repo.getGroupsSnapshot()).distinct()
            _availableGroups.value = groups

            val loaded = if (!scriptId.isNullOrBlank()) {
                repo.getById(scriptId)?.let { entity ->
                    EditorDraft(
                        id = entity.id,
                        name = entity.name,
                        groupName = entity.groupName,
                        enabled = entity.enabled,
                        runAt = entity.runAtMode,
                        urlRule = entity.urlRule,
                        excludeUrlRule = entity.excludeUrlRule.orEmpty(),
                        targetPackages = entity.targetPackages,
                        scriptContent = entity.scriptContent,
                        author = entity.author,
                        website = entity.website,
                        isUserScript = entity.isUserScript,
                        namespace = entity.namespace,
                        version = entity.version,
                        description = entity.description,
                        createdAt = entity.createdAt
                    )
                }
            } else {
                null
            }

            val draft = loaded ?: EditorDraft(
                name = importName.orEmpty(),
                groupName = importGroup?.trim()?.takeIf { it.isNotEmpty() } ?: ScriptEntity.DEFAULT_GROUP,
                enabled = true,
                runAt = ScriptRunAt.DOCUMENT_IDLE,
                urlRule = importUrlRule.orEmpty(),
                scriptContent = importScriptContent.orEmpty()
            )
            baseline = draft
            _initialDraft.value = draft
        }
    }

    suspend fun loadInstalledApps(): List<InstalledAppInfo> {
        return container.installedAppsProvider.loadInstalledApps(includeSystemApps = false)
    }

    fun hasUnsavedChanges(
        name: String,
        groupName: String,
        enabled: Boolean,
        runAt: ScriptRunAt,
        urlRule: String,
        excludeUrlRule: String,
        targetPackages: String,
        scriptContent: String
    ): Boolean {
        return baseline.name != name ||
            baseline.groupName != groupName.ifBlank { ScriptEntity.DEFAULT_GROUP } ||
            baseline.enabled != enabled ||
            baseline.runAt != runAt ||
            baseline.urlRule != urlRule ||
            baseline.excludeUrlRule != excludeUrlRule ||
            baseline.targetPackages != targetPackages ||
            baseline.scriptContent != scriptContent
    }

    fun validateRule(rule: String, allowEmpty: Boolean = false): RuleValidationResult {
        return UrlPatternMatcher.validateMultiline(rule, allowEmpty = allowEmpty)
    }

    fun parseHeaderForSync(scriptContent: String): ParsedHeaderSync? {
        val parsed = UserScriptParser.parse(scriptContent)
        if (!parsed.hasMetadataBlock) return null
        val meta = parsed.metadata
        val localeTag = Locale.getDefault().toLanguageTag()
        val resolvedName = meta.resolveName(localeTag).takeIf { it.isNotBlank() }
        val includes = (meta.matches + meta.includes).distinct()
        val excludes = (meta.excludeMatches + meta.excludes).distinct()
        val runAt = meta.runAt?.let { ScriptRunAt.fromUserScriptRunAt(it) }
        return ParsedHeaderSync(
            name = resolvedName,
            runAt = runAt,
            urlRule = includes.takeIf { it.isNotEmpty() }?.joinToString("\n"),
            excludeUrlRule = excludes.takeIf { it.isNotEmpty() }?.joinToString("\n"),
            summary = formatUserScriptSummary(parsed)
        )
    }

    fun summarizeUserScript(scriptContent: String): String? {
        if (!UserScriptParser.hasMetadataBlock(scriptContent)) return null
        return formatUserScriptSummary(UserScriptParser.parse(scriptContent))
    }

    fun save(
        name: String,
        groupName: String,
        enabled: Boolean,
        runAt: ScriptRunAt,
        urlRule: String,
        excludeUrlRule: String,
        targetPackages: String,
        scriptContent: String
    ) {
        if (scriptContent.isBlank()) {
            _events.tryEmit(EditorEvent.ShowMessage("脚本内容不能为空"))
            return
        }

        val parsed = UserScriptParser.parse(scriptContent)
        val meta = parsed.metadata
        val localeTag = Locale.getDefault().toLanguageTag()

        val cleanName = name.trim().ifEmpty { meta.resolveName(localeTag).trim() }
        if (cleanName.isEmpty()) {
            _events.tryEmit(EditorEvent.ShowMessage("脚本名称不能为空"))
            return
        }

        val metaIncludes = (meta.matches + meta.includes).distinct()
        val cleanRule = urlRule.trim().ifEmpty {
            if (metaIncludes.isNotEmpty()) metaIncludes.joinToString("\n")
            else if (parsed.hasMetadataBlock) MatchPatternConverter.ALL_URLS_TOKEN
            else ""
        }
        when (val validation = UrlPatternMatcher.validateMultiline(cleanRule, allowEmpty = false)) {
            is RuleValidationResult.Invalid -> {
                _events.tryEmit(EditorEvent.ShowMessage(validation.reason))
                return
            }
            RuleValidationResult.Valid -> Unit
        }

        val cleanExclude = excludeUrlRule.trim()
        if (cleanExclude.isNotEmpty()) {
            when (val exValidation = UrlPatternMatcher.validateMultiline(cleanExclude, allowEmpty = true)) {
                is RuleValidationResult.Invalid -> {
                    _events.tryEmit(EditorEvent.ShowMessage("排除规则错误：${exValidation.reason}"))
                    return
                }
                RuleValidationResult.Valid -> Unit
            }
        }

        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val entity = ScriptEntity(
                id = baseline.id ?: UUID.randomUUID().toString(),
                name = cleanName,
                urlRule = cleanRule,
                scriptContent = scriptContent,
                groupName = groupName.trim().ifEmpty { ScriptEntity.DEFAULT_GROUP },
                enabled = enabled,
                runAt = runAt.name,
                excludeUrlRule = cleanExclude.ifEmpty { null },
                targetPackages = targetPackages.trim(),
                author = meta.author ?: baseline.author,
                website = meta.homepage ?: meta.supportUrl ?: baseline.website,
                isUserScript = parsed.hasMetadataBlock,
                namespace = meta.namespace ?: baseline.namespace,
                version = meta.version ?: baseline.version,
                description = meta.resolveDescription(localeTag) ?: baseline.description,
                createdAt = if (baseline.createdAt > 0L) baseline.createdAt else now,
                updatedAt = now
            )
            val saved = repo.save(entity)
            if (parsed.usesAssets) {
                launch {
                    runCatching {
                        container.userScriptEngine.assetResolver.resolve(AppUserScriptAdapter.toDocument(saved))
                    }
                }
            }
            _events.tryEmit(EditorEvent.SavedAndClose)
        }
    }

    private fun formatUserScriptSummary(parsed: ParsedUserScript): String {
        val meta = parsed.metadata
        val parts = mutableListOf<String>()
        parts.add("已识别 UserScript")
        meta.version?.takeIf { it.isNotBlank() }?.let { parts.add("v$it") }
        meta.author?.takeIf { it.isNotBlank() }?.let { parts.add("@$it") }
        val runAt = (meta.runAt ?: UserScriptRunAt.DOCUMENT_IDLE).wireValue
        parts.add("run-at=$runAt")
        if (parsed.effectiveGrants.isNotEmpty()) {
            val grantsStr = parsed.effectiveGrants.take(4).joinToString(", ")
            val more = if (parsed.effectiveGrants.size > 4) " +${parsed.effectiveGrants.size - 4}" else ""
            parts.add("grant=[$grantsStr$more]")
        }
        if (meta.requires.isNotEmpty()) parts.add("require×${meta.requires.size}")
        if (meta.resources.isNotEmpty()) parts.add("resource×${meta.resources.size}")
        if (meta.connects.isNotEmpty()) parts.add("connect×${meta.connects.size}")
        if (meta.noFrames) parts.add("noframes")
        return parts.joinToString(" · ")
    }
}
