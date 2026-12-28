package com.example.fangbianjizhang.data.local.db

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.example.fangbianjizhang.data.local.datastore.BackupPreferences
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest

/** 单进程。首次检查在 IO 线程、任何账本连接之前完成；发布后只打开一次性工作副本。 */
internal object UpgradeSnapshot {
    const val VERSION = "v250"
    private const val DB = "ledger.db"
    private const val SETTINGS = "settings.preferences_pb"
    private const val MANIFEST = "manifest.json"
    private val suffixes = listOf("", "-wal", "-shm", "-journal")
    private val completed = mutableMapOf<File, Long>()
    private val cleanWorkspaces = mutableSetOf<File>()

    // 进程被强制结束时 finally 不保证执行；首次使用时清理上个进程遗留的临时账本。
    @Synchronized
    private fun workspace(context: Context): File {
        val path = File(context.noBackupFilesDir, "upgrade-v220-work")
        if (path !in cleanWorkspaces) {
            check(path.deleteRecursively() && path.mkdirs()) { "无法准备升级临时目录" }
            cleanWorkspaces += path
        }
        return path
    }

    private fun directory(context: Context, name: String) = File(context.noBackupFilesDir, "upgrade-$VERSION/$name")
    private fun manifest(dir: File) = JSONObject(File(dir, MANIFEST).readText())

    // 新装只有清单，升级中断时可能还没有标记。历史保护时间一旦确定，不因再次升级而移动。
    private fun previousCutoff(context: Context, name: String): Long? {
        for (version in listOf("v240", "v230", "v220")) {
            val guard = context.getSharedPreferences("schedule_baseline_$version", Context.MODE_PRIVATE)
            if (guard.contains(name)) return guard.getLong(name, 0)
            val dir = File(context.noBackupFilesDir, "upgrade-$version/$name")
            if (dir.exists()) return manifest(dir).also { it.getJSONObject("files") }.getLong("cutoff")
        }
        return null
    }

    fun exists(context: Context, name: String) = File(directory(context, name), DB).isFile
    fun capturedAt(context: Context, name: String) = manifest(directory(context, name)).getLong("capturedAt")

    @Synchronized
    fun cutoff(context: Context, name: String): Long {
        val dir = directory(context, name)
        return completed[dir] ?: manifest(dir).getLong("cutoff")
    }

