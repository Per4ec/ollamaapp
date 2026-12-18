package io.zephyr.local.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RagIndexTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun engine(name: String = "rag_index.json"): RagEngine =
        RagEngine(File(tmp.root, name))

    private fun write(root: File, path: String, text: String): File {
        val file = File(root, path)
        file.parentFile?.mkdirs()
        file.writeText(text)
        return file
    }

    @Test
    fun indexesTextAndMarkdownWithGuestPaths() {
        val root = tmp.newFolder("ws")
        write(root, "notes.txt", "Kotlin coroutines make asynchronous code readable.")
        write(root, "docs/guide.md", "# Guide\n\nМодель машинного обучения работает локально.")

        val index = engine()
        val stats = index.refresh(root)

        assertEquals(2, stats.files)
        assertTrue(stats.chunks >= 2)
        assertTrue(stats.bytes > 0)
        assertTrue(stats.updatedAt > 0)

        val english = index.search("coroutines")
        assertEquals(1, english.size)
        assertEquals("/workspace/notes.txt", english[0].path)
        assertTrue(english[0].snippet.contains("coroutines", ignoreCase = true))

        val russian = index.search("модели")
        assertEquals("/workspace/docs/guide.md", russian.first().path)
    }

    @Test
    fun skipsBinaryHiddenOversizedAndBuildFolders() {
        val root = tmp.newFolder("ws")
        write(root, "ok.txt", "visible text about search")
        write(root, ".hidden.txt", "hidden text")
        write(root, ".secret/inside.md", "hidden directory text")
        write(root, "node_modules/pkg/readme.md", "dependency documentation")
        write(root, "build/out.md", "build output")
        write(root, "big.md", "x".repeat(600 * 1024))
        File(root, "binary.txt").writeBytes(byteArrayOf(0, 0, 0, 1, 2, 3, 0, 0))

        val index = engine()
        val stats = index.refresh(root)

        assertEquals(1, stats.files)
        assertTrue(index.search("visible").isNotEmpty())
        assertTrue(index.search("hidden").isEmpty())
        assertTrue(index.search("dependency").isEmpty())
        assertTrue(index.search("build").isEmpty())
        assertTrue(index.search("binary").isEmpty())
    }

    @Test
    fun chunksStayBoundedAndOverlapAtLineBoundaries() {
        val text = (1..120).joinToString("\n") {
            "Строка $it: модель машинного обучения и поиск по файлам."
        }
        val chunks = chunkRagText(text)

        assertTrue("expected several chunks, got ${chunks.size}", chunks.size >= 3)
        assertTrue(chunks.all { it.isNotBlank() })
        assertTrue(chunks.all { it.length <= 1100 })

        val overlapFound = chunks.zipWithNext().any { (first, second) ->
            val firstLines = first.split('\n').filter { it.isNotBlank() }
            val secondFirst = second.split('\n').firstOrNull { it.isNotBlank() }
            secondFirst != null && firstLines.takeLast(3).contains(secondFirst)
        }
        assertTrue("adjacent chunks should overlap", overlapFound)
    }

    @Test
    fun splitsASingleVeryLongLine() {
        val parts = chunkRagText("word ".repeat(1000))
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 1100 })
        assertTrue(parts.all { it.isNotBlank() })

        val firstWords = parts[0].split(' ').filter { it.isNotBlank() }.toSet()
        val secondStart = parts[1].split(' ').filter { it.isNotBlank() }.take(4)
        assertTrue(secondStart.isNotEmpty() && secondStart.all { it in firstWords })
    }

    @Test
    fun russianMorphologyAndRanking() {
        val root = tmp.newFolder("ws")
        write(
            root,
            "one.md",
            "Модель описана кратко. Здесь есть модели и ещё раз модели."
        )
        write(
            root,
            "two.md",
            "Модели машинного обучения. Другие темы: кулинария, спорт, погода, музыка, путешествия."
        )

        val index = engine()
        index.refresh(root)

        val hits = index.search("модели", 5)
        assertTrue(hits.isNotEmpty())
        assertEquals("/workspace/one.md", hits[0].path)
        assertTrue(hits.all { it.score > 0.0 })
    }

    @Test
    fun englishPhraseAndTermRanking() {
        val root = tmp.newFolder("ws")
        write(
            root,
            "a.md",
            "Kotlin coroutines are lightweight. Kotlin coroutines simplify async code. " +
                "Coroutines, coroutines, coroutines."
        )
        write(root, "b.md", "Python is a language. Data analysis with pandas.")
        write(root, "c.md", "Coroutine basics and coroutines in Kotlin.")

        val index = engine()
        index.refresh(root)

        val hits = index.search("kotlin coroutines", 5)
        assertTrue(hits.size >= 2)
        assertEquals("/workspace/a.md", hits[0].path)
        assertTrue(hits.all { it.score > 0.0 })
    }

    @Test
    fun titleAndPathGiveASmallBonus() {
        val root = tmp.newFolder("ws")
        write(root, "zguide.md", "Инструкция guide по настройке.")
        write(root, "aother.md", "Инструкция guide по настройке.")

        val index = engine()
        index.refresh(root)

        val hits = index.search("guide", 5)
        assertEquals(2, hits.size)
        assertEquals("/workspace/zguide.md", hits[0].path)
    }

    @Test
    fun snippetIsShortAndContainsTheMatch() {
        val root = tmp.newFolder("ws")
        val filler = "Введение. ".repeat(100)
        write(
            root,
            "doc.md",
            filler + "Здесь описана модель машинного обучения. " + "Продолжение. ".repeat(100)
        )

        val index = engine()
        index.refresh(root)

        val hit = index.search("модель").first()
        assertTrue(hit.snippet.contains("модел", ignoreCase = true))
        assertTrue("snippet too long: ${hit.snippet.length}", hit.snippet.length <= 360)
    }

    @Test
    fun incrementalRefreshReindexesChangedAndDropsDeleted() {
        val root = tmp.newFolder("ws")
        val a = write(root, "a.txt", "alpha unique token")
        write(root, "b.txt", "bravo unique token")

        val index = engine()
        index.refresh(root)
        assertTrue(index.search("alpha").isNotEmpty())
        assertTrue(index.search("bravo").isNotEmpty())

        a.writeText("charlie unique token")
        a.setLastModified(System.currentTimeMillis() + 2000L)
        File(root, "b.txt").delete()

        val stats = index.refresh(root)
        assertEquals(1, stats.files)
        assertTrue(index.search("alpha").isEmpty())
        assertTrue(index.search("charlie").isNotEmpty())
        assertTrue(index.search("bravo").isEmpty())
    }

    @Test
    fun unchangedFileIsNotReindexed() {
        val root = tmp.newFolder("ws")
        val file = write(root, "a.txt", "alpha token")
        val oldMtime = file.lastModified()

        val index = engine()
        index.refresh(root)

        file.writeText("bravo token")
        file.setLastModified(oldMtime)
        index.refresh(root)

        assertTrue(index.search("alpha").isNotEmpty())
        assertTrue(index.search("bravo").isEmpty())
    }

    @Test
    fun persistsAndReloadsIndex() {
        val root = tmp.newFolder("ws")
        write(root, "notes.md", "Модель и поиск по файлам")
        val indexFile = File(tmp.root, "rag_index.json")

        val first = RagEngine(indexFile)
        val stats = first.refresh(root)
        assertTrue(indexFile.isFile)
        assertTrue(indexFile.length() > 0)

        val second = RagEngine(indexFile)
        val reloaded = second.stats()
        assertEquals(stats.files, reloaded.files)
        assertEquals(stats.chunks, reloaded.chunks)
        assertEquals(stats.bytes, reloaded.bytes)
        assertEquals(stats.updatedAt, reloaded.updatedAt)
        assertEquals("/workspace/notes.md", second.search("модели").first().path)
    }

    @Test
    fun recoversFromCorruptIndex() {
        val root = tmp.newFolder("ws")
        write(root, "a.txt", "alpha searchable text")
        val indexFile = File(tmp.root, "rag_index.json")
        indexFile.writeText("{ this is not valid json")

        val index = RagEngine(indexFile)
        assertTrue(index.search("alpha").isEmpty())
        assertEquals(0, index.stats().files)

        val stats = index.refresh(root)
        assertEquals(1, stats.files)
        assertTrue(index.search("alpha").isNotEmpty())
        assertTrue(indexFile.readText().trimStart().startsWith("{"))
    }

    @Test
    fun formatsHitsAndTruncatesToBudget() {
        val index = engine()
        val hits = (1..20).map { i ->
            RagHit(
                path = "/workspace/file$i.md",
                chunkIndex = i - 1,
                score = 10.0 - i,
                snippet = "фрагмент ".repeat(60),
                title = "file$i"
            )
        }

        val text = index.formatForTool(hits)
        assertTrue(text.length <= 4000)
        assertTrue(text.startsWith("[1] /workspace/file1.md"))
        assertTrue(text.contains("(фрагмент 1, score"))
        assertTrue(text.contains("score"))
        assertTrue(text.endsWith("…") || text.length <= 4000)

        val empty = index.formatForTool(emptyList())
        assertTrue(empty.contains("Ничего не найдено"))
    }

    @Test
    fun indexesExtensionlessTextAndFallsBackToLatin1() {
        val root = tmp.newFolder("ws")
        write(root, "README", "Lumen offline search")
        File(root, "latin.txt").writeBytes("café résumé".toByteArray(Charsets.ISO_8859_1))

        val index = engine()
        val stats = index.refresh(root)

        assertEquals(2, stats.files)
        assertTrue(index.search("offline").isNotEmpty())
        assertTrue(index.search("café").isNotEmpty())
    }

    @Test
    fun reportsProgress() {
        val root = tmp.newFolder("ws")
        repeat(5) { i -> write(root, "f$i.txt", "text $i") }

        val index = engine()
        var done = -1
        var total = -1
        index.refresh(root) { d, t ->
            done = d
            total = t
        }

        assertEquals(5, total)
        assertEquals(5, done)
    }

    @Test
    fun clearRemovesIndexAndFile() {
        val root = tmp.newFolder("ws")
        write(root, "a.txt", "alpha text")
        val indexFile = File(tmp.root, "rag_index.json")

        val index = RagEngine(indexFile)
        index.refresh(root)
        assertTrue(indexFile.isFile)
        assertTrue(index.search("alpha").isNotEmpty())

        index.clear()
        assertFalse(indexFile.exists())
        assertEquals(0, index.stats().files)
        assertTrue(index.search("alpha").isEmpty())
    }
}
