package com.tzmax.xhole.core.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcNetUnixParserTest {

    @Test
    fun parse_extractsAndDeduplicatesDevToolsSocketsWithProcessNames() {
        val sample = """
            Num       RefCount Protocol Flags    Type St Inode Path
            0000000000000000: 00000002 00000000 00010000 0001 01 11111 /dev/socket/logd
            0000000000000000: 00000002 00000000 00010000 0001 01 22222 @webview_devtools_remote_14235
            0000000000000000: 00000003 00000000 00000000 0001 03 22223 @webview_devtools_remote_14235
            0000000000000000: 00000002 00000000 00010000 0001 01 33333 @chrome_devtools_remote
            0000000000000000: 00000002 00000000 00010000 0001 01 44444 @webview_devtools_remote_9001
            0000000000000000: 00000002 00000000 00010000 0001 01 55555 @jdwp-control
        """.trimIndent()

        val resolver: (Int) -> String? = { pid ->
            when (pid) {
                14235 -> "com.example.demo"
                9001 -> throw SecurityException("denied")
                else -> null
            }
        }

        val parsed = ProcNetUnixParser.parse(sample, resolver)
        assertEquals(3, parsed.size)

        // Process-named sockets sort first
        val first = parsed[0]
        assertEquals("webview_devtools_remote_14235", first.socketName)
        assertEquals(14235, first.pid)
        assertEquals("com.example.demo", first.processName)

        val byName = parsed.associateBy { it.socketName }
        assertNull(byName["chrome_devtools_remote"]?.pid)
        assertNull(byName["chrome_devtools_remote"]?.processName)
        assertEquals(9001, byName["webview_devtools_remote_9001"]?.pid)
        assertNull(byName["webview_devtools_remote_9001"]?.processName)
    }

    @Test
    fun parse_emptyOrNoise_returnsEmpty() {
        assertTrue(ProcNetUnixParser.parse("").isEmpty())
        assertTrue(ProcNetUnixParser.parse("Num RefCount\n0000: 0 0 0 1 1 9 /dev/socket/zygote").isEmpty())
    }
}
