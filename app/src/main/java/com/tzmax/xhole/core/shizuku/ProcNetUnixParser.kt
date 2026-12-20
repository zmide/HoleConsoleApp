package com.tzmax.xhole.core.shizuku

import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Pure parser for Linux/Android `/proc/net/unix` content to discover Chrome/WebView DevTools
 * abstract unix domain sockets and optionally map PIDs to process/package names.
 */
object ProcNetUnixParser {

    private val socketPattern = Regex("@([A-Za-z0-9_.-]*_devtools_remote[A-Za-z0-9_.-]*)")
    private val trailingPidPattern = Regex("_(\\d+)$")

    fun parse(
        procNetUnixContent: String,
        processNameResolver: (Int) -> String? = ::readProcessNameFromProc
    ): List<DevToolsSocketInfo> {
        if (procNetUnixContent.isBlank()) return emptyList()

        val seen = LinkedHashSet<String>()
        val results = ArrayList<DevToolsSocketInfo>()

        for (match in socketPattern.findAll(procNetUnixContent)) {
            val socketName = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (socketName.isEmpty() || !seen.add(socketName)) continue

            val pid = trailingPidPattern.find(socketName)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()

            val processName = pid?.let { p ->
                runCatching { processNameResolver(p) }.getOrNull()
            }?.takeIf { it.isNotBlank() }

            results.add(
                DevToolsSocketInfo(
                    socketName = socketName,
                    pid = pid,
                    processName = processName
                )
            )
        }

        return results.sortedWith(
            compareBy<DevToolsSocketInfo> { it.processName ?: "\uFFFF" }
                .thenBy { it.socketName }
        )
    }

    fun readProcessNameFromProc(pid: Int): String? {
        val cmdlineFile = File("/proc/$pid/cmdline")
        if (!cmdlineFile.canRead()) return null
        val bytes = cmdlineFile.readBytes()
        if (bytes.isEmpty()) return null
        val firstNull = bytes.indexOf(0)
        val raw = if (firstNull >= 0) {
            String(bytes, 0, firstNull, StandardCharsets.UTF_8)
        } else {
            String(bytes, StandardCharsets.UTF_8)
        }
        return raw.trim().takeIf { it.isNotEmpty() }
    }
}
