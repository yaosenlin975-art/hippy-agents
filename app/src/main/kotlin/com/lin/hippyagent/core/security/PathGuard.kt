package com.lin.hippyagent.core.security

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * 路径规范化守卫：把相对路径解析到 [root] 之下，统一做前缀校验。
 *
 * 拒绝三类逃逸：`../` 段拼出的越界路径、绝对路径、指向 root 之外的符号链接。
 * 正常的相对路径（包括尚不存在的尾部子目录）仍然可用——前缀比较按字面归一化，
 * 因此写入前无需先造目录即可校验；符号链接另按 toRealPath 校验最近的存在祖先。
 */
object PathGuard {

    /**
     * 把 [relativePath] 解析为 [root] 下的路径。
     * 越界、绝对路径或解析失败时返回 null，调用方据此拒绝本次操作。
     */
    fun resolveWithin(root: File, relativePath: String): File? {
        if (relativePath.isBlank()) return root.canonicalOrNull()
        if (File(relativePath).isAbsolute) return null
        val rootCanonical = root.canonicalOrNull() ?: return null
        val targetCanonical = File(root, relativePath).canonicalOrNull() ?: return null
        if (!isWithin(rootCanonical, targetCanonical)) return null
        if (!resolvesWithin(rootCanonical, targetCanonical)) return null
        return targetCanonical
    }

    private fun isWithin(root: File, target: File): Boolean =
        target.path == root.path || target.path.startsWith(root.path + File.separator)

    /**
     * canonicalPath 在部分平台（如 Windows）不解析符号链接，这里再按 toRealPath 校验：
     * 取目标路径上最近的存在祖先，其真实路径必须仍在 root 的真实路径内。
     */
    private fun resolvesWithin(rootCanonical: File, target: File): Boolean {
        val realRoot = realPathOrNull(rootCanonical.toPath()) ?: return true
        var probe: Path? = target.toPath()
        while (probe != null && !Files.exists(probe)) probe = probe.parent
        if (probe == null) return true
        val realProbe = realPathOrNull(probe) ?: return false
        return realProbe.startsWith(realRoot)
    }

    private fun realPathOrNull(path: Path): Path? = try {
        path.toRealPath()
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun File.canonicalOrNull(): File? = try {
        canonicalFile
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}
