package dev.bookah.pdf

import dev.bookah.pdf.data.Library
import dev.bookah.pdf.data.NotAPdfException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

class LibraryTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1000L
    private fun lib(count: Int = 40, bytes: Long = 1_000_000) = Library(File(tmp.root, "docs"), count, bytes) { clock++ }
    private fun pdf(text: String) = "%PDF-1.7 $text".byteInputStream()
    private fun files() = File(tmp.root, "docs").list()!!.filter { it.endsWith(".pdf") || it.endsWith(".part") }

    @Test fun aPdfIsKeptAndFoundAfterARestart() {
        val d = lib().add(pdf("one"), "Ένα.pdf")
        lib().setPage(d.id, 7)
        val again = lib()
        assertEquals("Ένα.pdf", again.docs.value.single().name)
        assertEquals(7, again.docs.value.single().page)
        assertEquals("%PDF-1.7 one", again.file(d.id).readText())
    }

    @Test fun theSameFileAgainIsOneEntryOnTopAndKeepsItsPage() {
        val l = lib()
        val a = l.add(pdf("a"), "a.pdf"); l.setPage(a.id, 3); l.add(pdf("b"), "b.pdf")
        l.add(pdf("a"), "renamed.pdf")
        assertEquals(listOf("renamed.pdf" to 3, "b.pdf" to 0), l.docs.value.map { it.name to it.page })
    }

    @Test fun somethingElseIsRefusedAndLeavesNothing() {
        val l = lib()
        assertTrue(runCatching { l.add("<html>".byteInputStream(), "x.pdf") }.exceptionOrNull() is NotAPdfException)
        assertTrue(runCatching { l.add("".byteInputStream(), "x.pdf") }.exceptionOrNull() is NotAPdfException)
        val broken = object : InputStream() { var n = 0; override fun read(): Int { if (n++ > 20) throw IOException("gone"); return '%'.code } }
        assertTrue(runCatching { l.add(broken, "x.pdf") }.isFailure)
        assertEquals(emptyList<String>(), files())
    }

    @Test fun oldCopiesGoButNeverOneThatWaitsForNextcloud() {
        val l = lib(count = 6)
        val first = l.add(pdf("0"), "0.pdf")
        repeat(10) { l.add(pdf("n$it"), "n$it.pdf", keep = setOf(first.id)) }
        assertTrue(l.file(first.id).exists())
        assertEquals(7, l.docs.value.size); assertEquals(7, files().size)
    }

    @Test fun bigFilesCountToo() {
        val l = lib(bytes = 100)
        repeat(9) { l.add(pdf("$it".repeat(50)), "$it.pdf") }
        assertEquals(5, files().size)
    }

    @Test fun aDamagedListIsNotACrash() {
        val d = lib().add(pdf("a"), "a.pdf")
        File(tmp.root, "docs/recent.json").writeText("[{")
        assertEquals(0, lib().docs.value.size)
        lib().remove(d.id); assertFalse(lib().file(d.id).exists())
    }
}
