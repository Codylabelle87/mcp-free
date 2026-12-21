package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.data.db.McpServerEntity
import com.example.data.model.ConnectionStatus
import com.example.ui.AppTab
import com.example.ui.McpViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.attemptAutoSignIn
import com.example.ui.auth.signOutUser
import com.example.ui.screens.AddEditServerSheet
import com.example.ui.screens.AgentScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.PasteOAuthCallbackDialog
import com.example.ui.screens.ServersScreen
import com.example.ui.screens.TokenInspectionSheet
import com.example.ui.screens.ToolRunnerScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.theme.McpBridgeTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val pendingOAuthRedirect = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        handleAuthIntent(intent)

        setContent {
            McpBridgeTheme(darkTheme = true) {
                var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
                val context = LocalContext.current

                DisposableEffect(Unit) {
                    val listener = FirebaseAuth.AuthStateListener { auth ->
                        currentUser = auth.currentUser
                    }
                    Firebase.auth.addAuthStateListener(listener)
                    onDispose { Firebase.auth.removeAuthStateListener(listener) }
                }

                LaunchedEffect(Unit) {
                    if (currentUser == null) {
                        attemptAutoSignIn(context)
                    }
                }

                val user = currentUser
                if (user == null) {
                    AuthScreen()
                } else {
                    val uid = user.uid
                    key(uid) {
                        val vm: McpViewModel = viewModel(
                            key = uid,
                            factory = McpViewModel.factory(application, uid),
                        )
                        val redirectUri by pendingOAuthRedirect
                        LaunchedEffect(redirectUri) {
                            val uri = redirectUri ?: return@LaunchedEffect
                            vm.handleOAuthRedirectUri(uri)
                            pendingOAuthRedirect.value = null
                        }
                        McpBridgeApp(
                            viewModel = vm,
                            user = user,
                            onLaunchBrowser = ::openExternalBrowser,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent)
    }

    private fun handleAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "mcpbridge" && data.host == "oauth") {
            pendingOAuthRedirect.value = data
            intent.data = null
        }
    }

    private fun openExternalBrowser(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            startActivity(intent)
        } catch (_: Exception) {
            // Handled via manual paste fallback banner
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun McpBridgeApp(
    viewModel: McpViewModel,
    user: FirebaseUser,
    onLaunchBrowser: (String) -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val agentState by viewModel.agentState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var showAddEditSheet by remember { mutableStateOf(false) }
    var editingServer by remember { mutableStateOf<McpServerEntity?>(null) }
    var showPasteCallbackDialog by remember { mutableStateOf(false) }
    var showAccountDialog by remember { mutableStateOf(false) }

    val errorLogCount = remember(uiState.logs) {
        uiState.logs.count { it.isError || it.statusCode >= 400 || it.statusCode == 0 }
    }
    val totalToolCount = remember(uiState.toolsByServer, uiState.selectedServerId) {
        uiState.selectedServerId?.let { uiState.toolsByServer[it]?.size } ?: 0
    }
    val connectedMcpToolCount = remember(uiState.toolsByServer) {
        uiState.toolsByServer.values.sumOf { it.size }
    }
    val connectedServerCount = remember(uiState.servers) {
        uiState.servers.count { it.lastStatus == ConnectionStatus.CONNECTED.name }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        scope.launch {
            snackbarHostState.showSnackbar("Copied $label to clipboard")
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeSnackbar()
    }

    LaunchedEffect(uiState.openAuthUrlEvent) {
        val url = uiState.openAuthUrlEvent ?: return@LaunchedEffect
        onLaunchBrowser(url)
        viewModel.consumeOpenAuthUrl()
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val useRail = maxWidth >= 600.dp

        val tabContent: @Composable (Modifier) -> Unit = { contentMod ->
            Crossfade(
                targetState = Pair(uiState.activeTab, uiState.activeTool),
                label = "screen_crossfade",
                modifier = contentMod,
            ) { (tab, tool) ->
                when {
                    tab == AppTab.TOOLS && tool != null -> {
                        ToolRunnerScreen(
                            tool = tool,
                            isExecuting = uiState.isExecutingTool,
                            result = uiState.toolCallResult,
                            errorMessage = uiState.toolCallError,
                            onExecute = { args -> viewModel.executeTool(tool, args) },
                            onCopyText = ::copyToClipboard,
                            onBack = viewModel::closeToolRunner,
                        )
                    }
                    tab == AppTab.SERVERS -> {
                        ServersScreen(
                            servers = uiState.servers,
                            busyServerIds = uiState.busyServerIds,
                            pendingOAuth = uiState.pendingOAuth,
                            onConnectOrAuthorize = viewModel::connectOrAuthorize,
                            onOpenToolsForServer = { server ->
                                viewModel.selectServer(server.id)
                                viewModel.closeToolRunner()
                                viewModel.selectTab(AppTab.TOOLS)
                            },
                            onInspectTokens = viewModel::inspectTokens,
                            onAddServer = {
                                editingServer = null
                                viewModel.resetProbe()
                                showAddEditSheet = true
                            },
                            onEditServer = { server ->
                                editingServer = server
                                viewModel.resetProbe()
                                showAddEditSheet = true
                            },
                            onDeleteServer = viewModel::deleteServer,
                            onReopenAuthBrowser = viewModel::reopenPendingAuthBrowser,
                            onOpenPasteCallback = { showPasteCallbackDialog = true },
                            onCancelPendingOAuth = viewModel::cancelPendingOAuth,
                        )
                    }
                    tab == AppTab.AGENT -> {
                        AgentScreen(
                            state = agentState,
                            mcpToolCount = connectedMcpToolCount,
                            connectedServerCount = connectedServerCount,
                            onSelectRole = viewModel::setAgentRole,
                            onToggleAutoRun = viewModel::setAgentAutoRun,
                            onSendPrompt = viewModel::sendAgentPrompt,
                            onStop = viewModel::stopAgent,
                            onApproveBatch = viewModel::approveAgentTools,
                            onDenyBatch = viewModel::denyAgentTools,
                            onClearChat = viewModel::clearAgentChat,
                            onCopyText = ::copyToClipboard,
                        )
                    }
                    tab == AppTab.TOOLS -> {
                        ToolsScreen(
                            servers = uiState.servers,
                            selectedServerId = uiState.selectedServerId,
                            toolsByServer = uiState.toolsByServer,
                            busyServerIds = uiState.busyServerIds,
                            onSelectServer = viewModel::selectServer,
                            onRefreshServer = viewModel::refreshToolsForServer,
                            onOpenTool = viewModel::openToolRunner,
                            onGoToServers = { viewModel.selectTab(AppTab.SERVERS) },
                        )
                    }
                    tab == AppTab.LOGS -> {
                        LogsScreen(
                            logs = uiState.logs,
                            onClearLogs = viewModel::clearLogs,
                            onCopyText = ::copyToClipboard,
                        )
                    }
                }
            }
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            val liveCount = uiState.servers.count { it.lastStatus == ConnectionStatus.CONNECTED.name }
                            if (liveCount > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                ) {
                                    Text(
                                        text = "$liveCount live",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showAccountDialog = true },
                            modifier = Modifier.testTag("account_menu_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AccountCircle,
                                contentDescription = stringResource(R.string.cd_account_menu),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )
            },
            floatingActionButton = {
                if (uiState.activeTab == AppTab.SERVERS) {
                    FloatingActionButton(
                        onClick = {
                            editingServer = null
                            viewModel.resetProbe()
                            showAddEditSheet = true
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.testTag("add_server_fab"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.cd_add_server),
                        )
                    }
                }
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                    ) {
                        NavItemData.entries.forEach { item ->
                            val selected = uiState.activeTab == item.tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (item.tab != AppTab.TOOLS) viewModel.closeToolRunner()
                                    viewModel.selectTab(item.tab)
                                },
                                icon = {
                                    NavTabIcon(
                                        item = item,
                                        selected = selected,
                                        toolCount = totalToolCount,
                                        errorLogCount = errorLogCount,
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                modifier = Modifier.testTag("nav_tab_${item.tab.name.lowercase()}"),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            if (useRail) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight(),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 12.dp),
                        ) {
                            NavItemData.entries.forEach { item ->
                                val selected = uiState.activeTab == item.tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        if (item.tab != AppTab.TOOLS) viewModel.closeToolRunner()
                                        viewModel.selectTab(item.tab)
                                    },
                                    icon = {
                                        NavTabIcon(
                                            item = item,
                                            selected = selected,
                                            toolCount = totalToolCount,
                                            errorLogCount = errorLogCount,
                                        )
                                    },
                                    label = { Text(stringResource(item.labelRes)) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                )
                            }
                        }
                    }
                    tabContent(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                tabContent(Modifier.fillMaxSize().padding(innerPadding))
            }
        }
    }

    if (showAddEditSheet) {
        val currentEdit = editingServer
        AddEditServerSheet(
            editingServer = currentEdit,
            initialScope = currentEdit?.let { viewModel.getStoredOAuthScope(it.id) }.orEmpty(),
            hasExistingBearer = currentEdit?.let { viewModel.getStoredBearerMask(it.id) } ?: false,
            probeState = uiState.probeState,
            onProbe = viewModel::probeUrl,
            onDismiss = {
                showAddEditSheet = false
                editingServer = null
                viewModel.resetProbe()
            },
            onSave = { name, url, mode, bearer, scopeStr ->
                viewModel.saveServer(currentEdit?.id, name, url, mode, bearer, scopeStr)
                showAddEditSheet = false
                editingServer = null
            },
        )
    }

    uiState.tokenInspection?.let { inspection ->
        TokenInspectionSheet(
            inspection = inspection,
            onCopyBearerToken = {
                val raw = viewModel.getRawBearerTokenForCopy(inspection.serverId)
                if (!raw.isNullOrBlank()) {
                    copyToClipboard("Bearer token", raw)
                }
            },
            onCopyCurl = { copyToClipboard("curl command", inspection.curlSnippet) },
            onForceRefresh = { viewModel.forceRefreshToken(inspection.serverId) },
            onDisconnect = {
                uiState.servers.firstOrNull { it.id == inspection.serverId }?.let(viewModel::disconnectServer)
            },
            onDismiss = viewModel::dismissTokenInspection,
        )
    }

    if (showPasteCallbackDialog) {
        PasteOAuthCallbackDialog(
            onSubmit = { input ->
                viewModel.handleOAuthCallbackInput(input)
                showPasteCallbackDialog = false
            },
            onDismiss = { showPasteCallbackDialog = false },
        )
    }

    if (showAccountDialog) {
        AlertDialog(
            onDismissRequest = { showAccountDialog = false },
            title = { Text(stringResource(R.string.account_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = user.displayName ?: user.email ?: "Signed in",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    user.email?.let { email ->
                        Text(
                            text = email,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = stringResource(R.string.account_sync_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showAccountDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAccountDialog = false
                        scope.launch { signOutUser(context) }
                    },
                    modifier = Modifier.testTag("sign_out_button"),
                ) {
                    Text(
                        text = stringResource(R.string.action_sign_out),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
}

private enum class NavItemData(val tab: AppTab, val labelRes: Int) {
    SERVERS(AppTab.SERVERS, R.string.nav_servers),
    AGENT(AppTab.AGENT, R.string.nav_agent),
    TOOLS(AppTab.TOOLS, R.string.nav_tools),
    LOGS(AppTab.LOGS, R.string.nav_logs),
}

@Composable
private fun NavTabIcon(
    item: NavItemData,
    selected: Boolean,
    toolCount: Int,
    errorLogCount: Int,
) {
    val icon = when (item) {
        NavItemData.SERVERS -> if (selected) Icons.Rounded.Dns else Icons.Outlined.Dns
        NavItemData.AGENT -> if (selected) Icons.Rounded.AutoAwesome else Icons.Outlined.AutoAwesome
        NavItemData.TOOLS -> if (selected) Icons.Rounded.Build else Icons.Outlined.Build
        NavItemData.LOGS -> if (selected) Icons.Rounded.Terminal else Icons.Outlined.Terminal
    }
    val badgeCount = when (item) {
        NavItemData.SERVERS, NavItemData.AGENT -> 0
        NavItemData.TOOLS -> toolCount
        NavItemData.LOGS -> errorLogCount
    }
    if (badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = if (item == NavItemData.LOGS) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.tertiary,
                    contentColor = if (item == NavItemData.LOGS) MaterialTheme.colorScheme.onError
                    else MaterialTheme.colorScheme.onTertiary,
                ) {
                    Text(if (badgeCount > 99) "99+" else badgeCount.toString())
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(22.dp))
        }
    } else {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(22.dp))
    }
}
