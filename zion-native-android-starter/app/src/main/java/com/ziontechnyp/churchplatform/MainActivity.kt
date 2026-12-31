package com.ziontechnyp.churchplatform

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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

private enum class ZionTab(val label: String, val apiType: String?) {
    HOME("Home", null),
    SONGS("Songs", "songs"),
    QUOTES("Encouragement", "quotes"),
    EVENTS("Events", "events"),
    SETTINGS("Settings", null)
}

class MainActivity : ComponentActivity() {
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>
    private var pushStatus by mutableStateOf("Preparing notifications…")
    private var notificationDestination by mutableStateOf<String?>(null)
    private var selectedChurchId by mutableStateOf("")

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
                var loadingChurches by remember { mutableStateOf(true) }
                var churchError by remember { mutableStateOf<String?>(null) }
                var content by remember { mutableStateOf(emptyList<ZionContentItem>()) }
                var contentLoading by remember { mutableStateOf(false) }
                var contentError by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(Unit) {
                    try {
                        churches = withContext(Dispatchers.IO) { ZionApi.fetchChurches() }
                        if (selectedChurchId.isNotBlank() && churches.none { it.id == selectedChurchId }) {
                            selectedChurchId = ""
                        }
                        if (selectedChurchId.isNotBlank() && canReceiveNotifications()) registerPushToken(selectedChurchId)
                    } catch (error: Exception) {
                        churchError = error.message ?: "Network error"
                    } finally {
                        loadingChurches = false
                    }
                }

                LaunchedEffect(selectedChurchId, activeTab) {
                    val type = activeTab.apiType
                    if (type != null && selectedChurchId.isNotBlank()) {
                        contentLoading = true
                        contentError = null
                        try {
                            content = withContext(Dispatchers.IO) {
                                ZionApi.fetchContent(type, selectedChurchId)
                            }
                        } catch (error: Exception) {
                            content = emptyList()
                            contentError = error.message ?: "Couldn't load content"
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
                    onTabSelected = { activeTab = it },
                    loadingChurches = loadingChurches,
                    churchError = churchError,
                    content = content,
                    contentLoading = contentLoading,
                    contentError = contentError,
                    pushStatus = pushStatus,
                    notificationDestination = notificationDestination,
                    onChurchSelected = { church ->
                        selectedChurchId = church.id
                        getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                            .edit().putString(ZionMessagingService.KEY_CHURCH_ID, church.id).apply()
                        if (canReceiveNotifications()) registerPushToken(church.id)
                        else pushStatus = "Church selected. Notifications are off in Android settings."
                    },
                    onOpenUrl = { openExternalUrl(it) },
                    onOpenNotificationSettings = { openNotificationSettings() }
                )
            }
        }
        window.decorView.postDelayed({ requestNotificationPermissionOnFirstLaunch() }, 700)
    }

    override fun onResume() {
        super.onResume()
        if (selectedChurchId.isNotBlank() && canReceiveNotifications()) registerPushToken(selectedChurchId)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readNotificationIntent(intent)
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
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(value))) }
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
    onTabSelected: (ZionTab) -> Unit,
    loadingChurches: Boolean,
    churchError: String?,
    content: List<ZionContentItem>,
    contentLoading: Boolean,
    contentError: String?,
    pushStatus: String,
    notificationDestination: String?,
    onChurchSelected: (ZionChurch) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenNotificationSettings: () -> Unit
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
                        icon = { Text(tab.label.take(1), fontWeight = FontWeight.Bold) },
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
                    notificationDestination, onChurchSelected, onOpenNotificationSettings, onTabSelected
                )
                ZionTab.SONGS, ZionTab.QUOTES, ZionTab.EVENTS -> ContentScreen(
                    activeTab, selectedChurch, content, contentLoading, contentError, onOpenUrl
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
    onChurchSelected: (ZionChurch) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onTabSelected: (ZionTab) -> Unit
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
            HomeTile("♫", "Songs", "Worship and lyrics", Modifier.weight(1f)) { onTabSelected(ZionTab.SONGS) }
            HomeTile("✦", "Encouragement", "Daily inspiration", Modifier.weight(1f)) { onTabSelected(ZionTab.QUOTES) }
        }
        HomeTile("▣", "Church events", "Upcoming gatherings", Modifier.fillMaxWidth()) {
            onTabSelected(ZionTab.EVENTS)
        }
        if (selectedChurch == null) {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Select your church", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(if (loadingChurches) "Loading active churches…" else churchError
                        ?: "Choose the church you attend to see its content and receive updates.")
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
                            Text(listOf(church.city, church.state).filter { it.isNotBlank() }.joinToString(", "),
                                style = MaterialTheme.typography.bodySmall)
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
    tab: ZionTab, selectedChurch: ZionChurch?, items: List<ZionContentItem>,
    loading: Boolean, error: String?, onOpenUrl: (String) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp)) {
        Text(tab.label, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(selectedChurch?.name ?: "Choose a church in Home or Settings to see its content.",
            color = Color(0xFF64748B), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(14.dp))
        when {
            selectedChurch == null -> EmptyState("Choose your church first",
                "The app shows content published for your selected church.")
            loading -> EmptyState("Loading ${tab.label.lowercase()}…", "Connecting to Zion.")
            error != null -> EmptyState("Couldn't load content", error)
            items.isEmpty() -> EmptyState("Nothing published yet",
                "New ${tab.label.lowercase()} will appear here when your church publishes them.")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(items) { item -> ContentCard(item, onOpenUrl) }
            }
        }
    }
}

@Composable
private fun ContentCard(item: ZionContentItem, onOpenUrl: (String) -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(item.title.ifBlank { "Zion update" }, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            if (item.subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(item.subtitle, color = Color(0xFF64748B), style = MaterialTheme.typography.labelMedium)
            }
            if (item.body.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(item.body, style = MaterialTheme.typography.bodyMedium)
            }
            if (item.venue.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text("Venue: ${item.venue}", style = MaterialTheme.typography.bodySmall)
            }
            val actionUrl = item.audioUrl.ifBlank { item.videoUrl }
            if (actionUrl.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Button(onClick = { onOpenUrl(actionUrl) }) {
                    Text(if (item.audioUrl.isNotBlank()) "Open audio" else "Watch video")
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
    selectedChurch: ZionChurch?, churches: List<ZionChurch>, pushStatus: String,
    onChurchSelected: (ZionChurch) -> Unit, onOpenNotificationSettings: () -> Unit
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
                Text("About Zion", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Zion Gospel Ministries · Version 1.0", color = Color(0xFF64748B))
            }
        }
    }
}
