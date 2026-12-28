package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.datastore.BackupPreferences
import com.example.fangbianjizhang.domain.repository.RecoveryState
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 本机私有的导入前副本。新一代落盘后才替换表；事务提交后才移除上一代。 */
internal class RecoveryFiles(private val directory: File) {
    private fun generations() = directory.listFiles().orEmpty().filter {
        it.extension == "json" && it.nameWithoutExtension.toLongOrNull() != null
    }

    fun latest() = generations().maxByOrNull { it.nameWithoutExtension.toLong() }

    fun state(): RecoveryState {
        val previous = latest() ?: return RecoveryState()
        return RecoveryState(hasPrevious = true, preferencesPending = pending(previous).exists())
    }

    // 记录恢复后的校准历史指纹，不能用撤销恢复覆盖用户后来作出的校准。
    private fun baseline(file: File) = File(directory, "${file.nameWithoutExtension}.baseline")
    fun expectedBaseline(file: File): String? = baseline(file).takeIf { it.exists() }?.readText()

    fun stage(original: ByteArray, preferences: BackupPreferences?, expected: String): File {
        check(directory.isDirectory || directory.mkdirs()) { "无法创建本机恢复目录" }
        val nextId = (latest()?.nameWithoutExtension?.toLong() ?: 0L) + 1
        val file = File(directory, "$nextId.json")
        val temp = File(directory, "$nextId.tmp")
        try {
            // 重试只读偏好文件，不再回放账务数据。空对象表示旧备份不含设置。
            val settings = preferences?.let(BackupJson::encodePreferences) ?: JSONObject()
            writeSynced(pending(file), settings.toString().toByteArray())
            writeSynced(baseline(file), expected.toByteArray())
            writeSynced(temp, original)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return file
        } catch (e: Exception) {
            temp.delete()
            pending(file).delete()
            baseline(file).delete()
            throw IllegalStateException("不能保留原账本，请检查存储空间后重试", e)
        }
    }

    private fun writeSynced(file: File, bytes: ByteArray) {
        FileOutputStream(file).use { stream ->
            stream.write(bytes)
            stream.fd.sync()
        }
    }

    fun readPending(file: File): BackupPreferences? {
        val values = JSONObject(pending(file).readText())
        return if (values.length() == 0) null else BackupJson.decodePreferences(values)
    }

    private fun pending(file: File) = File(directory, "${file.nameWithoutExtension}.prefs")

    fun clearPending(file: File) {
        pending(file).delete()
    }

    fun discard(file: File) {
        clearPending(file)
        baseline(file).delete()
        file.delete()
    }

    fun prune(keep: File): Boolean {
        val old = generations().filter { it != keep }
        old.forEach(::discard)
        return old.none { it.exists() || pending(it).exists() || baseline(it).exists() }
    }
}
