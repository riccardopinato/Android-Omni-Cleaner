package com.riccardopinato.omnicleaner.cleaner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class PathSafetyTest {
    @Test
    fun blocksSystemAndDeveloperRoots() {
        assertTrue(PathSafety.isDangerousPath(File("/system")))
        assertTrue(PathSafety.isDangerousPath(File("/system/priv-app/SystemUI.apk")))
        assertTrue(PathSafety.isDangerousPath(File("/data/local/tmp/file.bin")))
        assertTrue(PathSafety.isDangerousPath(File("/storage/emulated/0")))
        assertTrue(
            PathSafety.isDangerousPath(
                File("/storage/emulated/0/Android/media/com.example.app/private.bin"),
            ),
        )
        assertTrue(PathSafety.isDangerousPath(File("/tmp/project/.git")))
    }

    @Test
    fun reparseDirectoryAttributesAreNotOrdinary() {
        assertTrue(PathSafety.ordinaryType(false, false, false, true))
        assertTrue(PathSafety.ordinaryType(false, false, true, false))
        // Java Windows junctions may report directory + other, not symlink.
        assertFalse(PathSafety.ordinaryType(false, true, false, true))
        assertFalse(PathSafety.ordinaryType(false, true, true, false))
        assertFalse(PathSafety.ordinaryType(true, false, false, true))
        assertFalse(PathSafety.ordinaryType(false, false, false, false))
        assertFalse(PathSafety.ordinaryType(false, false, true, true))
    }

    @Test
    fun rejectsDanglingLeafAndSymlinkAncestor() {
        val root = createTempDirectory("omni-link-types-").toFile()
        try {
            val ordinary = root.resolve("ordinary").apply { mkdirs() }
            val child = ordinary.resolve("sample.bin").apply { writeText("synthetic") }
            val alias = root.resolve("alias")
            val dangling = root.resolve("dangling")
            java.nio.file.Files.createSymbolicLink(alias.toPath(), ordinary.toPath())
            java.nio.file.Files.createSymbolicLink(dangling.toPath(), root.resolve("missing.bin").toPath())
            assertFalse(PathSafety.isSymlink(child))
            assertTrue(PathSafety.isSymlink(alias.resolve("sample.bin")))
            assertTrue(PathSafety.isSymlink(dangling))
            assertFalse(PathSafety.isSymlink(root.resolve("absent-ordinary.bin")))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun protectsWellKnownTopLevelUserFolders() {
        val root = createTempDirectory("omni-user-root-").toFile()
        val dcim = File(root, "DCIM").apply { mkdirs() }
        val nested = File(dcim, "Trip").apply { mkdirs() }
        try {
            assertFalse(PathSafety.isSafeFolderToDelete(dcim, root))
            assertTrue(PathSafety.isSafeFolderToDelete(nested, root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun allowsOrdinaryChildFolderInsideRoot() {
        val root = createTempDirectory("omni-root-").toFile()
        val child = File(root, "DownloadsToReview").apply { mkdirs() }
        try {
            assertTrue(PathSafety.isSafeFolderToDelete(child, root))
            assertFalse(PathSafety.isSafeFolderToDelete(root, root))
        } finally {
            root.deleteRecursively()
        }
    }
    @Test
    fun appManagedPersistentTrashIsNeverAGeneralCleanupCandidate() {
        val root = createTempDirectory("omni-managed-").toFile()
        try {
            val managed = StorageAccess.safeTrashRoot(root).apply { mkdirs() }
            val payload = File(managed, "payload").apply { writeText("user-data") }

            assertTrue(PathSafety.isDangerousPath(managed))
            assertTrue(PathSafety.isDangerousPath(payload))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsAppManagedPersistentTrash() {
        val root = createTempDirectory("omni-managed-").toFile()
        try {
            val managed = File(root, StorageAccess.APP_MANAGED_DIRECTORY)
            val trash = File(managed, StorageAccess.SAFE_TRASH_DIRECTORY)
            trash.mkdirs()
            assertTrue(PathSafety.isDangerousPath(managed))
            assertTrue(PathSafety.isDangerousPath(trash))
        } finally {
            root.deleteRecursively()
        }
    }

}

