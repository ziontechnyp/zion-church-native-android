package com.ziontechnyp.churchplatform

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class ZionTab(val label: String, val symbol: String) {
    HOME("Home", "⌂"),
    LIBRARY("Library", "♫"),
    EVENTS("Events", "▣"),
    SAVED("Saved", "♡"),
    SETTINGS("Settings", "⚙")
}

class MainActivity : ComponentActivity() {
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>
    private var pushStatus by mutableStateOf("Preparing notifications…")
    private var notificationDestination by mutableStateOf<String?>(null)
    private var pendingNotificationTab by mutableStateOf<String?>(null)
    private var pendingNotificationChurchId by mutableStateOf<String?>(null)
    private var selectedChurchId by mutableStateOf("")
    private var lastHomeBackPressAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ZionNotificationChannels.create(this)
        readNotificationIntent(intent)
        selectedChurchId = getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
            .getString(ZionMessagingService.KEY_CHURCH_ID, "").orEmpty()

        notificationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                pushStatus = "Notifications allowed. Connecting this device…"
                if (selectedChurchId.isNotBlank()) registerPushToken(selectedChurchId)
                else pushStatus = "Notifications allowed. Select your church to finish setup."
            } else {
                pushStatus = "Notifications are off. You can allow them in Android app settings."
            }
        }

        setContent {
            MaterialTheme {
                var churches by remember { mutableStateOf(emptyList<ZionChurch>()) }
                var activeTab by remember { mutableStateOf(ZionTab.HOME) }
                var libraryType by remember { mutableStateOf("songs") }
                var searchQuery by remember { mutableStateOf("") }
                var refreshCounter by remember { mutableStateOf(0) }
                var loadingChurches by remember { mutableStateOf(true) }
                var churchError by remember { mutableStateOf<String?>(null) }
                var content by remember { mutableStateOf(emptyList<ZionContentItem>()) }
                var contentLoading by remember { mutableStateOf(false) }
                var contentError by remember { mutableStateOf<String?>(null) }
                var savedItems by remember { mutableStateOf(ZionSavedLibrary.load(this@MainActivity)) }
                var notice by remember { mutableStateOf<String?>(null) }
                var scheduledReminders by remember { mutableStateOf(loadReminderIds()) }

                // Android back follows normal app navigation: child tabs return home first.
                // On Home, the user must press Back twice within two seconds to exit.
                BackHandler(enabled = true) {
                    if (activeTab != ZionTab.HOME) {
                        lastHomeBackPressAt = 0L
                        activeTab = ZionTab.HOME
                        searchQuery = ""
                    } else {
                        handleHomeBackPress()
                    }
                }

                LaunchedEffect(Unit) {
                    try {
                        churches = withContext(Dispatchers.IO) { ZionApi.fetchChurches() }
                        if (selectedChurchId.isNotBlank() && churches.none { it.id == selectedChurchId }) {
                            selectedChurchId = ""
                        }
                        if (selectedChurchId.isBlank() && churches.isNotEmpty()) {
                            selectedChurchId = churches.first().id
                            getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                                .edit().putString(ZionMessagingService.KEY_CHURCH_ID, selectedChurchId).apply()
                        }
                        if (selectedChurchId.isNotBlank() && canReceiveNotifications()) {
                            registerPushToken(selectedChurchId)
                        }
                    } catch (error: Exception) {
                        churchError = error.message ?: "Network error"
                    } finally {
                        loadingChurches = false
                    }
                }

                LaunchedEffect(pendingNotificationTab, pendingNotificationChurchId, churches, loadingChurches) {
                    if (loadingChurches || pendingNotificationTab == null) return@LaunchedEffect
                    val targetChurch = pendingNotificationChurchId
                    if (!targetChurch.isNullOrBlank() && churches.any { it.id == targetChurch }) {
                        selectedChurchId = targetChurch
                        getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                            .edit().putString(ZionMessagingService.KEY_CHURCH_ID, targetChurch).apply()
                    }
                    when (pendingNotificationTab) {
                        "events" -> activeTab = ZionTab.EVENTS
                        "songs" -> { activeTab = ZionTab.LIBRARY; libraryType = "songs" }
                        "quotes" -> { activeTab = ZionTab.LIBRARY; libraryType = "quotes" }
                        "home", null -> Unit
                    }
                    pendingNotificationTab = null
                    pendingNotificationChurchId = null
                }

                LaunchedEffect(selectedChurchId, activeTab, libraryType, searchQuery, refreshCounter) {
                    val type = when (activeTab) {
                        ZionTab.LIBRARY -> libraryType
                        ZionTab.EVENTS -> "events"
                        else -> null
                    }
                    if (type != null && selectedChurchId.isNotBlank()) {
                        contentLoading = true
                        contentError = null
                        try {
                            val loaded = withContext(Dispatchers.IO) {
                                ZionApi.fetchContent(type, selectedChurchId, searchQuery.trim())
                            }
                            content = loaded
                            ZionSavedLibrary.cacheContent(
                                this@MainActivity, selectedChurchId, type, searchQuery.trim(), loaded
                            )
                            notice = null
                        } catch (error: Exception) {
                            val cached = ZionSavedLibrary.cachedContent(
                                this@MainActivity, selectedChurchId, type, searchQuery.trim()
                            )
                            if (cached != null) {
                                content = cached
                                contentError = null
                                notice = "Offline mode: showing previously loaded content."
                            } else {
                                content = emptyList()
                                contentError = error.message ?: "Couldn't load content"
                            }
                        } finally {
                            contentLoading = false
                        }
                    } else {
                        content = emptyList()
                        contentError = null
                        contentLoading = false
                    }
                }

                ZionApp(
                    churches = churches,
                    selectedChurchId = selectedChurchId,
                    activeTab = activeTab,
                    libraryType = libraryType,
                    onTabSelected = {
                        activeTab = it
                        searchQuery = ""
                    },
                    onLibraryTypeSelected = {
                        libraryType = it
                        searchQuery = ""
                    },
                    searchQuery = searchQuery,
                    onSearchChanged = { searchQuery = it },
                    onRefresh = { refreshCounter++ },
                    loadingChurches = loadingChurches,
                    churchError = churchError,
                    content = content,
                    contentLoading = contentLoading,
                    contentError = contentError,
                    savedItems = savedItems,
                    pushStatus = pushStatus,
                    notificationDestination = notificationDestination,
                    notice = notice,
                    scheduledReminders = scheduledReminders,
                    onChurchSelected = { church ->
                        selectedChurchId = church.id
                        getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                            .edit().putString(ZionMessagingService.KEY_CHURCH_ID, church.id).apply()
                        if (canReceiveNotifications()) registerPushToken(church.id)
                        else pushStatus = "Church selected. Notifications are off in Android settings."
                    },
                    onToggleSave = { item ->
                        val added = ZionSavedLibrary.toggle(this@MainActivity, item)
                        savedItems = ZionSavedLibrary.load(this@MainActivity)
                        notice = if (added) "Saved on this device." else "Removed from your saved library."
                    },
                    onRemoveSaved = { item ->
                        ZionSavedLibrary.remove(this@MainActivity, item)
                        savedItems = ZionSavedLibrary.load(this@MainActivity)
                        notice = "Removed from your saved library."
                    },
                    onShare = { item -> shareContent(item) },
                    onToggleReminder = { item ->
                        try {
                            val key = reminderKey(item)
                            if (scheduledReminders.contains(key)) {
                                ZionEventReminders.cancel(this@MainActivity, item)
                                scheduledReminders = scheduledReminders - key
                                saveReminderIds(scheduledReminders)
                                notice = "Event reminder cancelled."
                            } else {
                                ZionEventReminders.schedule(this@MainActivity, item)
                                scheduledReminders = scheduledReminders + key
                                saveReminderIds(scheduledReminders)
                                notice = "Reminder scheduled for 30 minutes before the event."
                            }
                        } catch (error: Exception) {
                            notice = error.message ?: "Could not set the event reminder."
                        }
                    },
                    onOpenUrl = { openExternalUrl(it) },
                    onOpenNotificationSettings = { openNotificationSettings() },
                    onOpenSavedItem = { item ->
                        selectedChurchId = item.churchId
                        getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                            .edit().putString(ZionMessagingService.KEY_CHURCH_ID, item.churchId).apply()
                        if (item.type == "events") {
                            activeTab = ZionTab.EVENTS
                        } else {
                            libraryType = item.type.ifBlank { "songs" }
                            activeTab = ZionTab.LIBRARY
                        }
                        searchQuery = ""
                    }
                )
            }
        }

        window.decorView.postDelayed({ requestNotificationPermissionOnFirstLaunch() }, 700)
    }

    override fun onResume() {
        super.onResume()
        if (selectedChurchId.isNotBlank() && canReceiveNotifications()) {
            registerPushToken(selectedChurchId)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readNotificationIntent(intent)
    }

    private fun handleHomeBackPress() {
        val now = System.currentTimeMillis()
        if (now - lastHomeBackPressAt <= 2_000L) {
            finish()
        } else {
            lastHomeBackPressAt = now
            Toast.makeText(this, "Press back again to exit", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestNotificationPermissionOnFirstLaunch() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || canReceiveNotifications()) {
            if (selectedChurchId.isNotBlank()) registerPushToken(selectedChurchId)
            return
        }
        val preferences = getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
        if (!preferences.getBoolean(ZionMessagingService.KEY_NOTIFICATION_PROMPTED, false)) {
            preferences.edit().putBoolean(ZionMessagingService.KEY_NOTIFICATION_PROMPTED, true).apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            pushStatus = "Notifications are off. You can allow them in Android app settings."
        }
    }

    private fun canReceiveNotifications(): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(this).areNotificationsEnabled()
    }

    private fun readNotificationIntent(source: Intent?) {
        val link = source?.getStringExtra("link") ?: return
        val uri = runCatching { Uri.parse(link) }.getOrNull() ?: return
        val tab = uri.getQueryParameter("tab") ?: "home"
        notificationDestination = "Opened from a notification: ${tab.replaceFirstChar { it.uppercase() }}"
        pendingNotificationTab = tab
        pendingNotificationChurchId = uri.getQueryParameter("church_id")
    }

    private fun registerPushToken(churchId: String) {
        if (!canReceiveNotifications()) return
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (!task.isSuccessful) {
                pushStatus = "Firebase token unavailable: ${task.exception?.message ?: "unknown error"}"
                return@addOnCompleteListener
            }
            val token = task.result
            Thread {
                try {
                    ZionApi.registerPushToken(token, churchId)
                    getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                        .edit().putString(ZionMessagingService.KEY_FCM_TOKEN, token)
                        .putString(ZionMessagingService.KEY_CHURCH_ID, churchId).apply()
                    runOnUiThread { pushStatus = "Notifications are on for your selected church." }
                } catch (error: Exception) {
                    runOnUiThread {
                        pushStatus = "Device registration failed: ${error.message ?: "network error"}"
                    }
                }
            }.start()
        }
    }

    private fun openExternalUrl(value: String) {
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return
        if (uri.scheme !in listOf("https", "http")) return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }

    private fun shareContent(item: ZionContentItem) {
        val title = item.title.ifBlank { "Zion Church" }
        val detail = when (item.type) {
            "songs" -> listOf(item.title, item.body).filter { it.isNotBlank() }.joinToString("\n\n")
            "quotes" -> listOf(item.title, item.subtitle).filter { it.isNotBlank() }.joinToString("\n— ")
            else -> listOf(item.title, item.body, item.startAt, item.venue).filter { it.isNotBlank() }.joinToString("\n")
        }
        val tab = item.type.ifBlank { "songs" }
        val link = "https://ziontechnyp.github.io/church-management-platform/user/?church_id=${Uri.encode(item.churchId)}&tab=$tab&item_id=${Uri.encode(item.id)}"
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, "$detail\n\n$link")
        }
        startActivity(Intent.createChooser(send, "Share with"))
    }

    private fun reminderKey(item: ZionContentItem): String = "${item.churchId}:${item.id}"

    private fun loadReminderIds(): Set<String> =
        getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
            .getStringSet("scheduled_event_reminders", emptySet())?.toSet() ?: emptySet()

    private fun saveReminderIds(ids: Set<String>) {
        getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
            .edit().putStringSet("scheduled_event_reminders", ids.toSet()).apply()
    }

    private fun openNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        }
        startActivity(intent)
    }
}

