package com.riccardopinato.omnicleaner.cleaner

import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

object PathSafety {
    val knownDevArtifactNames: Set<String> = setOf(
        ".git",
        ".gradle",
        ".idea",
        "node_modules",
        "build",
        "lost+found",
        "lost.dir",
    )

    private val protectedTopLevelUserFolders = setOf(
        "android",
        "alarms",
        "dcim",
        "documents",
        "download",
        "movies",
        "music",
        "notifications",
        "pictures",
        "podcasts",
        "ringtones",
    )

    private val blockedExactPaths = setOf(
        "/",
        "/android",
        "/android/data",
        "/android/obb",
        "/data",
        "/dev",
        "/obb",
        "/proc",
        "/product",
        "/storage",
        "/storage/emulated",
        "/storage/emulated/0",
        "/system",
        "/vendor",
    )

    private val blockedPrefixRoots = setOf(
        "/data",
        "/dev",
        "/proc",
        "/product",
        "/system",
        "/vendor",
    )

    fun isDangerousPath(file: File): Boolean {
        fun normalized(value: String) = value
            .replace('\\', '/')
            .lowercase(Locale.ROOT)
            .trimEnd('/')
            .ifBlank { "/" }
        val path = normalized(canonicalPath(file))
        val lexicalPath = normalized(file.path)

        // Preserve the Android policy even for root-relative paths checked on
        // a Windows JVM. Canonical and lexical aliases are both denied.
        if (listOf(path, lexicalPath).any { candidate ->
            candidate in blockedExactPaths ||
                blockedPrefixRoots.any { candidate == it || candidate.startsWith("$it/") }
        }) return true
        if (file.name.lowercase(Locale.ROOT) in knownDevArtifactNames) return true

        val managedRoot = "/" + StorageAccess.APP_MANAGED_DIRECTORY.lowercase(Locale.ROOT)
        if (path == managedRoot || path.endsWith(managedRoot) || path.contains(managedRoot + "/")) {
            return true
        }

        // General cleanup never mutates app-owned Android/* trees. Dedicated
        // thumbnail cleanup has its own stronger snapshot/hash contract.
        if (
            path.contains("/android/data/") ||
            path.contains("/android/obb/") ||
            path.contains("/android/media/")
        ) {
            return true
        }

        return path.endsWith("/android") ||
            path.endsWith("/android/data") ||
            path.endsWith("/android/obb") ||
            path.endsWith("/android/media")
    }

    fun isSafeFolderToDelete(folder: File, allowedRoot: File): Boolean {
        if (!folder.isDirectory || isDangerousPath(folder)) return false

        val rootPath = canonicalPath(allowedRoot).trimEnd(File.separatorChar)
        val candidatePath = canonicalPath(folder).trimEnd(File.separatorChar)
        val rootPrefix = rootPath + File.separator

        if (candidatePath == rootPath || !candidatePath.startsWith(rootPrefix)) return false
        if (isSymlink(folder)) return false

        val relative = candidatePath.removePrefix(rootPrefix)
        val isTopLevel = File.separatorChar !in relative
        if (
            isTopLevel &&
            relative.lowercase(Locale.ROOT) in protectedTopLevelUserFolders
        ) {
            return false
        }

        return true
    }

    // SDK_INT=0 is the host JVM Android stub, never a supported Android runtime.
    // The host Java 17 runtime has NIO independently of the mocked SDK value.
    @ChecksSdkIntAtLeast(api = 26)
    private fun isHostJvmWithNio(): Boolean = Build.VERSION.SDK_INT == 0

    internal fun ordinaryType(
        isSymbolicLink: Boolean,
        isOther: Boolean,
        isRegularFile: Boolean,
        isDirectory: Boolean,
    ): Boolean = !isSymbolicLink && !isOther && (isRegularFile xor isDirectory)

    // Keep unavailable API 26 classes and exception types out of the
    // API 24/25 code path. This helper is loaded only for NIO-capable runtimes.
    @RequiresApi(26)
    private object Api26 {
        fun ordinaryOrAbsentLeaf(file: File): Boolean = try {
            val attrs = Files.readAttributes(
                file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS,
            )
            // Windows junction/reparse directory attributes can report BOTH
            // isDirectory and isOther; those are not ordinary leaves.
            ordinaryType(attrs.isSymbolicLink, attrs.isOther, attrs.isRegularFile, attrs.isDirectory)
        } catch (_: NoSuchFileException) {
            true
        }
    }

    /**
     * Inspect exactly the final component without following links.
     * Missing ordinary leaves may be created by existing callers; dangling
     * links or inaccessible/unknown types must never be treated as missing.
     */
    internal fun ordinaryOrAbsentLeaf(file: File): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 26) {
            Api26.ordinaryOrAbsentLeaf(file)
        } else if (isHostJvmWithNio()) {
            Api26.ordinaryOrAbsentLeaf(file)
        } else {
            // Android 24/25 has lstat but does not expose java.nio.file.
            try {
                val mode = Os.lstat(file.absolutePath).st_mode
                !OsConstants.S_ISLNK(mode) &&
                    (OsConstants.S_ISREG(mode) || OsConstants.S_ISDIR(mode))
            } catch (e: ErrnoException) {
                e.errno == OsConstants.ENOENT
            }
        }
    }.getOrDefault(false)

    fun isSymlink(file: File): Boolean = runCatching {
        // Keep the pre-existing conservative canonical check, and inspect
        // every ancestor as Windows java.io does not resolve reparse links.
        file.canonicalFile != file.absoluteFile ||
            generateSequence(file.absoluteFile) { it.parentFile }
                .any { !ordinaryOrAbsentLeaf(it) }
    }.getOrDefault(true)

    internal fun isWithinRoot(candidate: File, allowedRoot: File): Boolean {
        val root = runCatching { allowedRoot.canonicalFile }.getOrNull() ?: return false
        val target = runCatching { candidate.canonicalFile }.getOrNull() ?: return false
        val prefix = root.path.trimEnd(File.separatorChar) + File.separator
        return target != root && target.path.startsWith(prefix)
    }

    internal fun isWithinOrEqualRoot(candidate: File, allowedRoot: File): Boolean {
        val root = runCatching { allowedRoot.canonicalFile }.getOrNull() ?: return false
        val target = runCatching { candidate.canonicalFile }.getOrNull() ?: return false
        val prefix = root.path.trimEnd(File.separatorChar) + File.separator
        return target == root || target.path.startsWith(prefix)
    }

    private fun canonicalPath(file: File): String = runCatching {
        file.canonicalPath
    }.getOrElse { file.absolutePath }
}
