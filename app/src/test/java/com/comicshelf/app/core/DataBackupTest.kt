package com.comicshelf.app.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DataBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun write(root: File, path: String, text: String) = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
    }

    private fun archive(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray()); zip.closeEntry()
            }
        }
    }.toByteArray()

    @Test fun roundTripReplacesDataAndKeepsCacheOutOfTheBackup() {
        val source = tmp.newFolder("source")
        val metadata = tmp.newFolder("source-meta")
        write(source, "data/config.ini", "reader_fullscreen=true")
        write(source, "data/library.db", "new library")
        write(source, "data/covers/cover.webp", "cache")
        write(source, "data/smbcache/book.rar", "cache")
        write(metadata, "ehmeta.db", "metadata")
        write(metadata, "keys.bin", "keys")
        write(metadata, "match.db", "matches")
        val output = ByteArrayOutputStream()
        var snapshots = 0
        DataBackup.export(source, metadata, File(source, "scratch"), output) { a, b ->
            snapshots++; a.copyTo(b)
        }
        assertEquals(2, snapshots)
        val target = tmp.newFolder("target")
        val targetMeta = File(tmp.newFolder("target-external"), "ehmeta")
        write(target, "data/library.db", "old library")
        write(targetMeta, "old.file", "old")
        val validated = mutableListOf<String>()
        DataBackup.stage(ByteArrayInputStream(output.toByteArray()), target, targetMeta) { validated += it.name }
        assertEquals("old library", File(target, "data/library.db").readText())
        assertEquals(setOf("library.db", "ehmeta.db", "match.db"), validated.toSet())
        assertTrue(DataBackup.applyPending(target, targetMeta))
        assertEquals("new library", File(target, "data/library.db").readText())
        assertEquals("metadata", File(targetMeta, "ehmeta.db").readText())
        assertFalse(File(target, "data/covers").exists())
        assertFalse(File(targetMeta, "old.file").exists())
        assertFalse(DataBackup.applyPending(target, targetMeta))
    }

    @Test fun rejectsPathsOutsideTheFormatWithoutChangingLiveData() {
        val target = tmp.newFolder()
        val meta = File(tmp.newFolder(), "ehmeta")
        write(target, "data/library.db", "keep")
        val bad = archive("backup.version" to "comicshelf-backup/1", "../outside" to "bad")
        assertThrows(IllegalArgumentException::class.java) {
            DataBackup.stage(ByteArrayInputStream(bad), target, meta) {}
        }
        assertEquals("keep", File(target, "data/library.db").readText())
        assertFalse(DataBackup.applyPending(target, meta))
    }

    @Test fun preservesSharedPathsAndReconnectsPortableModelsAndPrivateDirectories() {
        val source = tmp.newFolder("source")
        val sourceMeta = File(tmp.newFolder("source-external"), "ehmeta").apply { mkdirs() }
        val target = tmp.newFolder("target")
        val targetMeta = File(tmp.newFolder("target-external"), "ehmeta")
        write(source, "data/config.ini", "config")
        write(source, "data/library.db", "database")
        val model = write(source, "selected.gguf", "model bytes")
        val config = "llm_local_path=@backup-models/llm/model.gguf\n" +
            "shared=/sdcard/ComicShelfModels/model.gguf\n" +
            "private=${source.absolutePath}/data/other\n" +
            "eh_data_dir=${sourceMeta.absolutePath}"
        val out = ByteArrayOutputStream()
        DataBackup.export(source, sourceMeta, File(source, "scratch"), out,
                          settings = config, models = mapOf("data/models/llm/model.gguf" to model)) { a, b -> a.copyTo(b) }
        DataBackup.stage(ByteArrayInputStream(out.toByteArray()), target, targetMeta) {}
        DataBackup.applyPending(target, targetMeta)
        val restored = File(target, "data/config.ini").readText()
        assertTrue(restored.contains("llm_local_path=${File(target, "data/models/llm/model.gguf").absolutePath}"))
        assertTrue(restored.contains("shared=/sdcard/ComicShelfModels/model.gguf"))
        assertTrue(restored.contains("private=${target.absolutePath}/data/other"))
        assertTrue(restored.contains("eh_data_dir=${targetMeta.absolutePath}"))
        assertEquals("model bytes", File(target, "data/models/llm/model.gguf").readText())
    }

    @Test fun incompleteOrInvalidDatabasesNeverBecomePendingRestores() {
        val target = tmp.newFolder()
        val meta = File(tmp.newFolder(), "ehmeta")
        val entries = arrayOf("backup.version" to "comicshelf-backup/1", "data/config.ini" to "config", "data/library.db" to "db")
        assertThrows(IllegalArgumentException::class.java) {
            DataBackup.stage(ByteArrayInputStream(archive(*entries)), target, meta) {}
        }
        assertThrows(IllegalStateException::class.java) {
            DataBackup.stage(ByteArrayInputStream(archive(*entries, "backup.files" to "data/config.ini\ndata/library.db")), target, meta) {
                error("invalid database")
            }
        }
        assertFalse(DataBackup.applyPending(target, meta))
    }

    @Test fun interruptedDirectorySwapFinishesBeforeTheNextStartup() {
        val target = tmp.newFolder()
        val external = tmp.newFolder()
        val meta = File(external, "ehmeta")
        write(target, "data.before-restore/library.db", "old")
        write(target, "data/library.db", "restored")
        write(target, "backup-restore/ready", "comicshelf-backup/1")
        write(external, "backup-restore/ehmeta/keys.bin", "new keys")
        write(meta, "keys.bin", "old keys")
        assertTrue(DataBackup.applyPending(target, meta))
        assertEquals("restored", File(target, "data/library.db").readText())
        assertEquals("new keys", File(meta, "keys.bin").readText())
        assertFalse(File(target, "data.before-restore").exists())
    }
}
