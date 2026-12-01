package com.hereliesaz.ideaz.platform

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EncryptedFileCredentialStoreTest {

    private fun tempDir(): File = Files.createTempDirectory("ideaz-store").toFile().apply { deleteOnExit() }

    @Test
    fun roundTrips() {
        val dir = tempDir()
        val store = EncryptedFileCredentialStore(File(dir, "s.enc"), File(dir, "s.key"))
        store.put("k", "value")
        assertEquals("value", EncryptedFileCredentialStore(File(dir, "s.enc"), File(dir, "s.key")).get("k"))
    }

    @Test
    fun regeneratedKeyFileReadsAsNullInsteadOfThrowing() {
        val dir = tempDir()
        val data = File(dir, "s.enc")
        val key = File(dir, "s.key")
        EncryptedFileCredentialStore(data, key).put("k", "value")
        key.delete()
        assertNull(EncryptedFileCredentialStore(data, key).get("k"))
    }

    @Test
    fun corruptEntryReadsAsNull() {
        val dir = tempDir()
        val data = File(dir, "s.enc")
        data.writeText("""{"k":"not base64!"}""")
        assertNull(EncryptedFileCredentialStore(data, File(dir, "s.key")).get("k"))
    }

    @Test
    fun filesAreOwnerOnly() {
        val dir = tempDir()
        val data = File(dir, "s.enc")
        EncryptedFileCredentialStore(data, File(dir, "s.key")).put("k", "v")
        if (Files.getFileStore(data.toPath()).supportsFileAttributeView("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(data.toPath())))
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(File(dir, "s.key").toPath())))
        }
    }
}
