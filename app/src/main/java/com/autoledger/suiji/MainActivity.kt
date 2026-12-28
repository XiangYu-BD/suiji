package com.autoledger.suiji

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.autoledger.suiji.capture.SuijiKeepAliveService
import com.autoledger.suiji.ui.AddManualTransactionDialog
import com.autoledger.suiji.ui.BatchOcrImportDialog
import com.autoledger.suiji.ui.CardsTab
import com.autoledger.suiji.ui.LedgerTab
import com.autoledger.suiji.ui.MainViewModel
import com.autoledger.suiji.ui.PermissionUtils
import com.autoledger.suiji.ui.ReportsTab
import com.autoledger.suiji.ui.SettingsTab
import com.autoledger.suiji.ui.SuijiBlue
import com.autoledger.suiji.ui.SuijiColors
import com.autoledger.suiji.ui.SuijiTheme
import com.autoledger.suiji.ui.isSuijiDarkTheme
import com.autoledger.suiji.widget.SuijiSummaryWidgetProvider

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private val openAddSignal = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        if (intent?.getBooleanExtra(SuijiSummaryWidgetProvider.EXTRA_OPEN_ADD_DIALOG, false) == true) {
            openAddSignal.value = true
        }
        setContent {
            val state by viewModel.uiState.collectAsState()
            val darkTheme = isSuijiDarkTheme(state.settings.themeMode)
            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                )
            }
            LaunchedEffect(state.settings.excludeFromRecentsEnabled) {
                PermissionUtils.applyExcludeFromRecents(
                    this@MainActivity,
                    state.settings.excludeFromRecentsEnabled
                )
            }
            SuijiTheme(darkTheme = darkTheme) {
                SuijiMainScreen(
                    viewModel = viewModel,
                    externalOpenAdd = openAddSignal.value,
                    onConsumeExternalOpenAdd = { openAddSignal.value = false }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(SuijiSummaryWidgetProvider.EXTRA_OPEN_ADD_DIALOG, false)) {
            openAddSignal.value = true
        }
    }
}

