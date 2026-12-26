package app.leaf.viewer.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReleaseTest {
    // SHA-256 of "abc".
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private fun text(code: String = "10200", name: String = "1.2.0", size: String = "3", sha: String = hash) =
        "versionCode=$code\nversionName=$name\nsize=$size\nsha256=$sha\n"

    @Test fun `reads a release`() {
        val r = Release.parse(text())!!
        assertEquals(10200, r.versionCode)
        assertEquals("https://github.com/tanvirCF/leaf/releases/download/v1.2.0/Leaf-1.2.0.apk", r.url)
    }

    @Test fun `rejects anything malformed`() {
        for (bad in listOf("", "<html>Not found</html>", "\\u00zz", text(code = "x"), text(name = "../../evil"), text(size = "0"), text(size = "999999999999"), text(sha = "abc"))) {
            assertNull(bad, Release.parse(bad))
        }
    }

    @Test fun `checks size and hash`() {
        val file = File.createTempFile("leaf", ".apk").apply { deleteOnExit() }
        val r = Release.parse(text())!!
        file.writeText("abc"); assertTrue(r.matches(file))
        file.writeText("abd"); assertFalse(r.matches(file))
        file.writeText("abcd"); assertFalse(r.matches(file))
        file.delete(); assertFalse(r.matches(file))
    }
}
