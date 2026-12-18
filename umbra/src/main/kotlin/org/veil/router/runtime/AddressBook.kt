package org.veil.router.runtime

import org.veil.router.config.TunnelSpec
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Applies local name mappings to i2pd's address book index while tracking which
 * entries Umbra owns, so removing a mapping never deletes subscription entries.
 */
object AddressBook {
    private fun read(file: File): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        if (!file.exists()) return map
        if (file.length() > 16L * 1024 * 1024) throw IOException("Address book too large")
        file.forEachLine(StandardCharsets.UTF_8) { line ->
            if (line.isEmpty()) return@forEachLine
            val n = line.indexOf(',')
            if (n < 1 || n == line.length - 1 || map.putIfAbsent(line.substring(0, n), line.substring(n + 1)) != null) {
                throw IOException("Invalid address book index")
            }
        }
        return map
    }

    private fun write(file: File, values: Map<String, String>) {
        val tmp = File.createTempFile("umbra-book-", ".tmp", file.parentFile)
        try {
            FileOutputStream(tmp).use { out ->
                for ((k, v) in values) out.write("$k,$v\n".toByteArray(StandardCharsets.UTF_8))
                out.fd.sync()
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    fun apply(dir: File, entries: String) {
        val index = File(dir, "addresses.csv")
        val ownedFile = File(dir, "umbra-managed.csv")
        if (entries.isBlank() && !ownedFile.exists()) return
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create address book directory")
        val desired = TunnelSpec.mappings(entries)
        val existing = read(index)
        val owned = read(ownedFile)
        for ((k, v) in owned) existing.remove(k, v)
        val added = LinkedHashMap<String, String>()
        for ((k, v) in desired) {
            val current = existing[k]
            if (current != null && current != v) throw IOException("Local name $k conflicts with an existing entry")
            if (current == null) {
                existing[k] = v
                added[k] = v
            }
        }
        write(ownedFile, owned + added)
        write(index, existing)
        write(ownedFile, added)
    }
}
