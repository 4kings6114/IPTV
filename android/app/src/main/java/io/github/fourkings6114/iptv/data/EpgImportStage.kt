package io.github.fourkings6114.iptv.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Network reads and XML parsing finish before the caller opens a SQLite write transaction. */
internal object EpgImportStage {
    private val activeFiles = java.util.Collections.synchronizedSet(HashSet<String>())
    private const val MAX_STAGE_BYTES = 256L * 1024 * 1024
    private const val MAX_FIELD_BYTES = 16 * 1024 * 1024

    fun <T> prepare(
        input: InputStream,
        directory: File?,
        nowMs: Long,
        checkpoint: () -> Unit = {},
        consume: (batches: ((List<EpgProgramme>) -> Unit) -> Unit) -> T,
    ): T = prepareAll(listOf(input), directory, nowMs, checkpoint, consume)

    fun <T> prepareAll(
        inputs: List<InputStream>,
        directory: File?,
        nowMs: Long,
        checkpoint: () -> Unit = {},
        consume: (batches: ((List<EpgProgramme>) -> Unit) -> Unit) -> T,
    ): T {
        val stageDirectory = directory?.let { File(it, "epg-staging") }
        if (stageDirectory != null && !stageDirectory.isDirectory && !stageDirectory.mkdirs()) {
            throw IOException("Cannot create EPG staging directory")
        }
        // Recover disk space after a process kill; never touch recent or active imports.
        stageDirectory?.listFiles()?.forEach { stale ->
            if (stale.name.startsWith("epg-import-") && stale.name.endsWith(".stage") &&
                stale.absolutePath !in activeFiles &&
                System.currentTimeMillis() - stale.lastModified() > 24L * 3_600_000L) stale.delete()
        }
        val file = File.createTempFile("epg-import-", ".stage", stageDirectory)
        activeFiles.add(file.absolutePath)
        try {
            var size = 0L
            DataOutputStream(file.outputStream().buffered(64 * 1024)).use { output ->
                fun text(value: String) {
                    val bytes = value.toByteArray(Charsets.UTF_8)
                    if (bytes.size > MAX_FIELD_BYTES) throw IOException("EPG field too large")
                    size += 4L + bytes.size
                    if (size > MAX_STAGE_BYTES) throw IOException("EPG staging limit exceeded")
                    output.writeInt(bytes.size)
                    output.write(bytes)
                }
                for (input in inputs) {
                    val checkedInput = object : java.io.FilterInputStream(input) {
                        override fun read(): Int { checkpoint(); return super.read() }
                        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                            checkpoint()
                            return `in`.read(bytes, offset, length)
                        }
                    }
                    XmltvStreamParser.parseStream(checkedInput, nowMs, onBatch = { batch ->
                        checkpoint()
                        for (p in batch) {
                            size += 16
                            text(p.channelIdKey)
                            output.writeLong(p.startMs)
                            output.writeLong(p.stopMs)
                            text(p.title)
                            text(p.description)
                            text(p.category)
                        }
                    })
                }
            }
            checkpoint()
            return consume { insert ->
                DataInputStream(file.inputStream().buffered(64 * 1024)).use { source ->
                    var consumedBytes = 0L
                    val totalBytes = file.length()
                    fun text(): String {
                        val count = source.readInt()
                        if (count !in 0..MAX_FIELD_BYTES) throw IOException("Invalid EPG staging field")
                        consumedBytes += 4L + count
                        return ByteArray(count).also { source.readFully(it) }.toString(Charsets.UTF_8)
                    }
                    val batch = ArrayList<EpgProgramme>(1000)
                    // EOF is only accepted between complete records; truncated records must fail.
                    while (consumedBytes < totalBytes) {
                        checkpoint()
                        val key = text()
                        val start = source.readLong()
                        val stop = source.readLong()
                        consumedBytes += 16
                        val title = text()
                        val description = text()
                        val category = text()
                        batch.add(EpgProgramme(key, start, stop, title, description, category))
                        if (batch.size == 1000) { insert(batch.toList()); batch.clear() }
                    }
                    if (batch.isNotEmpty()) insert(batch)
                }
            }
        } finally {
            file.delete()
            activeFiles.remove(file.absolutePath)
        }
    }
}
