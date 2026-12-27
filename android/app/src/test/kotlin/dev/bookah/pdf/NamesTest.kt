package dev.bookah.pdf

import dev.bookah.pdf.data.Names
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NamesTest {
    @Test fun ordinaryAndGreekNamesStay() {
        assertEquals("Λογαριασμός ρεύματος.pdf", Names.safe("Λογαριασμός ρεύματος.pdf"))
        assertEquals("REPORT.pdf", Names.safe("REPORT.PDF"))
        assertEquals("scan.pdf", Names.safe("scan"))
    }

    @Test fun emptyNamesGetOne() { for (n in listOf(null, "", "  ", ".pdf", "...")) assertEquals("Document.pdf", Names.safe(n)) }

    @Test fun aNameNeverLeavesItsFolder() {
        for (n in listOf("../../etc/passwd", "a/b.pdf", "..\\x.pdf", "a:b?.pdf", "a\nb.pdf")) {
            val s = Names.safe(n)
            assertFalse(s, s.any { it in "/\\:?\n" } || s.startsWith("."))
        }
    }

    @Test fun longGreekNamesFitInBytes() {
        val s = Names.safe("Ω".repeat(400) + ".pdf")
        assertTrue(s.endsWith("Ω.pdf")); assertTrue(Names.numbered(s, 200).toByteArray().size <= 255)
        assertFalse(Names.safe("😀".repeat(100)).contains('?'))
    }

    @Test fun numbers() { assertEquals(listOf("a.pdf", "a (1).pdf", "a (2).pdf"), (0..2).map { Names.numbered("a.pdf", it) }) }
}
