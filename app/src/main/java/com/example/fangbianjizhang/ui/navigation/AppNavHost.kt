package com.example.fangbianjizhang.ui.navigation

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.launch
import com.example.fangbianjizhang.ui.loans.LoansScreen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.fangbianjizhang.ui.asset.AccountDetailScreen
import com.example.fangbianjizhang.ui.asset.AssetScreen
import com.example.fangbianjizhang.ui.home.HomeScreen
import com.example.fangbianjizhang.ui.record.RecordScreen
import com.example.fangbianjizhang.ui.settings.AccountManageScreen
import com.example.fangbianjizhang.ui.settings.BudgetSettingScreen
import com.example.fangbianjizhang.ui.settings.AnnualBalanceScreen
import com.example.fangbianjizhang.ui.settings.CategoryManageScreen
import com.example.fangbianjizhang.ui.settings.RecurringManageScreen
import com.example.fangbianjizhang.ui.settings.SettingsScreen
import com.example.fangbianjizhang.ui.statistics.StatisticsScreen

private const val DURATION = 260
private const val UPDATE_SETTINGS = "update_settings"

@Composable
fun AppNavHost(
    undo: UndoViewModel = hiltViewModel(),
    checkRequested: Boolean = false,
    onCheckHandled: () -> Unit = {}
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val showBottomBar = currentRoute in bottomNavItems.map { it.route }
    LaunchedEffect(checkRequested, currentRoute) {
        // 在表单上方打开设置，不走底栏清栈逻辑；返回后继续编辑原表单。
        if (checkRequested && currentRoute != null && currentRoute != Routes.SETTINGS && currentRoute != UPDATE_SETTINGS) {
            navController.navigate(UPDATE_SETTINGS) { launchSingleTop = true }
        }
    }

    val messages = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val repeat: (Long) -> Unit = { id ->
        navController.navigate(Routes.repeat(id)) {
            // 保存副本后返回流水列表，不回到仍可操作的旧编辑表单。
            if (currentRoute == Routes.RECORD_EDIT) popUpTo(Routes.RECORD_EDIT) { inclusive = true }
        }
    }
    val created: (Long) -> Unit = { id ->
        navController.popBackStack()
        scope.launch {
            messages.currentSnackbarData?.dismiss()
            val record = undo.load(id)
            if (record != null && messages.showSnackbar("已记账", "撤销", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                messages.showSnackbar(undo.reverse(record))
            }
        }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(messages) },
        bottomBar = {
            if (showBottomBar) {
                BottomNavBar(currentRoute) { route ->
                    navController.navigate(route) {
                        popUpTo(Routes.HOME) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            }
        },
        floatingActionButton = {
            if (showBottomBar) {
                FloatingActionButton(
                    onClick = { navController.navigate(Routes.record()) },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Icon(Icons.Default.Add, contentDescription = "记账")
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Routes.HOME,
            modifier = Modifier.padding(padding),
            enterTransition = { fadeIn(tween(DURATION)) + slideInHorizontally(tween(DURATION)) { it / 5 } },
            exitTransition = { fadeOut(tween(DURATION / 2)) },
            popEnterTransition = { fadeIn(tween(DURATION)) + slideInHorizontally(tween(DURATION)) { -it / 5 } },
            popExitTransition = { fadeOut(tween(DURATION / 2)) + slideOutHorizontally(tween(DURATION)) { it / 5 } }
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    onRepeatTransaction = repeat,
                    onLoans = { navController.navigate(Routes.LOANS) },
                    onEditTransaction = { txId ->
                        navController.navigate(Routes.recordEdit(txId))
                    },
                    onAnnualBalances = { year ->
                        navController.navigate(Routes.annualBalances(year)) { launchSingleTop = true }
                    },
                    onSetBudget = {
                        navController.navigate(Routes.BUDGET_SETTING)
                    }
                )
            }
            composable(Routes.LOANS) {
                LoansScreen(onBack = { navController.popBackStack() },
                    onOpen = { id -> navController.navigate(Routes.recordEdit(id)) })
            }
            composable(Routes.ASSET) {
                AssetScreen(
                    onOpenAccount = { accountId ->
                        navController.navigate(Routes.accountDetail(accountId))
                    }
                )
            }
            composable(Routes.STATISTICS) { StatisticsScreen() }
            composable(Routes.SETTINGS) {
                SettingsScreen(navController, checkRequested = checkRequested && currentRoute == Routes.SETTINGS,
                    onCheckHandled = onCheckHandled)
            }
            composable(UPDATE_SETTINGS) {
                SettingsScreen(navController, checkRequested = checkRequested && currentRoute == UPDATE_SETTINGS,
                    onCheckHandled = onCheckHandled)
            }
            composable(
                Routes.RECORD,
                arguments = listOf(
                    navArgument("repeatId") { type = NavType.LongType; defaultValue = -1L },
                    navArgument("presetType") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument("presetTargetId") {
                        type = NavType.LongType
                        defaultValue = -1L
                    }
                )
            ) { RecordScreen(onBack = { navController.popBackStack() }, onRepeat = repeat, onCreated = created) }
            composable(
                Routes.RECORD_EDIT,
                arguments = listOf(navArgument("transactionId") { type = NavType.LongType })
            ) { RecordScreen(onBack = { navController.popBackStack() }, onRepeat = repeat, onCreated = created) }
            composable(
                Routes.ACCOUNT_DETAIL,
                arguments = listOf(navArgument("accountId") { type = NavType.LongType })
            ) {
                AccountDetailScreen(
                    onBack = { navController.popBackStack() },
                    onEditTransaction = { txId ->
                        navController.navigate(Routes.recordEdit(txId))
                    },
                    onRecordRepayment = { accountId ->
                        navController.navigate(Routes.recordRepayment(accountId))
                    }
                )
            }
            composable(Routes.CATEGORY_MANAGE) { CategoryManageScreen(onBack = { navController.popBackStack() }) }
            composable(
                Routes.ANNUAL_BALANCES,
                arguments = listOf(navArgument("year") { type = NavType.IntType })
            ) { entry ->
                AnnualBalanceScreen(
                    initialYear = requireNotNull(entry.arguments).getInt("year"),
                    onBack = { navController.popBackStack() },
                    onSetBudget = { navController.navigate(Routes.BUDGET_SETTING) }
                )
            }
            composable(Routes.BUDGET_SETTING) { BudgetSettingScreen(onBack = { navController.popBackStack() }) }
            composable(Routes.RECURRING_MANAGE) { RecurringManageScreen(onBack = { navController.popBackStack() }) }
            composable(Routes.ACCOUNT_MANAGE) { AccountManageScreen(onBack = { navController.popBackStack() }) }
        }
    }
}