@Composable
private fun ZionApp(
    churches: List<ZionChurch>,
    selectedChurchId: String,
    activeTab: ZionTab,
    libraryType: String,
    onTabSelected: (ZionTab) -> Unit,
    onLibraryTypeSelected: (String) -> Unit,
    searchQuery: String,
    onSearchChanged: (String) -> Unit,
    onRefresh: () -> Unit,
    loadingChurches: Boolean,
    churchError: String?,
    content: List<ZionContentItem>,
    contentLoading: Boolean,
    contentError: String?,
    savedItems: List<ZionContentItem>,
    pushStatus: String,
    notificationDestination: String?,
    notice: String?,
    scheduledReminders: Set<String>,
    onChurchSelected: (ZionChurch) -> Unit,
    onToggleSave: (ZionContentItem) -> Unit,
    onRemoveSaved: (ZionContentItem) -> Unit,
    onShare: (ZionContentItem) -> Unit,
    onToggleReminder: (ZionContentItem) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenSavedItem: (ZionContentItem) -> Unit
) {
    val selectedChurch = churches.firstOrNull { it.id == selectedChurchId }
    Scaffold(
        containerColor = Color(0xFFF6F7FB),
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                ZionTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { onTabSelected(tab) },
                        icon = { Text(tab.symbol, fontWeight = FontWeight.Bold) },
                        label = { Text(tab.label, maxLines = 1) }
                    )
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(42.dp).background(Color(0xFF172554), CircleShape),
                    contentAlignment = Alignment.Center
                ) { Text("Z", color = Color.White, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("ZION", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text("Gospel Ministries", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                }
                Text(
                    selectedChurch?.name ?: "Choose church",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF475569),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            when (activeTab) {
                ZionTab.HOME -> HomeScreen(
                    selectedChurch, churches, loadingChurches, churchError, pushStatus,
                    notificationDestination, notice, onChurchSelected, onOpenNotificationSettings, onTabSelected,
                    onLibraryTypeSelected
                )
                ZionTab.LIBRARY -> ContentScreen(
                    title = "Church library", type = libraryType, church = selectedChurch, items = content,
                    loading = contentLoading, error = contentError, searchQuery = searchQuery,
                    onSearchChanged = onSearchChanged, onRefresh = onRefresh,
                    savedItems = savedItems, scheduledReminders = scheduledReminders,
                    onToggleSave = onToggleSave, onShare = onShare, onToggleReminder = onToggleReminder,
                    onOpenUrl = onOpenUrl, onSelectType = onLibraryTypeSelected
                )
                ZionTab.EVENTS -> ContentScreen(
                    title = "Church events", type = "events", church = selectedChurch, items = content,
                    loading = contentLoading, error = contentError, searchQuery = searchQuery,
                    onSearchChanged = onSearchChanged, onRefresh = onRefresh,
                    savedItems = savedItems, scheduledReminders = scheduledReminders,
                    onToggleSave = onToggleSave, onShare = onShare, onToggleReminder = onToggleReminder,
                    onOpenUrl = onOpenUrl, onSelectType = null
                )
                ZionTab.SAVED -> SavedScreen(
                    items = savedItems, churches = churches,
                    onRemove = onRemoveSaved, onOpen = onOpenSavedItem, onShare = onShare
                )
                ZionTab.SETTINGS -> SettingsScreen(
                    selectedChurch, churches, pushStatus, onChurchSelected, onOpenNotificationSettings
                )
            }
        }
    }
}