@Composable
private fun SuijiMainScreen(
    viewModel: MainViewModel,
    externalOpenAdd: Boolean,
    onConsumeExternalOpenAdd: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsState()
    val visionDraft by viewModel.visionDraft.collectAsState()
    val visionBatchDrafts by viewModel.visionBatchDrafts.collectAsState()
    val isVisionLoading by viewModel.isVisionLoading.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }
    var permissionHealth by remember { mutableStateOf(PermissionUtils.checkHealth(context)) }
    val snackbarHostState = remember { SnackbarHostState() }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.recognizeReceiptImages(uris)
        }
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionHealth = PermissionUtils.checkHealth(context)
        if (!granted) {
            PermissionUtils.openAppNotificationSettings(context)
        }
    }

    val jsonImportPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importJsonBackupFromUri(uri)
        }
    }

    val csvPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importBillCsvFromUri(uri)
        }
    }

    val xiaomiPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.handleXiaomiBillFileSelected(uri)
        }
    }

    LaunchedEffect(
        state.settings.autoCaptureEnabled,
        state.settings.keepAliveServiceEnabled,
        permissionHealth.postNotificationsGranted
    ) {
        SuijiKeepAliveService.syncState(
            context,
            state.settings.autoCaptureEnabled && state.settings.keepAliveServiceEnabled
        )
    }

    LaunchedEffect(externalOpenAdd) {
        if (externalOpenAdd) {
            selectedTab = 0
            showAddDialog = true
            onConsumeExternalOpenAdd()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toastMessages.collect { event ->
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = event.message,
                actionLabel = if (event.undoTransaction != null) "撤销" else null,
                duration = if (event.undoTransaction != null) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed && event.undoTransaction != null) {
                viewModel.restoreDeletedTransaction(event.undoTransaction)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionHealth = PermissionUtils.checkHealth(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (selectedTab == 0) {
                FloatingActionButton(
                    onClick = { showAddDialog = true },
                    containerColor = SuijiBlue,
                    contentColor = Color.White
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "记一笔")
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = SuijiColors.card) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.AutoMirrored.Rounded.ReceiptLong, contentDescription = "流水") },
                    label = { Text("流水") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.CreditCard, contentDescription = "信用卡") },
                    label = { Text("信用卡") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.BarChart, contentDescription = "报表") },
                    label = { Text("报表") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "设置") },
                    label = { Text("设置") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> LedgerTab(
                    state = state,
                    viewModel = viewModel,
                    permissionHealth = permissionHealth,
                    isVisionLoading = isVisionLoading,
                    onLaunchVisionPicker = { imagePickerLauncher.launch("image/*") },
                    onJumpSettings = { selectedTab = 3 }
                )
                1 -> CardsTab(state = state, viewModel = viewModel)
                2 -> ReportsTab(state = state, viewModel = viewModel)
                3 -> SettingsTab(
                    state = state,
                    viewModel = viewModel,
                    permissionHealth = permissionHealth,
                    onRefreshPermissions = { permissionHealth = PermissionUtils.checkHealth(context) },
                    onRequestPostNotifications = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            PermissionUtils.openAppNotificationSettings(context)
                        }
                    },
                    onLaunchCsvPicker = { csvPickerLauncher.launch(arrayOf("text/*", "application/csv", "application/octet-stream", "*/*")) },
                    onLaunchXiaomiPicker = { xiaomiPickerLauncher.launch(arrayOf("application/zip", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "*/*")) },
                    onLaunchJsonImportPicker = { jsonImportPickerLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }
                )
            }
        }
    }

    if (!state.settings.onboardingDismissed && state.transactions.isEmpty() && selectedTab == 0) {
        com.autoledger.suiji.ui.PrivacyOnboardingDialog(
            onDismiss = { viewModel.dismissOnboarding() },
            onGoSettings = {
                viewModel.dismissOnboarding()
                selectedTab = 3
            }
        )
    }

    if (showAddDialog) {
        AddManualTransactionDialog(
            categories = state.categories,
            cards = state.creditCards,
            allTransactions = state.transactions,
            onCreateCategory = { viewModel.saveCategory(it) },
            onDismiss = { showAddDialog = false },
            onConfirm = { type, cents, catId, cardId, merchant, item, note, tags, rPct, rStatus, tsMillis ->
                viewModel.addManualTransaction(
                    type = type,
                    amountCents = cents,
                    categoryId = catId,
                    creditCardId = cardId,
                    merchant = merchant,
                    itemSummary = item,
                    note = note,
                    tags = tags,
                    reimbursePercent = rPct,
                    reimburseStatus = rStatus,
                    timestampMillis = tsMillis
                )
                showAddDialog = false
            }
        )
    }

    visionDraft?.let { draft ->
        AddManualTransactionDialog(
            categories = state.categories,
            cards = state.creditCards,
            allTransactions = state.transactions,
            initialDraft = draft,
            onCreateCategory = { viewModel.saveCategory(it) },
            onDismiss = { viewModel.dismissVisionDraft() },
            onMergeIntoExisting = { existingId, catId, cardId, merchant, item, note ->
                viewModel.mergeVisionDraftIntoExisting(existingId, draft, catId, cardId, merchant, item, note)
            },
            onConfirm = { type, cents, catId, cardId, merchant, item, note, tags, rPct, rStatus, tsMillis ->
                viewModel.addManualTransaction(
                    type = type,
                    amountCents = cents,
                    categoryId = catId,
                    creditCardId = cardId,
                    merchant = merchant,
                    itemSummary = item,
                    note = note,
                    tags = tags,
                    reimbursePercent = rPct,
                    reimburseStatus = rStatus,
                    sourceLabel = draft.sourceLabel,
                    timestampMillis = tsMillis,
                    ocrBankHint = draft.bankHint,
                    ocrCardLast4 = draft.cardLast4,
                    paymentMethodDetailOverride = draft.paymentMethodDetail
                )
                viewModel.dismissVisionDraft()
            }
        )
    }

    if (visionBatchDrafts.isNotEmpty()) {
        BatchOcrImportDialog(
            drafts = visionBatchDrafts,
            onEditSingle = { picked -> viewModel.openSingleVisionDraftFromBatch(picked) },
            onImportSelected = { picked -> viewModel.importVisionBatchDrafts(picked) },
            onDismiss = { viewModel.dismissVisionBatchDrafts() }
        )
    }
}
