package com.example.fangbianjizhang.data.local.db

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class SkippedSchedule(val name: String, val due: Long, val next: Long)

/** 只在首次升级创建。空列表表示升级但无跳期，文件不存在表示新安装或已确认。 */
internal class UpgradeNotice(context: Context, name: String) {
    private val file = File(context.noBackupFilesDir, "$name.upgrade-v220.json")

    fun pending(): List<SkippedSchedule>? {
        if (!file.exists()) return null
        val rows = JSONArray(file.readText())
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            SkippedSchedule(row.getString("name"), row.getLong("due"), row.getLong("next"))
        }
    }

    fun save(skipped: List<SkippedSchedule>) {
        val rows = JSONArray()
        for (item in skipped) {
            rows.put(JSONObject().put("name", item.name).put("due", item.due).put("next", item.next))
        }
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.outputStream().use {
            it.write(rows.toString().toByteArray())
            it.fd.sync()
        }
        check(temp.renameTo(file)) { "无法保存升级提示" }
    }

    fun dismiss() {
        check(file.delete() || !file.exists()) { "无法关闭升级提示" }
    }
}