    @Synchronized
    fun ensure(context: Context, name: String) {
        require(name.isNotEmpty() && name != "." && name != ".." && '/' !in name)
        val dir = directory(context, name)
        if (dir in completed) return
        workspace(context)
        if (dir.exists()) {
            val info = manifest(dir)
            if (info.getJSONObject("files").has(DB)) check(File(dir, DB).isFile)
            completed[dir] = info.getLong("cutoff")
            return
        }
        val previous = previousCutoff(context, name)
        val installed = previous ?: context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val source = context.getDatabasePath(name)
        val stage = File(dir.parentFile, ".$name.pending")
        // 上次进程退出时若尚未原子发布，Room 一定没有接触原库。
        check(stage.deleteRecursively() && stage.mkdirs()) { "无法创建升级保护目录" }
        try {
            val files = JSONObject()
            val info = JSONObject().put("cutoff", installed).put("files", files)
            // 独立保存本次升级的原件，保留历史快照和跳期决定。
            if (!source.exists()) {
                check(suffixes.drop(1).none { File(source.path + it).exists() } && previous == null) {
                    "账本主文件缺失"
                }
            } else {
                info.put("capturedAt", System.currentTimeMillis())
                for (suffix in suffixes) {
                    val part = File(source.path + suffix)
                    if (part.exists()) files.put(DB + suffix, copy(part, File(stage, DB + suffix)))
                }
                val settings = File(context.filesDir, "datastore/$SETTINGS")
                if (settings.exists()) files.put(SETTINGS, copy(settings, File(stage, SETTINGS)))
                check(files.has(DB))
                // 临时副本上的迁移和完整性检查必须都成功，原始快照不做 checkpoint。
                workingCopy(context, stage, files).use { it.open() }
            }
            File(stage, MANIFEST).outputStream().use {
                it.write(info.toString().toByteArray())
                it.fd.sync()
            }
            syncDirectory(stage)
            Files.move(stage.toPath(), dir.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncDirectory(checkNotNull(dir.parentFile))
            completed[dir] = installed
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun syncDirectory(dir: File) {
        val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
        try { Os.fsync(fd) } finally { Os.close(fd) }
    }

    private fun copy(source: File, target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(source.inputStream(), digest).use { input ->
            target.outputStream().use { out ->
                check(input.copyTo(out) == source.length()) { "升级副本不完整" }
                out.fd.sync()
            }
        }
        return android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP)
    }

    suspend fun <T> read(context: Context, name: String, block: suspend (AppDatabase) -> T): T =
        withContext(Dispatchers.IO) {
            val dir = directory(context, name)
            workingCopy(context, dir, manifest(dir).getJSONObject("files")).use { block(it.open()) }
        }

    suspend fun preferences(context: Context, name: String): BackupPreferences? = withContext(Dispatchers.IO) {
        val dir = directory(context, name)
        val files = manifest(dir).getJSONObject("files")
        if (!files.has(SETTINGS)) return@withContext null
        val temp = Files.createTempFile(workspace(context).toPath(), "settings-", ".preferences_pb").toFile()
        val job = SupervisorJob()
        try {
            check(copy(File(dir, SETTINGS), temp) == files.getString(SETTINGS)) { "升级设置副本校验失败" }
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { temp }
            PreferencesManager(store).snapshot()
        } finally {
            withContext(NonCancellable) { job.cancelAndJoin() }
            temp.delete()
        }
    }

    private fun workingCopy(context: Context, dir: File, files: JSONObject): WorkingCopy {
        check(files.has(DB)) { "没有升级前快照" }
        val temp = Files.createTempDirectory(workspace(context).toPath(), "ledger-").toFile()
        try {
            for (suffix in suffixes) {
                val key = DB + suffix
                if (files.has(key)) {
                    check(copy(File(dir, key), File(temp, key)) == files.getString(key)) { "升级副本校验失败" }
                }
            }
            return WorkingCopy(temp, builder(context, File(temp, DB).path, allowCreate = false).build())
        } catch (e: Throwable) {
            temp.deleteRecursively()
            throw e
        }
    }

    private class WorkingCopy(val dir: File, val db: AppDatabase) : AutoCloseable {
        fun open(): AppDatabase {
            val sql = db.openHelper.writableDatabase
            sql.query("PRAGMA integrity_check").use {
                check(it.moveToFirst() && it.getString(0) == "ok" && !it.moveToNext()) { "升级副本完整性检查失败" }
            }
            return db
        }

        override fun close() {
            try { db.close() } finally { dir.deleteRecursively() }
        }
    }

    /** Android 默认损坏处理器会删除文件并重建空库。原库和临时库一律拒绝这种恢复。 */
    fun builder(context: Context, name: String, allowCreate: Boolean) =
        Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6)
            .openHelperFactory(SafeOpenHelperFactory(allowCreate))

    private class SafeOpenHelperFactory(private val allowCreate: Boolean) : SupportSQLiteOpenHelper.Factory {
        override fun create(config: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
            val delegate = config.callback
            val safe = object : SupportSQLiteOpenHelper.Callback(delegate.version) {
                override fun onCorruption(db: SupportSQLiteDatabase) = error("账本损坏，已停止打开")
                override fun onConfigure(db: SupportSQLiteDatabase) = delegate.onConfigure(db)
                override fun onCreate(db: SupportSQLiteDatabase) {
                    check(allowCreate) { "原账本无有效版本，已停止打开" }
                    delegate.onCreate(db)
                }
                override fun onOpen(db: SupportSQLiteDatabase) = delegate.onOpen(db)
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                    delegate.onUpgrade(db, oldVersion, newVersion)
                override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                    delegate.onDowngrade(db, oldVersion, newVersion)
            }
            return FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(config.context)
                .name(config.name).callback(safe).allowDataLossOnRecovery(false).build())
        }
    }
}
