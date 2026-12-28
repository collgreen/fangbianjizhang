package com.example.fangbianjizhang.data.repository

import android.system.Os
import android.system.OsConstants
import android.util.Base64
import com.example.fangbianjizhang.domain.repository.AutoBackupCopy
import com.example.fangbianjizhang.domain.repository.AutoBackupFrequency
import com.example.fangbianjizhang.domain.repository.AutoBackupState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal const val MAX_IMPORT_BYTES = 50L * 1024 * 1024

internal class AutoBackupProblem(message: String, val published: Boolean = false, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/** 仅在单例仓库的锁内使用。序号决定轮换顺序，设备时钟回拨也不会覆盖旧副本。 */
internal class AutoBackupFiles(
    private val directory: File,
    // 不依赖清除其他缓存来腾出空间；实际落盘仍处理 ENOSPC。
    private val available: (File) -> Long = { android.os.StatFs(it.path).availableBytes },
    private val write: (File, ByteArray) -> Unit = { file, bytes ->
        file.outputStream().use { stream ->
            stream.write(bytes)
            stream.fd.sync()
        }
    },
    private val syncDirectory: (File) -> Unit = { dir ->
        val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
        try { Os.fsync(fd) } finally { Os.close(fd) }
    },
    private val removeOld: (File) -> Boolean = { it.delete() }
) {
    private val pattern = Regex("([1-9][0-9]*)-([A-Za-z0-9_-]{43})\\.json")

    private data class VerifiedCopy(val info: AutoBackupCopy, val latestSnapshot: Long)
    private val checked = mutableMapOf<String, VerifiedCopy>()

    private fun generations(): List<File> {
        if (!directory.exists()) return emptyList()
        val files = checkNotNull(directory.listFiles()) { "无法读取本机备份目录" }
        return files.filter {
            it.isFile && pattern.matches(it.name) && it.name.substringBefore('-').toLongOrNull() != null
        }
            .sortedByDescending { it.name.substringBefore('-').toLong() }
    }

    private fun digest(hash: ByteArray): String = Base64.encodeToString(hash,
        Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun checksum(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { source ->
            val buffer = ByteArray(16384)
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                hash.update(buffer, 0, read)
            }
        }
        return digest(hash.digest())
    }

    // JSONObject 会同时持有输入文本、整棵对象树和解码后的各表。小堆设备保守拒绝过大的本机副本。
    private fun checkCapacity(size: Long) {
        if (size !in 1L..minOf(MAX_IMPORT_BYTES, Runtime.getRuntime().maxMemory() / 24L)) {
            throw AutoBackupProblem("副本过大，无法在本机安全校验，请先手动导出账本")
        }
    }

    private fun verified(file: File, expected: String = file.nameWithoutExtension.substringAfter('-')): LedgerSnapshot {
        checkCapacity(file.length())
        val bytes = file.readBytes()
        check(digest(MessageDigest.getInstance("SHA-256").digest(bytes)) == expected) { "本机备份校验失败" }
        return BackupJson.decode(String(bytes, Charsets.UTF_8)).also { it.validate() }
    }

    fun read(id: String): LedgerSnapshot {
        val file = generations().firstOrNull { it.name == id } ?: error("本机备份已不存在，请刷新后重试")
        return try {
            verified(file)
        } catch (e: AutoBackupProblem) {
            throw e
        } catch (_: Exception) {
            error("本机备份无法读取或校验未通过，请检查设备日期及存储空间")
        }
    }

    private fun remember(file: File, data: LedgerSnapshot): AutoBackupCopy {
        val copy = AutoBackupCopy(file.name, data.exportedAt, file.length())
        checked[file.name] = VerifiedCopy(copy, data.netAssetSnapshots.maxOfOrNull { it.capturedAt } ?: 0L)
        return copy
    }

    // 仅复用已完整解码并校验过的列表信息。每次重新校验字节与时间；预览和轮换始终完整校验。
    private fun valid(files: List<File>, listing: Boolean) = files.asSequence().mapNotNull { file ->
        try {
            if (!listing) return@mapNotNull AutoBackupCopy(file.name, verified(file).exportedAt, file.length())
            val cached = checked[file.name]
            if (cached == null) remember(file, verified(file)) else {
                check(file.length() == cached.info.sizeBytes && checksum(file) == file.nameWithoutExtension.substringAfter('-'))
                check(cached.latestSnapshot <= System.currentTimeMillis())
                cached.info
            }
        } catch (_: Exception) {
            null
        }
    }

    fun state(frequency: AutoBackupFrequency, lastError: String?): AutoBackupState {
        val files = generations()
        val copies = valid(files, listing = true).take(LIMIT).toList()
        val skipped = copies.map { it.id } != files.take(LIMIT).map { it.name }
        val warning = if (skipped) "部分本机副本暂时无法读取或校验未通过，已保留原件。请检查设备日期及存储空间。" else null
        val message = listOfNotNull(lastError, warning).joinToString("\n").ifBlank { null }
        return AutoBackupState(frequency, copies, message)
    }

    suspend fun publish(snapshot: LedgerSnapshot) {
        snapshot.validate()
        val bytes = BackupJson.encode(snapshot).toByteArray()
        checkCapacity(bytes.size.toLong())
        check(directory.isDirectory || directory.mkdirs()) { "无法创建本机备份目录" }
        val previous = generations()
        val sequence = Math.addExact(previous.firstOrNull()?.name?.substringBefore('-')?.toLong() ?: 0L, 1L)
        val hash = digest(MessageDigest.getInstance("SHA-256").digest(bytes))
        val target = File(directory, "$sequence-$hash.json")
        val temp = File(directory, ".pending")
        try {
            // 上次被系统终止可能遗留未发布文件；只处理该目录内唯一的暂存文件。
            if (temp.exists()) check(temp.delete()) { "无法重试本机备份" }
            if (available(directory) < bytes.size + 1024L * 1024) throw AutoBackupProblem("本机存储空间不足")
            currentCoroutineContext().ensureActive()
            write(temp, bytes)
            check(verified(temp, hash) == snapshot) { "本机备份回读与原账本不一致" }
            currentCoroutineContext().ensureActive()
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
        // 从此处起文件已经可见。即使目录同步或轮换失败，也不能让后台重试再发布一代。
        var warning = "已生成新副本，但无法确认已持久保存。旧副本已保留，请检查存储空间并手动导出。"
        try {
            syncDirectory(directory)
            warning = "新副本已保存，未能移除较早的本机备份"
            remember(target, snapshot)
            valid(previous, listing = false).drop(LIMIT - 1).forEach { copy ->
                check(removeOld(File(directory, copy.id)))
                checked.remove(copy.id)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw AutoBackupProblem(warning, published = true, cause = e)
        }
    }

    private companion object { const val LIMIT = 7 }
}
