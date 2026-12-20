package com.tzmax.xhole.ui.editor

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tzmax.xhole.HoleApplication
import com.tzmax.xhole.core.bridge.InstalledAppInfo
import com.tzmax.xhole.core.matcher.RuleValidationResult
import com.tzmax.xhole.core.matcher.UrlPatternMatcher
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.db.ScriptRunAt
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
    val createdAt: Long = 0L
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

    fun validateRule(rule: String): RuleValidationResult = UrlPatternMatcher.validate(rule)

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
        val cleanName = name.trim()
        val cleanRule = urlRule.trim()
        val cleanExclude = excludeUrlRule.trim()
        if (cleanName.isEmpty()) {
            _events.tryEmit(EditorEvent.ShowMessage("脚本名称不能为空"))
            return
        }
        when (val validation = UrlPatternMatcher.validate(cleanRule)) {
            is RuleValidationResult.Invalid -> {
                _events.tryEmit(EditorEvent.ShowMessage(validation.reason))
                return
            }
            RuleValidationResult.Valid -> Unit
        }
        if (cleanExclude.isNotEmpty()) {
            when (val exValidation = UrlPatternMatcher.validate(cleanExclude)) {
                is RuleValidationResult.Invalid -> {
                    _events.tryEmit(EditorEvent.ShowMessage("排除规则错误：${exValidation.reason}"))
                    return
                }
                RuleValidationResult.Valid -> Unit
            }
        }
        if (scriptContent.isBlank()) {
            _events.tryEmit(EditorEvent.ShowMessage("脚本内容不能为空"))
            return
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
                author = baseline.author,
                website = baseline.website,
                createdAt = if (baseline.createdAt > 0L) baseline.createdAt else now,
                updatedAt = now
            )
            repo.save(entity)
            _events.tryEmit(EditorEvent.SavedAndClose)
        }
    }
}
