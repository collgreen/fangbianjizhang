package com.example.fangbianjizhang.data.local.datastore

import android.content.Context
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.Category
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** 只保存本机记账快捷选项。整本恢复时清除，避免新账本复用相同 ID。 */
class RecordShortcuts @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val Account.key get() = "$id:$createdAt"

    private fun resolve(key: String, active: List<Account>): Long? {
        val saved = prefs.getString(key, null) ?: return null
        return active.firstOrNull { it.key == saved }?.id
    }

    fun default(active: List<Account>) = resolve(DEFAULT, active)
    fun recent(active: List<Account>) = resolve(RECENT, active)
    fun setDefault(account: Account?) = prefs.edit().putString(DEFAULT, account?.key).apply()
    fun remember(account: Account) = prefs.edit().putString(RECENT, account.key).apply()

    fun pinned(categories: List<Category>): Set<Long> = categories.filter {
        prefs.getBoolean("pin:${it.id}", false)
    }.mapTo(mutableSetOf()) { it.id }

    fun setPinned(id: Long, pinned: Boolean) {
        val key = "pin:$id"
        val edit = prefs.edit()
        if (pinned) edit.putBoolean(key, true) else edit.remove(key)
        edit.apply()
    }

    companion object {
        private const val FILE = "record_shortcuts"
        private const val DEFAULT = "default"
        private const val RECENT = "recent"
        fun clear(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
