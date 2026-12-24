package com.tzmax.xhole.core.bridge

data class DiscoveredPairingService(
    val host: String,
    val port: Int,
    val serviceName: String = "",
    val discoveredAt: Long = System.currentTimeMillis()
)

sealed interface ParsedPairingInput {
    data class Valid(
        val host: String,
        val port: Int,
        val pairingCode: String,
        val fallbackHost: String? = null
    ) : ParsedPairingInput

    data class Invalid(val reason: String) : ParsedPairingInput
}

/**
 * Parses pairing code inputs from notification RemoteInput replies, clipboard paste,
 * floating overlay fields, or manual forms.
 *
 * Supported formats:
 * - "123456" / "123 456" / "123-456" (uses mDNS discovered port)
 * - "37123 123456" / "37123:123456" / "37123/123456" / "37123,123456" (explicit port + code)
 * - "192.168.1.5:37123 123456" (explicit host:port + code)
 * - Full-width digits and punctuation produced by Chinese IMEs are normalized automatically.
 */
object PairingInputParser {

    const val DEFAULT_HOST = "127.0.0.1"

    private val HOST_PORT_CODE_REGEX =
        Regex("""^([0-9a-zA-Z._-]+):(\d{1,5})[\s,:;/|-]+(\d[\d\s-]*)$""")
    private val PORT_SEP_CODE_REGEX =
        Regex("""^(\d{1,5})\s*[:,/;|]\s*(\d[\d\s-]*)$""")

    fun parse(
        rawInput: String,
        fallbackHost: String = DEFAULT_HOST,
        discoveredPort: Int? = null,
        discoveredHost: String? = null
    ): ParsedPairingInput {
        val normalized = normalizeInput(rawInput)
        if (normalized.isEmpty()) {
            return ParsedPairingInput.Invalid("请输入系统显示的 6 位无线配对码")
        }

        val defaultHost = fallbackHost.trim().ifEmpty { DEFAULT_HOST }
        val altHost = discoveredHost?.trim()?.takeIf { it.isNotEmpty() && it != defaultHost }

        // Case 1: explicit host:port + code (host must look like IPv4/hostname, not bare port digits)
        HOST_PORT_CODE_REGEX.matchEntire(normalized)?.let { match ->
            val host = match.groupValues[1]
            val isHostnameOrIp = host.contains('.') || host.equals("localhost", ignoreCase = true)
            if (isHostnameOrIp) {
                val port = match.groupValues[2].toIntOrNull()
                val code = cleanDigitsOnly(match.groupValues[3])
                return validateAndBuild(
                    host = host,
                    port = port,
                    code = code,
                    fallbackHost = null
                )
            }
        }

        // Case 2: explicit non-space separator between port and code, e.g. "37123:123456"
        PORT_SEP_CODE_REGEX.matchEntire(normalized)?.let { match ->
            val port = match.groupValues[1].toIntOrNull()
            val code = cleanDigitsOnly(match.groupValues[2])
            return validateAndBuild(
                host = defaultHost,
                port = port,
                code = code,
                fallbackHost = altHost
            )
        }

        // Case 3: whitespace-separated tokens, e.g. "37123 123456" or "37123 123 456"
        val tokens = normalized.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.size == 2 && tokens[0].all(Char::isDigit) && tokens[1].all(Char::isDigit)) {
            val isSplitSixDigitCode = tokens[0].length == 3 && tokens[1].length == 3
            if (!isSplitSixDigitCode) {
                val port = tokens[0].toIntOrNull()
                val code = tokens[1]
                if (port != null && port in 1..65535 && code.length in 4..8) {
                    return ParsedPairingInput.Valid(
                        host = defaultHost,
                        port = port,
                        pairingCode = code,
                        fallbackHost = altHost
                    )
                }
            }
        } else if (
            tokens.size == 3 &&
            tokens.all { it.all(Char::isDigit) } &&
            tokens[1].length == 3 &&
            tokens[2].length == 3
        ) {
            val port = tokens[0].toIntOrNull()
            val code = tokens[1] + tokens[2]
            if (port != null && port in 1..65535) {
                return ParsedPairingInput.Valid(
                    host = defaultHost,
                    port = port,
                    pairingCode = code,
                    fallbackHost = altHost
                )
            }
        }

