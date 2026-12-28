package com.example.fangbianjizhang.ui.navigation

object Routes {
    const val HOME = "home"
    const val ASSET = "asset"
    const val STATISTICS = "statistics"
    const val SETTINGS = "settings"
    const val RECORD = "record?presetType={presetType}&presetTargetId={presetTargetId}&repeatId={repeatId}"
    const val RECORD_EDIT = "record/{transactionId}"
    const val ACCOUNT_DETAIL = "account_detail/{accountId}"
    const val CATEGORY_MANAGE = "category_manage"
    const val BUDGET_SETTING = "budget_setting"
    const val ANNUAL_BALANCES = "annual_balances/{year}"
    fun annualBalances(year: Int) = "annual_balances/$year"
    const val RECURRING_MANAGE = "recurring_manage"
    const val ACCOUNT_MANAGE = "account_manage"

    const val LOANS = "loans"
    fun repeat(id: Long) = "record?repeatId=$id"

    fun record() = "record"

    /** 从账户详情页发起还款：预填转账类型和转入账户 */
    fun recordRepayment(targetAccountId: Long) =
        "record?presetType=TRANSFER&presetTargetId=$targetAccountId"

    fun recordEdit(transactionId: Long) = "record/$transactionId"

    fun accountDetail(accountId: Long) = "account_detail/$accountId"
}
