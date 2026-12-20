package com.tzmax.userscript.bridge

import com.tzmax.userscript.model.ResolvedRequire
import com.tzmax.userscript.model.ResolvedResource
import com.tzmax.userscript.model.ResolvedScriptAssets
import com.tzmax.userscript.model.UserScriptDocument
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Resolves `@require` scripts, `@resource` assets, and initial `GM_*Value` storage snapshot
 * for a [UserScriptDocument] using host-supplied cache, fetcher, and storage SPIs.
 */
class UserScriptAssetResolver(
    private val valueStore: ScriptValueStore = InMemoryScriptValueStore(),
    private val resourceFetcher: ScriptResourceFetcher = NoOpScriptResourceFetcher,
    private val assetCache: ScriptAssetCache = InMemoryScriptAssetCache(),
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val nowProvider: () -> Long = System::currentTimeMillis
) {

    /**
     * Loads storage snapshot and resolves `@require` + `@resource` declarations.
     * Failures to download individual remote URLs are tolerated gracefully so script injection
     * degrades safely when offline.
     */
    suspend fun resolve(
        document: UserScriptDocument,
        forceRefreshAssets: Boolean = false
    ): ResolvedScriptAssets {
        val meta = document.parsed.metadata

        val storageSnapshot = if (document.parsed.usesStorage) {
            runCatching { valueStore.getAll(document.id) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        val resolvedRequires = mutableListOf<ResolvedRequire>()
        for (requireUrl in meta.requires) {
            val asset = fetchWithCache(requireUrl, binary = false, forceRefresh = forceRefreshAssets)
            val code = asset?.text ?: asset?.bytesBase64?.let { decodeBase64ToUtf8(it) }
            if (!code.isNullOrBlank()) {
                resolvedRequires.add(ResolvedRequire(url = requireUrl, code = code))
            }
        }

        val resolvedResources = LinkedHashMap<String, ResolvedResource>()
        for (res in meta.resources) {
            val asset = fetchWithCache(res.url, binary = true, forceRefresh = forceRefreshAssets)
            if (asset != null) {
                val mime = asset.mimeType?.takeIf { it.isNotBlank() } ?: guessMimeType(res.url)
                val base64 = asset.bytesBase64 ?: asset.text?.let {
                    Base64.getEncoder().encodeToString(it.toByteArray(StandardCharsets.UTF_8))
                }
                val text = asset.text ?: base64?.let { decodeBase64ToUtf8(it) }
                val dataUrl = base64?.let { "data:$mime;base64,$it" }
                resolvedResources[res.name] = ResolvedResource(
                    name = res.name,
                    url = res.url,
                    text = text,
                    dataUrl = dataUrl,
                    mimeType = mime
                )
            }
        }

        val revisionHash = computeRevisionHash(resolvedRequires, resolvedResources, storageSnapshot)
        return ResolvedScriptAssets(
            requires = resolvedRequires,
            resources = resolvedResources,
            storageSnapshot = storageSnapshot,
            revisionHash = revisionHash
        )
    }

    /**
     * Forces re-fetching all `@require` and `@resource` URLs of [document].
     * Returns pair of (succeededCount, failedUrls).
     */
    suspend fun refreshExternalAssets(document: UserScriptDocument): Pair<Int, List<String>> {
        val meta = document.parsed.metadata
        var succeeded = 0
        val failed = mutableListOf<String>()

        for (url in meta.requires.distinct()) {
            val res = resourceFetcher.fetch(url, binary = false)
            if (res.isSuccess) {
                assetCache.put(res.getOrThrow())
                succeeded++
            } else {
                failed.add(url)
            }
        }

        for (resource in meta.resources.distinctBy { it.url }) {
            val res = resourceFetcher.fetch(resource.url, binary = true)
            if (res.isSuccess) {
                assetCache.put(res.getOrThrow())
                succeeded++
            } else {
                failed.add(resource.url)
            }
        }

        return succeeded to failed
    }

    private suspend fun fetchWithCache(
        url: String,
        binary: Boolean,
        forceRefresh: Boolean
    ): FetchedAsset? {
        val now = nowProvider()
        val cached = if (!forceRefresh) runCatching { assetCache.get(url) }.getOrNull() else null
        if (cached != null && (cacheTtlMs <= 0L || now - cached.fetchedAt <= cacheTtlMs)) {
            return cached
        }

        val fetched = runCatching { resourceFetcher.fetch(url, binary = binary) }
            .getOrNull()
            ?.getOrNull()

        if (fetched != null) {
            runCatching { assetCache.put(fetched) }
            return fetched
        }
        // Fallback to stale cached copy if offline
        return cached
    }

    private fun computeRevisionHash(
        requires: List<ResolvedRequire>,
        resources: Map<String, ResolvedResource>,
        storage: Map<String, String>
    ): String {
        var h = 17
        for (req in requires) {
            h = 31 * h + req.url.hashCode()
            h = 31 * h + req.code.hashCode()
        }
        for ((name, res) in resources.entries.sortedBy { it.key }) {
            h = 31 * h + name.hashCode()
            h = 31 * h + (res.dataUrl?.hashCode() ?: 0)
            h = 31 * h + (res.text?.hashCode() ?: 0)
        }
        for ((k, v) in storage.entries.sortedBy { it.key }) {
            h = 31 * h + k.hashCode()
            h = 31 * h + v.hashCode()
        }
        return h.toString()
    }

    private fun decodeBase64ToUtf8(base64: String): String? {
        return runCatching {
            String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_CACHE_TTL_MS = 24L * 60L * 60L * 1000L

        internal fun guessMimeType(url: String): String {
            val clean = url.substringBefore('?').substringBefore('#').lowercase()
            return when {
                clean.endsWith(".css") -> "text/css"
                clean.endsWith(".js") || clean.endsWith(".mjs") -> "application/javascript"
                clean.endsWith(".json") -> "application/json"
                clean.endsWith(".html") || clean.endsWith(".htm") -> "text/html"
                clean.endsWith(".xml") -> "application/xml"
                clean.endsWith(".svg") -> "image/svg+xml"
                clean.endsWith(".png") -> "image/png"
                clean.endsWith(".jpg") || clean.endsWith(".jpeg") -> "image/jpeg"
                clean.endsWith(".gif") -> "image/gif"
                clean.endsWith(".webp") -> "image/webp"
                clean.endsWith(".ico") -> "image/x-icon"
                clean.endsWith(".woff2") -> "font/woff2"
                clean.endsWith(".woff") -> "font/woff"
                clean.endsWith(".ttf") -> "font/ttf"
                else -> "text/plain"
            }
        }
    }
}
