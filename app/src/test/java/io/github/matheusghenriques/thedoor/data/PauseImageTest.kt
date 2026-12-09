package io.github.matheusghenriques.thedoor.data

import io.github.matheusghenriques.thedoor.ui.screen.PAUSE_IMAGE_FILE_NAME
import io.github.matheusghenriques.thedoor.ui.screen.resolvePauseImageFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import java.io.File
import org.junit.Test

/**
 * The pause image is a private FILE, identified by a single app-generated name.
 * A corrupt DataStore value must never become a path, and only the exact stored
 * name resolves — these are plain JVM tests over the pure resolution rule.
 */
class PauseImageTest {

    private val filesDir = File("/data/user/0/io.github.matheusghenriques.thedoor/files")

    @Test
    fun `blank name has no file`() {
        assertNull(resolvePauseImageFile(filesDir, ""))
        assertNull(resolvePauseImageFile(filesDir, "   "))
    }

    @Test
    fun `the stored name resolves inside files dir`() {
        val file = resolvePauseImageFile(filesDir, PAUSE_IMAGE_FILE_NAME)
        assertEquals(File(filesDir, PAUSE_IMAGE_FILE_NAME), file)
    }

    @Test
    fun `any other name never resolves`() {
        // Path traversal or a corrupted value must not point anywhere real.
        assertNull(resolvePauseImageFile(filesDir, "pause_image.jpg/../app_preferences"))
        assertNull(resolvePauseImageFile(filesDir, "shared_prefs/pin_secure_prefs.xml"))
        assertNull(resolvePauseImageFile(filesDir, "other.jpg"))
        assertNull(resolvePauseImageFile(filesDir, "content://media/external/images/42"))
    }
}