@Composable
private fun HomeScreen(
    selectedChurch: ZionChurch?,
    churches: List<ZionChurch>,
    loadingChurches: Boolean,
    churchError: String?,
    pushStatus: String,
    notificationDestination: String?,
    notice: String?,
    onChurchSelected: (ZionChurch) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onTabSelected: (ZionTab) -> Unit,
    onLibraryTypeSelected: (String) -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().background(
                Brush.linearGradient(listOf(Color(0xFF172554), Color(0xFF334E8A))),
                RoundedCornerShape(26.dp)
            ).padding(22.dp)
        ) {
            Column {
                Text("WELCOME TO ZION", color = Color(0xFFBFDBFE), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                Text("Grow in faith.\nStay connected.", color = Color.White,
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(selectedChurch?.name ?: "Choose your church to get started",
                    color = Color(0xFFE2E8F0), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text("Explore", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HomeTile("♫", "Songs", "Worship and lyrics", Modifier.weight(1f)) {
                onLibraryTypeSelected("songs")
                onTabSelected(ZionTab.LIBRARY)
            }
            HomeTile("✦", "Encouragement", "Words for each day", Modifier.weight(1f)) {
                onLibraryTypeSelected("quotes")
                onTabSelected(ZionTab.LIBRARY)
            }
        }
        HomeTile("▣", "Church events", "Services and gatherings", Modifier.fillMaxWidth()) {
            onTabSelected(ZionTab.EVENTS)
        }
        if (selectedChurch == null) {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Select your church", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (loadingChurches) "Loading active churches…" else churchError
                            ?: "Choose the church you attend to see published content and receive updates."
                    )
                    if (churches.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        ChurchPicker(churches, null, onChurchSelected)
                    }
                }
            }
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Your church updates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(pushStatus, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onOpenNotificationSettings) { Text("Notification settings") }
                }
            }
        }
        notificationDestination?.let {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEFF6FF))) {
                Text(it, Modifier.padding(14.dp), color = Color(0xFF1E40AF))
            }
        }
        notice?.let {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEFF6FF))) {
                Text(it, Modifier.padding(14.dp), color = Color(0xFF1E40AF))
            }
        }
        Text("A place for worship, fellowship and growing together.",
            color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun HomeTile(
    symbol: String, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit
) {
    Card(
        onClick = onClick, modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(symbol, color = Color(0xFF3154A4), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ChurchPicker(
    churches: List<ZionChurch>, selected: ZionChurch?, onSelected: (ZionChurch) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(selected?.name ?: "Select your church")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            churches.forEach { church ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(church.name)
                            Text(
                                listOf(church.city, church.state).filter { it.isNotBlank() }.joinToString(", "),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    },
                    onClick = { expanded = false; onSelected(church) }
                )
            }
        }
    }
}

@Composable
private fun ContentScreen(
    title: String,
    type: String,
    church: ZionChurch?,
    items: List<ZionContentItem>,
    loading: Boolean,
    error: String?,
    searchQuery: String,
    onSearchChanged: (String) -> Unit,
    onRefresh: () -> Unit,
    savedItems: List<ZionContentItem>,
    scheduledReminders: Set<String>,
    onToggleSave: (ZionContentItem) -> Unit,
    onShare: (ZionContentItem) -> Unit,
    onToggleReminder: (ZionContentItem) -> Unit,
    onOpenUrl: (String) -> Unit,
    onSelectType: ((String) -> Unit)?
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(church?.name ?: "Choose a church in Home or Settings to view published content.",
            color = Color(0xFF64748B), style = MaterialTheme.typography.bodyMedium)
        if (onSelectType != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                FilterChipButton("Songs", selected = type == "songs") { onSelectType("songs") }
                FilterChipButton("Encouragement", selected = type == "quotes") { onSelectType("quotes") }
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChanged,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Search") },
            placeholder = { Text("Search ${if (type == "quotes") "messages" else type}") }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onRefresh) { Text("Refresh content ↻") }
        }
        when {
            church == null -> EmptyState("Choose your church first",
                "The app shows public content published for your selected church.")
            loading -> EmptyState("Loading…", "Connecting to Zion.")
            error != null -> EmptyState("Couldn't load content", error)
            items.isEmpty() -> EmptyState("Nothing published here yet",
                "Your church administrators will add content here. Try refreshing later.")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(items, key = { "${it.type}:${it.id}" }) { item ->
                    ContentCard(
                        item = item,
                        isSaved = savedItems.any { it.id == item.id && it.type == item.type && it.churchId == item.churchId },
                        isReminderSet = scheduledReminders.contains("${item.churchId}:${item.id}"),
                        onToggleSave = { onToggleSave(item) },
                        onShare = { onShare(item) },
                        onToggleReminder = { onToggleReminder(item) },
                        onOpenUrl = onOpenUrl
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterChipButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick) { Text(label) }
    }
}

@Composable
private fun ContentCard(
    item: ZionContentItem,
    isSaved: Boolean,
    isReminderSet: Boolean,
    onToggleSave: () -> Unit,
    onShare: () -> Unit,
    onToggleReminder: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            val tag = when (item.type) {
                "songs" -> item.subtitle.ifBlank { "Song" }
                "quotes" -> item.subtitle.ifBlank { "Encouragement" }
                else -> "Church event"
            }
            Text(tag, color = Color(0xFF3154A4), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(5.dp))
            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (item.type == "events" && item.startAt.isNotBlank()) {
                Spacer(Modifier.height(5.dp))
                Text("When: ${item.startAt}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
            }
            if (item.type == "songs" && item.body.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(item.body, style = MaterialTheme.typography.bodyMedium)
            }
            if (item.type == "events" && item.body.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(item.body, style = MaterialTheme.typography.bodyMedium)
            }
            if (item.type == "events" && item.venue.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text("Where: ${item.venue}", style = MaterialTheme.typography.bodySmall)
            }
            if (item.audioUrl.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onOpenUrl(item.audioUrl) }) { Text("Listen to audio") }
            }
            if (item.videoUrl.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onOpenUrl(item.videoUrl) }) { Text("Watch video") }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(onClick = onToggleSave) { Text(if (isSaved) "Saved ✓" else "Save") }
                TextButton(onClick = onShare) { Text("Share") }
                if (item.type == "events" && item.startAt.isNotBlank()) {
                    TextButton(onClick = onToggleReminder) {
                        Text(if (isReminderSet) "Cancel reminder" else "Remind me")
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedScreen(
    items: List<ZionContentItem>,
    churches: List<ZionChurch>,
    onRemove: (ZionContentItem) -> Unit,
    onOpen: (ZionContentItem) -> Unit,
    onShare: (ZionContentItem) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text("Saved library", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Saved privately on this device.", color = Color(0xFF64748B))
        Spacer(Modifier.height(12.dp))
        if (items.isEmpty()) {
            EmptyState("Nothing saved yet", "Save songs, encouragement messages and church events to find them here.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(items, key = { "${it.type}:${it.churchId}:${it.id}" }) { item ->
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color.White)
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            val typeLabel = when (item.type) {
                                "songs" -> "Song"
                                "quotes" -> "Encouragement"
                                else -> "Church event"
                            }
                            Text(typeLabel, color = Color(0xFF3154A4), style = MaterialTheme.typography.labelMedium)
                            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (item.body.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(item.body, style = MaterialTheme.typography.bodyMedium, maxLines = 5,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            if (item.subtitle.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(item.subtitle, style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF64748B))
                            }
                            if (item.venue.isNotBlank()) {
                                Text("Venue: ${item.venue}", style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF64748B))
                            }
                            churches.firstOrNull { it.id == item.churchId }?.let {
                                Text(it.name, style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { onOpen(item) }) { Text("Open") }
                                TextButton(onClick = { onShare(item) }) { Text("Share") }
                                TextButton(onClick = { onRemove(item) }) { Text("Remove") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(title: String, message: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✦", color = Color(0xFF3154A4), style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(10.dp))
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(message, color = Color(0xFF64748B), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun SettingsScreen(
    selectedChurch: ZionChurch?,
    churches: List<ZionChurch>,
    pushStatus: String,
    onChurchSelected: (ZionChurch) -> Unit,
    onOpenNotificationSettings: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp)) {
                Text("Your church", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(selectedChurch?.name ?: "No church selected")
                Spacer(Modifier.height(10.dp))
                ChurchPicker(churches, selectedChurch, onChurchSelected)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp)) {
                Text("Notifications", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(pushStatus, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onOpenNotificationSettings) { Text("Manage notification permission") }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp)) {
                Text("Saved content", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Your saved library is stored only on this device.", color = Color(0xFF64748B))
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp)) {
                Text("About Zion", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Zion Gospel Ministries · Version 1.0", color = Color(0xFF64748B))
            }
        }
    }
}
