package issuno.core

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.posix.fgets
import platform.posix.pclose
import platform.posix.popen

internal actual fun commandOutput(cmd: String): String? = memScoped {
    val f = popen(cmd, "r") ?: return null
    val buf = allocArray<ByteVar>(512)
    val sb = StringBuilder()
    while (fgets(buf, 512, f) != null) sb.append(buf.toKString())
    if (pclose(f) != 0) null else sb.toString()
}
