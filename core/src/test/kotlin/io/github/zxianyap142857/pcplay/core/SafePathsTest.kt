package io.github.zxianyap142857.pcplay.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SafePathsTest {
    private val root: File = Files.createTempDirectory("pcplay-test").toFile()

    @Test fun normalEntry() {
        val f = SafePaths.resolveArchiveEntry(root, "game/data.xp3")
        assertNotNull(f)
        assertEquals(File(File(root, "game"), "data.xp3").path, f!!.path)
    }

    @Test fun japaneseNamesKept() {
        val f = SafePaths.resolveArchiveEntry(root, "ゲーム/セーブ.dat")
        assertEquals("セーブ.dat", f!!.name)
    }

    @Test fun zipSlipParentBlocked() = assertNull(SafePaths.resolveArchiveEntry(root, "../evil.sh"))
    @Test fun zipSlipNestedBlocked() = assertNull(SafePaths.resolveArchiveEntry(root, "game/../../evil.sh"))
    @Test fun backslashSlipBlocked() = assertNull(SafePaths.resolveArchiveEntry(root, "..\\..\\evil.sh"))
    @Test fun absoluteBlocked() = assertNull(SafePaths.resolveArchiveEntry(root, "/data/data/x/evil"))
    @Test fun driveLetterBlocked() = assertNull(SafePaths.resolveArchiveEntry(root, "C:\\Windows\\evil.dll"))
    @Test fun nullByteBlocked() = assertNull(SafePaths.resolveArchiveEntry(root, "a\u0000.txt"))
    @Test fun dotsOnlyBlocked() = assertNull(SafePaths.resolveArchiveEntry(root, "game/.../x"))
    @Test fun emptyBlocked() = assertNull(SafePaths.resolveArchiveEntry(root, "/"))

    @Test fun currentDirIgnored() {
        val f = SafePaths.resolveArchiveEntry(root, "./game/./a.txt")
        assertEquals(File(File(root, "game"), "a.txt").path, f!!.path)
    }

    @Test fun segmentStripsBadChars() = assertEquals("a_b_c", SafePaths.sanitizeSegment("a:b*c"))
    @Test fun segmentReserved() = assertEquals("_CON.txt", SafePaths.sanitizeSegment("CON.txt"))
    @Test fun segmentLength() = assertTrue(SafePaths.sanitizeSegment("x".repeat(500))!!.length <= SafePaths.MAX_SEGMENT_CHARS)
    @Test fun segmentControlChars() = assertEquals("ab", SafePaths.sanitizeSegment("a\u0001b"))

    @Test fun textSanitizer() {
        assertEquals("Hello world", TextSanitizer.clean("Hello\u202E\nworld\u0007", 100))
        assertEquals(5, TextSanitizer.clean("abcdefgh", 5).length)
    }
}