        // Case 4: pairing code only (using mDNS discovered port)
        val cleanCode = cleanDigitsOnly(normalized)
        if (cleanCode.isNotEmpty() && normalized.all { it.isDigit() || it.isWhitespace() || it == '-' }) {
            if (cleanCode.length < 4) {
                return ParsedPairingInput.Invalid("配对码长度不足，请输入系统显示的 6 位数字配对码")
            }
            if (cleanCode.length > 8) {
                return ParsedPairingInput.Invalid(
                    "输入数字过长，如需同时填写端口请用空格或冒号分隔（例如 37123 123456）"
                )
            }
            if (discoveredPort == null || discoveredPort !in 1..65535) {
                return ParsedPairingInput.Invalid(
                    "尚未探测到配对端口，请直接输入「端口 配对码」（例如 37123 123456）或使用悬浮窗手动填入端口"
                )
            }
            return ParsedPairingInput.Valid(
                host = defaultHost,
                port = discoveredPort,
                pairingCode = cleanCode,
                fallbackHost = altHost
            )
        }

        return ParsedPairingInput.Invalid(
            "无法识别配对信息，请输入 6 位配对码或「端口 配对码」（例如 37123 123456）"
        )
    }

    fun parseExplicit(
        hostRaw: String = DEFAULT_HOST,
        portRaw: String,
        codeRaw: String,
        discoveredHost: String? = null
    ): ParsedPairingInput {
        val cleanHost = normalizeInput(hostRaw).ifEmpty { DEFAULT_HOST }
        val normalizedPort = normalizeInput(portRaw)
        val normalizedCode = normalizeInput(codeRaw)

        // Allow pasting "host:port" into the host or port field gracefully
        var resolvedHost = cleanHost
        var resolvedPort = normalizedPort.toIntOrNull()
        if (resolvedPort == null && normalizedPort.contains(':')) {
            val idx = normalizedPort.lastIndexOf(':')
            val maybeHost = normalizedPort.substring(0, idx).trim()
            val maybePort = normalizedPort.substring(idx + 1).trim().toIntOrNull()
            if (maybePort != null && maybePort in 1..65535) {
                if (maybeHost.isNotEmpty()) {
                    resolvedHost = maybeHost
                }
                resolvedPort = maybePort
            }
        }

        val cleanCode = cleanDigitsOnly(normalizedCode)
        val altHost = discoveredHost?.trim()?.takeIf {
            it.isNotEmpty() && it != resolvedHost && resolvedHost == DEFAULT_HOST
        }
        return validateAndBuild(
            host = resolvedHost,
            port = resolvedPort,
            code = cleanCode,
            fallbackHost = altHost
        )
    }

    fun normalizeInput(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val mapped = when (ch) {
                in '０'..'９' -> ('0'.code + (ch.code - '０'.code)).toChar()
                '：' -> ':'
                '，' -> ','
                '；' -> ';'
                '／' -> '/'
                '｜' -> '|'
                '－', '–', '—' -> '-'
                '　' -> ' '
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString().trim()
    }

    private fun cleanDigitsOnly(raw: String): String =
        raw.filter { it.isDigit() }

    private fun validateAndBuild(
        host: String,
        port: Int?,
        code: String,
        fallbackHost: String?
    ): ParsedPairingInput {
        if (port == null || port !in 1..65535) {
            return ParsedPairingInput.Invalid("配对端口无效，请输入 1-65535 之间的端口号")
        }
        if (code.length < 4 || code.length > 8) {
            return ParsedPairingInput.Invalid("请输入有效的 6 位无线调试配对码")
        }
        return ParsedPairingInput.Valid(
            host = host.trim().ifEmpty { DEFAULT_HOST },
            port = port,
            pairingCode = code,
            fallbackHost = fallbackHost
        )
    }
}
