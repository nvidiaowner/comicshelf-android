package com.comicshelf.app.core

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Portable between ComicShelf and sgoucomic; no package names or signing keys in the format. */
object DataBackup {
    private const val FORMAT = "comicshelf-backup/1"
    private val dataFiles = setOf("config.ini", "library.db")
    private val metaFiles = setOf("ehmeta.db", "keys.bin", "keys.version", "meta.json", "match.db", "localstats.bin")
    private val allowed = dataFiles.map { "data/$it" }.toSet() + metaFiles.map { "ehmeta/$it" }

    private fun stageData(files: File) = File(files, "backup-restore/data")
    private fun stageMeta(metadata: File) = File(metadata.parentFile, "backup-restore/ehmeta")
    private fun ready(files: File) = File(files, "backup-restore/ready")
    private fun isModelEntry(name: String) = name.startsWith("data/models/") &&
        '\\' !in name && name.split('/').all { it.isNotEmpty() && it != "." && it != ".." }

    fun export(files: File, metadata: File, scratch: File, output: OutputStream,
               settings: String? = null, models: Map<String, File> = emptyMap(),
               snapshot: (File, File) -> Unit) {
        check(scratch.mkdirs() || scratch.isDirectory) { "无法创建备份临时目录" }
        try {
            ZipOutputStream(output.buffered()).use { zip ->
                zip.setLevel(1)
                fun entry(name: String, write: () -> Unit) {
                    zip.putNextEntry(ZipEntry(name))
                    write()
                    zip.closeEntry()
                }
                entry("backup.version") { zip.write(FORMAT.toByteArray(Charsets.UTF_8)) }
                entry("backup.paths") {
                    zip.write("${files.absolutePath}\n${metadata.parentFile!!.absolutePath}".toByteArray(Charsets.UTF_8))
                }
                val included = mutableListOf<String>()
                for ((prefix, dir, names) in listOf(
                    Triple("data", File(files, "data"), dataFiles),
                    Triple("ehmeta", metadata, metaFiles),
                )) {
                    for (name in names) {
                        val source = File(dir, name)
                        if (!source.isFile) {
                            require(prefix != "data") { "缺少 $name，无法备份" }
                            continue
                        }
                        val content = if (name == "library.db" || name == "match.db") {
                            File(scratch, name).also { snapshot(source, it) }
                        } else source
                        val path = "$prefix/$name"
                        entry(path) {
                            if (name == "config.ini" && settings != null) zip.write(settings.toByteArray(Charsets.UTF_8))
                            else content.inputStream().use { it.copyTo(zip) }
                        }
                        included += path
                    }
                }
                models.forEach { (path, source) ->
                    require(isModelEntry(path)) { "无效的模型备份路径" }
                    entry(path) { source.inputStream().use { it.copyTo(zip) } }
                    included += path
                }
                entry("backup.files") { zip.write(included.joinToString("\n").toByteArray(Charsets.UTF_8)) }
            }
        } finally {
            scratch.deleteRecursively()
        }
    }

    /** Extract and validate completely before publishing the ready marker. Live data is untouched. */
    fun stage(input: InputStream, files: File, metadata: File, validateDatabase: (File) -> Unit) {
        check(!ready(files).exists()) { "已有待应用的备份，请先退出并重新打开应用" }
        val data = stageData(files)
        val meta = stageMeta(metadata)
        data.deleteRecursively()
        meta.deleteRecursively()
        check(data.mkdirs() && meta.mkdirs()) { "无法创建导入临时目录" }
        try {
            var version: String? = null
            var manifest: Set<String>? = null
            var roots: List<String>? = null
            val seen = mutableSetOf<String>()
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(seen.add(entry.name)) { "备份包含重复文件：${entry.name}" }
                    when (entry.name) {
                        "backup.version" -> version = zip.readBytes().toString(Charsets.UTF_8)
                        "backup.paths" -> roots = zip.readBytes().toString(Charsets.UTF_8).lines()
                        "backup.files" -> manifest = zip.readBytes().toString(Charsets.UTF_8).lines().toSet()
                        else -> {
                            require(entry.name in allowed || isModelEntry(entry.name)) { "不是受支持的备份文件：${entry.name}" }
                            val destination = if (entry.name.startsWith("data/")) data else meta
                            val target = File(destination, entry.name.substringAfter('/'))
                            check(target.parentFile!!.mkdirs() || target.parentFile!!.isDirectory) { "无法创建导入目录" }
                            target.outputStream().use { zip.copyTo(it) }
                        }
                    }
                    zip.closeEntry()
                }
            }
            require(version == FORMAT) { "不是受支持的 ComicShelf / sgoucomic 备份" }
            require(manifest == seen - setOf("backup.version", "backup.paths", "backup.files")) { "备份未完成或文件清单不完整" }
            require(dataFiles.all { File(data, it).isFile }) { "备份缺少书库或设置" }
            require(File(meta, "ehmeta.db").exists() == File(meta, "keys.bin").exists()) { "标签数据库不完整" }
            val config = File(data, "config.ini")
            var settings = config.readText(Charsets.UTF_8)
            roots?.let {
                require(it.size == 2 && it.all(String::isNotEmpty)) { "备份路径信息不完整" }
                settings = settings.replace(it[0], files.absolutePath)
                    .replace(it[1], metadata.parentFile!!.absolutePath)
            }
            settings = settings.lineSequence().joinToString("\n") { line ->
                val value = line.substringAfter('=', "")
                if (value.startsWith("@backup-models/")) {
                    val relative = "data/models/" + value.removePrefix("@backup-models/")
                    require(isModelEntry(relative) && File(data, relative.removePrefix("data/")).exists()) { "备份缺少模型文件" }
                    line.substringBefore('=') + "=" + File(files, relative).absolutePath
                } else line
            }
            config.writeText(settings, Charsets.UTF_8)
            (data.listFiles().orEmpty().asList() + meta.listFiles().orEmpty().asList()).filter { it.extension == "db" }
                .forEach(validateDatabase)
            ready(files).writeText(FORMAT, Charsets.UTF_8)
        } catch (e: Exception) {
            data.deleteRecursively()
            meta.deleteRecursively()
            throw e
        }
    }

    /** Called before native/SQLite initialization. Renames stay on each directory's own filesystem. */
    fun applyPending(files: File, metadata: File): Boolean {
        if (!ready(files).exists()) return false
        val targets = listOf(stageData(files) to File(files, "data"), stageMeta(metadata) to metadata)
        try {
            for ((stage, target) in targets) {
                val old = File(target.parentFile, "${target.name}.before-restore")
                if (stage.exists()) {
                    if (target.exists()) {
                        check(!old.exists() && target.renameTo(old)) { "无法保留原数据：${target.name}" }
                    }
                    check(stage.renameTo(target)) { "无法应用备份：${target.name}" }
                } else {
                    // The prior process may have stopped after a successful directory rename.
                    check(target.isDirectory) { "待导入数据丢失：${target.name}" }
                }
            }
        } catch (e: Exception) {
            for ((stage, target) in targets.asReversed()) {
                val old = File(target.parentFile, "${target.name}.before-restore")
                if (old.exists()) {
                    if (!stage.exists() && target.exists()) check(target.renameTo(stage)) { "无法回退导入" }
                    check(old.renameTo(target)) { "无法恢复原数据" }
                }
            }
            throw e
        }
        targets.forEach { (_, target) ->
            check(File(target.parentFile, "${target.name}.before-restore").deleteRecursively()) { "无法清理导入前的数据副本" }
        }
        check(ready(files).delete()) { "无法完成导入" }
        return true
    }
}
