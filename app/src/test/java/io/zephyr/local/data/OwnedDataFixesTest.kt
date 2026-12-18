package io.zephyr.local.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OwnedDataFixesTest {

    @Test
    fun workspaceDirRejectsTraversalAndSymlinkEscape() {
        val root = Files.createTempDirectory("lumen-workspace").toFile()
        val outside = Files.createTempDirectory("lumen-outside").toFile()
        try {
            val base = root.canonicalFile
            assertEquals(base, Folders.workspaceDirFor(root, "/workspace"))
            assertEquals(base, Folders.workspaceDirFor(root, "/workspace/../etc"))
            assertEquals(base, Folders.workspaceDirFor(root, "projects/../../etc"))
            assertEquals(base, Folders.workspaceDirFor(root, ".."))

            val nested = Folders.workspaceDirFor(root, "/workspace/projects/notes")
            assertEquals(File(base, "projects/notes"), nested)
            assertTrue(nested.isDirectory)

            val relative = Folders.workspaceDirFor(root, "projects")
            assertEquals(File(base, "projects"), relative)

            val link = File(root, "escape")
            Files.createSymbolicLink(link.toPath(), outside.toPath())
            assertEquals(base, Folders.workspaceDirFor(root, "/workspace/escape/sub"))
            assertFalse(File(outside, "sub").exists())
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun guestPathUsesCanonicalContainment() {
        val root = Files.createTempDirectory("lumen-rootfs").toFile()
        val sibling = File(root.parentFile, root.name + "2").apply { mkdirs() }
        val outside = Files.createTempDirectory("lumen-other").toFile()
        try {
            val inside = File(root, "workspace/notes.txt").apply {
                parentFile?.mkdirs()
                writeText("ok")
            }
            assertEquals("/workspace/notes.txt", Workspace.guestPathFor(root, inside))
            assertEquals("/", Workspace.guestPathFor(root, root))

            val siblingFile = File(sibling, "x.gguf").apply { writeText("x") }
            assertNull(Workspace.guestPathFor(root, siblingFile))

            val target = File(outside, "secret.txt").apply { writeText("secret") }
            val link = File(root, "link")
            Files.createSymbolicLink(link.toPath(), target.toPath())
            assertNull(Workspace.guestPathFor(root, link))

            val missingOutside = File(root, "link-dir").toPath()
            Files.createSymbolicLink(missingOutside, outside.toPath())
            assertNull(Workspace.guestPathFor(root, File(root, "link-dir/child")))
        } finally {
            root.deleteRecursively()
            sibling.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun modelCatalogDoesNotDefaultUnknownQuantToQ4KM() {
        val spec = ModelCatalog.starter
        assertFalse(spec.hasQuant("definitely-not-a-quant"))
        assertFalse(spec.hasQuant(""))
        assertFalse(spec.hasQuant("   "))
        assertEquals(spec.sizeBytes, spec.sizeAt("definitely-not-a-quant"))
        assertEquals(spec.file, spec.fileAt("definitely-not-a-quant"))
        assertTrue(spec.linkAt("definitely-not-a-quant").endsWith("/${spec.file}"))
        assertSame(spec, spec.withQuant("definitely-not-a-quant"))
        assertNull(VerifiedQuants.find(spec.id, "definitely-not-a-quant"))

        assertTrue(spec.hasQuant("q4_k_m"))
        assertTrue(spec.hasQuant(" Q4_K_M "))
        val same = spec.withQuant(" q4_k_m ")
        assertSame(spec, same)
        assertEquals(spec.sha256, same.sha256)

        val other = spec.quantOptions.first { it.label != "Q4_K_M" }
        val derived = spec.withQuant(other.label.lowercase())
        assertEquals(other.label, derived.quant)
        assertEquals(other.file, derived.file)
        assertEquals(other.sizeBytes, derived.sizeBytes)
        assertEquals("", derived.sha256)
        assertTrue(derived.hasQuant(other.label))
    }

    @Test
    fun normalizeWorkspacePathStaysInsideWorkspace() {
        assertEquals("/workspace", normalizeWorkspacePath(null))
        assertEquals("/workspace", normalizeWorkspacePath(""))
        assertEquals("/workspace", normalizeWorkspacePath("/workspace"))
        assertEquals("/workspace", normalizeWorkspacePath("workspace"))
        assertEquals("/workspace/projects/notes", normalizeWorkspacePath("/workspace/projects/notes"))
        assertEquals("/workspace/projects/notes", normalizeWorkspacePath("projects//notes/"))
        assertEquals("/workspace/etc", normalizeWorkspacePath("/workspace/../etc"))
        assertEquals("/workspace/etc", normalizeWorkspacePath("/workspace2/../etc"))
        assertEquals("/workspace/etc", normalizeWorkspacePath("../../etc"))
        assertEquals("/workspace/workspace", normalizeWorkspacePath("/workspace/workspace"))
        assertFalse(normalizeWorkspacePath("/workspace/../etc").contains(".."))
    }

    @Test
    fun chatSessionFileRejectsTraversalAndUsesSafePaths() {
        val dir = Files.createTempDirectory("lumen-chats").toFile()
        val outside = Files.createTempDirectory("lumen-chat-outside").toFile()
        try {
            val valid = chatSessionFile(dir, "chat-123")
            assertNotNull(valid)
            assertEquals("chat-123.json", valid!!.name)
            assertEquals(dir.canonicalFile, valid.parentFile)

            assertNull(chatSessionFile(dir, ""))
            assertNull(chatSessionFile(dir, "."))
            assertNull(chatSessionFile(dir, ".."))
            assertNull(chatSessionFile(dir, "../escape"))
            assertNull(chatSessionFile(dir, "sub/escape"))
            assertNull(chatSessionFile(dir, "sub\\escape"))
            assertNull(chatSessionFile(dir, "bad\u0000id"))

            val target = File(outside, "target.json").apply { writeText("{}") }
            val link = File(dir, "linked.json")
            Files.createSymbolicLink(link.toPath(), target.toPath())
            assertNull(chatSessionFile(dir, "linked"))
            assertTrue(target.isFile)
        } finally {
            dir.deleteRecursively()
            outside.deleteRecursively()
        }
    }
}
