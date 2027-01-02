package com.ziontechnyp.churchplatform

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessaging
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ZION_DEFAULT_LOGO = "https://ziontechnyp.github.io/church-management-platform/user/zion-logo.webp"

private enum class ZionTab(val label: String, val symbol: String) {
    HOME("Home", "⌂"),
    LIBRARY("Library", "♫"),
    CHAT("AI Chat", "✧"),
    EVENTS("Events", "▣"),
    MORE("More", "•••"),
    QUIZZES("Quizzes", "?"),
    PRAYER("Prayer", "♡"),
    CHURCHES("Churches", "⌖"),
    SETTINGS("About", "⚙"),
    ACCOUNT("Account", "♙"),
    DONATE("Give", "₹")
}

class MainActivity : ComponentActivity() {
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>
    private var notificationDestination by mutableStateOf<String?>(null)
    private var pendingNotificationTab by mutableStateOf<String?>(null)
    private var pendingNotificationChurchId by mutableStateOf<String?>(null)
    private var pendingNotificationTitle by mutableStateOf<String?>(null)
    private var selectedChurchId by mutableStateOf("")
    private var lastHomeBackPressAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        ZionNotificationChannels.create(this)
        readNotificationIntent(intent)
        selectedChurchId = getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
            .getString(ZionMessagingService.KEY_CHURCH_ID, "").orEmpty()

        notificationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            val preferences = getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
            if (granted && preferences.getBoolean(ZionMessagingService.KEY_AUDIENCE_PROMPTED, false)) {
                registerPushToken(selectedChurchId)
            }
        }

        setContent {
            MaterialTheme {
                var churches by remember { mutableStateOf(emptyList<ZionChurch>()) }
                var showAudiencePrompt by remember { mutableStateOf(false) }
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
                var quizFeedback by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
                var prayerStatus by remember { mutableStateOf<String?>(null) }
                var prayerSubmitting by remember { mutableStateOf(false) }

                BackHandler(enabled = true) {
                    when (activeTab) {
                        ZionTab.HOME -> handleHomeBackPress()
                        ZionTab.LIBRARY, ZionTab.EVENTS, ZionTab.MORE -> {
                            lastHomeBackPressAt = 0L
                            activeTab = ZionTab.HOME
                            searchQuery = ""
                        }
                        else -> {
                            lastHomeBackPressAt = 0L
                            activeTab = ZionTab.MORE
                            searchQuery = ""
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    try {
                        churches = withContext(Dispatchers.IO) { ZionApi.fetchChurches() }
                        if (selectedChurchId.isNotBlank() && churches.none { it.id == selectedChurchId }) {
                            // A removed/inactive church falls back to the independent-user audience.
                            selectedChurchId = ""
                            getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                                .edit().putString(ZionMessagingService.KEY_CHURCH_ID, "").apply()
                        }
                        // Ask once on first open; the person can choose a church or continue as Others.
                        val preferences = getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                        if (!preferences.getBoolean(ZionMessagingService.KEY_AUDIENCE_PROMPTED, false)) {
                            showAudiencePrompt = true
                        } else if (canReceiveNotifications()) {
                            registerPushToken(selectedChurchId)
                        }
                    } catch (error: Exception) {
                        churchError = error.message ?: "Network error"
                    } finally {
                        loadingChurches = false
                    }
                }

                LaunchedEffect(pendingNotificationTab, pendingNotificationChurchId, pendingNotificationTitle, churches, loadingChurches) {
                    if (loadingChurches || pendingNotificationTab == null) return@LaunchedEffect
                    val targetChurch = pendingNotificationChurchId
                    if (!targetChurch.isNullOrBlank() && churches.any { it.id == targetChurch }) {
                        selectChurch(targetChurch)
                    }
                    when (pendingNotificationTab) {
                        "events" -> activeTab = ZionTab.EVENTS
                        "songs" -> { libraryType = "songs"; activeTab = ZionTab.LIBRARY }
                        "quotes" -> { libraryType = "songs"; activeTab = ZionTab.LIBRARY }
                        "verses" -> { libraryType = "verses"; activeTab = ZionTab.LIBRARY }
                        "bible" -> { libraryType = "verses"; activeTab = ZionTab.LIBRARY }
                        "quizzes" -> activeTab = ZionTab.QUIZZES
                        "audiobooks" -> { libraryType = "audiobooks"; activeTab = ZionTab.LIBRARY }
                        "videos" -> { libraryType = "videos"; activeTab = ZionTab.LIBRARY }
                        "groups" -> { libraryType = "groups"; activeTab = ZionTab.LIBRARY }
                        "home", null -> activeTab = ZionTab.HOME
                    }
                    pendingNotificationTitle?.takeIf { it.isNotBlank() }?.let { searchQuery = it }
                    pendingNotificationTab = null
                    pendingNotificationChurchId = null
                    pendingNotificationTitle = null
                }

                LaunchedEffect(selectedChurchId, activeTab, libraryType, searchQuery, refreshCounter) {
                    val type = when (activeTab) {
                        ZionTab.LIBRARY -> libraryType
                        ZionTab.EVENTS -> "events"
                        ZionTab.QUIZZES -> "quizzes"
                        else -> null
                    }
                    if (type != null) {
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
                            if (type == "quizzes") {
                                quizFeedback = quizFeedback.filterKeys { key -> loaded.any { it.id == key } }
                            }
                            contentError = null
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
                    onTabSelected = { tab ->
                        activeTab = tab
                        searchQuery = ""
                        if (tab != ZionTab.PRAYER) prayerStatus = null
                    },
                    onLibraryTypeSelected = { type ->
                        libraryType = type
                        searchQuery = ""
                        activeTab = ZionTab.LIBRARY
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
                    notificationDestination = notificationDestination,
                    notice = notice,
                    scheduledReminders = scheduledReminders,
                    quizFeedback = quizFeedback,
                    prayerStatus = prayerStatus,
                    prayerSubmitting = prayerSubmitting,
                    showAudiencePrompt = showAudiencePrompt,
                    onChurchSelected = { church ->
                        selectChurch(church?.id.orEmpty())
                        showAudiencePrompt = false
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
                    onSubmitQuiz = { item, answers ->
                        quizFeedback = quizFeedback + (item.id to "Submitting your answers…")
                        Thread {
                            val feedback = try {
                                val result = ZionApi.submitQuiz(item.id, answers)
                                "Score: ${result.optInt("score")}/${result.optInt("max_score")} · ${result.optInt("correct_count")}/${result.optInt("total_questions")} correct."
                            } catch (error: Exception) {
                                "Could not submit: ${error.message ?: "Network error"}"
                            }
                            runOnUiThread { quizFeedback = quizFeedback + (item.id to feedback) }
                        }.start()
                    },
                    onSubmitPrayer = { fields, isPrivate ->
                        prayerSubmitting = true
                        prayerStatus = null
                        Thread {
                            val resultMessage = try {
                                val requestFields = fields.toMutableMap()
                                if (selectedChurchId.isNotBlank()) requestFields["church_id"] = selectedChurchId
                                ZionApi.submitPrayerRequest(requestFields, isPrivate)
                                    .optString("message", "Your request was submitted.")
                            } catch (error: Exception) {
                                "Could not submit the prayer request: ${error.message ?: "Network error"}"
                            }
                            runOnUiThread {
                                prayerSubmitting = false
                                prayerStatus = resultMessage
                            }
                        }.start()
                    },
                    onOpenUrl = { openExternalUrl(it) },
                    onCallPhone = { dialChurchPhone(it) },
                    onOpenChurchMap = { church -> openChurchMap(church) },
                    onOpenSavedItem = { item ->
                        selectChurch(item.churchId)
                        when (item.type) {
                            "events" -> activeTab = ZionTab.EVENTS
                            "verses" -> { libraryType = "verses"; activeTab = ZionTab.LIBRARY }
                            "quizzes" -> activeTab = ZionTab.QUIZZES
                            "audiobooks", "videos", "groups" -> {
                                libraryType = item.type
                                activeTab = ZionTab.LIBRARY
                            }
                            else -> {
                                libraryType = item.type.ifBlank { "songs" }
                                activeTab = ZionTab.LIBRARY
                            }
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
        val preferences = getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
        if (preferences.getBoolean(ZionMessagingService.KEY_AUDIENCE_PROMPTED, false) && canReceiveNotifications()) {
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

    private fun selectChurch(churchId: String) {
        selectedChurchId = churchId
        getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
            .edit()
            .putString(ZionMessagingService.KEY_CHURCH_ID, churchId)
            .putBoolean(ZionMessagingService.KEY_AUDIENCE_PROMPTED, true)
            .apply()
        requestNotificationPermissionOnFirstLaunch()
    }

    private fun requestNotificationPermissionOnFirstLaunch() {
        val preferences = getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
        // Ask Android for notification permission only after the person has chosen a church or Others.
        if (!preferences.getBoolean(ZionMessagingService.KEY_AUDIENCE_PROMPTED, false)) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || canReceiveNotifications()) {
            registerPushToken(selectedChurchId)
            return
        }
        if (!preferences.getBoolean(ZionMessagingService.KEY_NOTIFICATION_PROMPTED, false)) {
            preferences.edit().putBoolean(ZionMessagingService.KEY_NOTIFICATION_PROMPTED, true).apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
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
        pendingNotificationTitle = uri.getQueryParameter("item_title")
    }

    private fun registerPushToken(churchId: String) {
        if (!canReceiveNotifications()) return
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (!task.isSuccessful) return@addOnCompleteListener
            val token = task.result
            Thread {
                runCatching {
                    ZionApi.registerPushToken(token, churchId)
                    getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                        .edit().putString(ZionMessagingService.KEY_FCM_TOKEN, token)
                        .putString(ZionMessagingService.KEY_CHURCH_ID, churchId).apply()
                }
            }.start()
        }
    }

    private fun openExternalUrl(value: String) {
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return
        if (uri.scheme !in listOf("https", "http")) return
        val host = uri.host.orEmpty().lowercase()
        val extension = uri.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
        val embeddedMedia = host == "youtu.be" || host.contains("youtube.com") ||
            host.contains("vimeo.com") || host.contains("dailymotion.com") ||
            host.contains("facebook.com") || host.contains("fb.watch") ||
            extension in listOf("mp3", "m4a", "aac", "ogg", "wav", "mp4", "webm", "ogv", "m4v")
        if (embeddedMedia) {
            startActivity(Intent(this, ZionMediaPlayerActivity::class.java)
                .putExtra(ZionMediaPlayerActivity.EXTRA_URL, value)
                .putExtra(ZionMediaPlayerActivity.EXTRA_TITLE, "Zion media"))
        } else runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }

    private fun dialChurchPhone(value: String) {
        val number = value.trim()
        if (number.filter { it.isDigit() }.length < 6) {
            Toast.makeText(this, "A valid church phone number is not configured.", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))) }
            .onFailure { Toast.makeText(this, "Could not open the phone dialer.", Toast.LENGTH_SHORT).show() }
    }

    private fun openChurchMap(church: ZionChurch) {
        val query = if (church.latitude != null && church.longitude != null) {
            "${church.latitude},${church.longitude}"
        } else {
            listOf(church.name, church.addressLine1, church.addressLine2, church.city, church.state, church.postalCode, church.country)
                .filter { it.isNotBlank() }.joinToString(", ")
        }
        openExternalUrl("https://www.google.com/maps/search/?api=1&query=${Uri.encode(query)}")
    }

    private fun shareContent(item: ZionContentItem) {
        val title = item.title.ifBlank { "Zion Church" }
        val detail = when (item.type) {
            "songs" -> listOf(item.title, item.body).filter { it.isNotBlank() }.joinToString("\n\n")
            "quotes", "verses" -> listOf(item.title, item.body).filter { it.isNotBlank() }.joinToString("\n\n")
            else -> listOf(item.title, item.body, item.startAt, item.venue).filter { it.isNotBlank() }.joinToString("\n")
        }
        val tab = when (item.type) {
            "verses" -> "verses"
            else -> item.type.ifBlank { "songs" }
        }
        val audienceQuery = if (item.churchId.isBlank()) "audience=OTHERS" else "church_id=${Uri.encode(item.churchId)}"
        val link = "https://ziontechnyp.github.io/church-management-platform/user/?$audienceQuery&tab=$tab&item_id=${Uri.encode(item.id)}"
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
    notificationDestination: String?,
    notice: String?,
    scheduledReminders: Set<String>,
    quizFeedback: Map<String, String>,
    prayerStatus: String?,
    prayerSubmitting: Boolean,
    showAudiencePrompt: Boolean,
    onChurchSelected: (ZionChurch?) -> Unit,
    onToggleSave: (ZionContentItem) -> Unit,
    onRemoveSaved: (ZionContentItem) -> Unit,
    onShare: (ZionContentItem) -> Unit,
    onToggleReminder: (ZionContentItem) -> Unit,
    onSubmitQuiz: (ZionContentItem, Map<String, String>) -> Unit,
    onSubmitPrayer: (Map<String, String>, Boolean) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCallPhone: (String) -> Unit,
    onOpenChurchMap: (ZionChurch) -> Unit,
    onOpenSavedItem: (ZionContentItem) -> Unit
) {
    val selectedChurch = churches.firstOrNull { it.id == selectedChurchId }
    var showContactOptions by remember { mutableStateOf(false) }
    val contactPhone = selectedChurch?.phone.orEmpty().trim()
    val phoneDigits = contactPhone.filter { it.isDigit() }
    val whatsappNumber = if (phoneDigits.length == 10) "91" + phoneDigits else phoneDigits
    val mainTabs = listOf(ZionTab.HOME, ZionTab.LIBRARY, ZionTab.EVENTS, ZionTab.MORE)
    val selectedNavTab = if (activeTab in listOf(
            ZionTab.QUIZZES, ZionTab.PRAYER, ZionTab.CHURCHES, ZionTab.SETTINGS, ZionTab.ACCOUNT, ZionTab.DONATE, ZionTab.CHAT
        )) ZionTab.MORE else activeTab

    if (showAudiencePrompt) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Which church do you attend?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Choose your church to receive its published updates. You can also use Zion without belonging to a church.")
                    if (loadingChurches && churches.isEmpty()) {
                        Text("Loading church list…", color = Color(0xFF64748B))
                    } else if (!churchError.isNullOrBlank() && churches.isEmpty()) {
                        Text(churchError, color = Color(0xFFB45309))
                    } else {
                        ChurchPicker(churches, selectedChurch, onChurchSelected)
                    }
                    Text("Not part of a church? Continue as Others. You can change this choice later in About.",
                        color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { onChurchSelected(null) }) { Text("Continue as Others") }
            }
        )
    }

    Scaffold(
        containerColor = Color(0xFFF6F7FB),
        floatingActionButton = {
            if (activeTab == ZionTab.HOME) {
                SmallFloatingActionButton(
                    onClick = { onTabSelected(ZionTab.CHAT); onSearchChanged("") },
                    containerColor = Color(0xFF174C4A),
                    contentColor = Color.White
                ) {
                    Text("✧", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                mainTabs.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedNavTab == tab,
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
                AsyncImage(
                    model = selectedChurch?.photoUrl?.takeIf { it.isNotBlank() } ?: ZION_DEFAULT_LOGO,
                    contentDescription = "Zion Gospel Ministries logo",
                    modifier = Modifier.size(48.dp),
                    contentScale = ContentScale.Fit
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("ZION", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text("Gospel Ministries", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                }
                Text(
                    selectedChurch?.name ?: "Others",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF475569),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (activeTab == ZionTab.HOME) {
                    TextButton(onClick = { showContactOptions = true }) {
                        Text("💬", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(240)) + slideInVertically(animationSpec = tween(240)) { it / 22 })
                        .togetherWith(fadeOut(animationSpec = tween(170)) + slideOutVertically(animationSpec = tween(170)) { -it / 28 })
                },
                label = "zion-tab-transition"
            ) { displayedTab ->
                when (displayedTab) {
                ZionTab.HOME -> HomeScreen(
                    selectedChurch, churches, loadingChurches, churchError,
                    notificationDestination, notice, onChurchSelected, onTabSelected, onLibraryTypeSelected
                )
                ZionTab.LIBRARY -> ContentScreen(
                    title = "Church library", type = libraryType, church = selectedChurch, items = content,
                    loading = contentLoading, error = contentError, searchQuery = searchQuery,
                    onSearchChanged = onSearchChanged, onRefresh = onRefresh,
                    savedItems = savedItems, scheduledReminders = scheduledReminders,
                    onToggleSave = onToggleSave, onShare = onShare, onToggleReminder = onToggleReminder,
                    onOpenUrl = onOpenUrl, onSelectType = onLibraryTypeSelected
                )
                ZionTab.CHAT -> ZionAIChatScreen()
                ZionTab.ACCOUNT -> ZionAccountScreen(selectedChurchId, selectedChurch?.name)
                ZionTab.DONATE -> ZionDonationScreen(selectedChurchId, selectedChurch?.name)
                ZionTab.EVENTS -> ContentScreen(
                    title = "Church events", type = "events", church = selectedChurch, items = content,
                    loading = contentLoading, error = contentError, searchQuery = searchQuery,
                    onSearchChanged = onSearchChanged, onRefresh = onRefresh,
                    savedItems = savedItems, scheduledReminders = scheduledReminders,
                    onToggleSave = onToggleSave, onShare = onShare, onToggleReminder = onToggleReminder,
                    onOpenUrl = onOpenUrl, onSelectType = null
                )
                ZionTab.QUIZZES -> QuizScreen(
                    church = selectedChurch, items = content, loading = contentLoading, error = contentError,
                    feedback = quizFeedback, onSubmit = onSubmitQuiz, onRefresh = onRefresh
                )
                ZionTab.PRAYER -> PrayerRequestScreen(
                    church = selectedChurch, status = prayerStatus, submitting = prayerSubmitting,
                    onSubmit = onSubmitPrayer
                )
                ZionTab.CHURCHES -> ChurchDirectoryScreen(
                    churches = churches, selectedChurchId = selectedChurchId,
                    onSelect = onChurchSelected, onOpenMap = onOpenChurchMap, onOpenUrl = onOpenUrl
                )
                ZionTab.MORE -> MoreScreen(onNavigate = onTabSelected)
                ZionTab.SETTINGS -> SettingsScreen(
                    selectedChurch, churches, onChurchSelected
                )
            }
            }
        }
    }
    if (showContactOptions) {
        AlertDialog(
            onDismissRequest = { showContactOptions = false },
            title = { Text(if (selectedChurch != null) "Contact " + selectedChurch.name else "Contact Zion") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (contactPhone.isBlank()) "Add a phone number in Admin → Churches to enable WhatsApp and phone contact."
                        else contactPhone,
                        color = Color(0xFF64748B)
                    )
                    OutlinedButton(
                        onClick = {
                            showContactOptions = false
                            if (whatsappNumber.isNotBlank()) onOpenUrl("https://wa.me/" + whatsappNumber)
                        },
                        enabled = whatsappNumber.length >= 10,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Chat on WhatsApp") }
                    OutlinedButton(
                        onClick = {
                            showContactOptions = false
                            if (contactPhone.isNotBlank()) onCallPhone(contactPhone)
                        },
                        enabled = contactPhone.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Call phone") }
                }
            },
            confirmButton = { TextButton(onClick = { showContactOptions = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun HomeScreen(
    selectedChurch: ZionChurch?,
    churches: List<ZionChurch>,
    loadingChurches: Boolean,
    churchError: String?,
    notificationDestination: String?,
    notice: String?,
    onChurchSelected: (ZionChurch?) -> Unit,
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
                Text(selectedChurch?.welcomeMessage?.takeIf { it.isNotBlank() } ?: "Grow in faith.\nStay connected.", color = Color.White,
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(selectedChurch?.name ?: "Choose your church to get started",
                    color = Color(0xFFE2E8F0), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text("Explore your church", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HomeTile("♫", "Songs", "Lyrics and worship", Modifier.weight(1f)) {
                onLibraryTypeSelected("songs")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HomeTile("♫", "Audiobooks", "Audio teachings", Modifier.weight(1f)) {
                onLibraryTypeSelected("audiobooks")
            }
            HomeTile("▶", "Videos", "Sermons and media", Modifier.weight(1f)) {
                onLibraryTypeSelected("videos")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HomeTile("✝", "Daily verse", "Published verses", Modifier.weight(1f)) {
                onLibraryTypeSelected("verses")
            }
            HomeTile("?", "Bible quizzes", "Learn and test", Modifier.weight(1f)) {
                onTabSelected(ZionTab.QUIZZES)
            }
        }
        HomeTile("▣", "Church events", "Services and gatherings", Modifier.fillMaxWidth()) {
            onTabSelected(ZionTab.EVENTS)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HomeTile("♡", "Prayer request", "Share a request privately", Modifier.weight(1f)) {
                onTabSelected(ZionTab.PRAYER)
            }
            HomeTile("⌖", "Church locations", "Find a nearby church", Modifier.weight(1f)) {
                onTabSelected(ZionTab.CHURCHES)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Your content audience", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    if (selectedChurch == null) {
                        "Others — you are not part of a church. You can still use Zion and see content published for Others and everyone."
                    } else {
                        "You are connected to ${selectedChurch.name}. Church-specific content and updates will appear here."
                    },
                    color = Color(0xFF64748B)
                )
                if (loadingChurches && churches.isEmpty()) {
                    Text("Loading church choices…", color = Color(0xFF64748B))
                } else if (!churchError.isNullOrBlank() && churches.isEmpty()) {
                    Text(churchError, color = Color(0xFFB45309))
                }
                ChurchPicker(churches, selectedChurch, onChurchSelected)
                Text("Church membership is not required. Choose Others if you do not belong to a listed church.",
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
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
private fun MoreScreen(onNavigate: (ZionTab) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("More from Zion", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Church directory, prayer, quizzes and account options.", color = Color(0xFF64748B))
        MoreRow("✧", "Zion AI", "Friendly chat and detailed answers when you ask") { onNavigate(ZionTab.CHAT) }
        MoreRow("?", "Quizzes and activities", "Answer published church quizzes") { onNavigate(ZionTab.QUIZZES) }
        MoreRow("♡", "Prayer requests", "Send a private request to your church") { onNavigate(ZionTab.PRAYER) }
        MoreRow("⌖", "Church directory", "Addresses and map directions") { onNavigate(ZionTab.CHURCHES) }
        MoreRow("⚙", "About and church settings", "Choose a church or use Zion as Others") { onNavigate(ZionTab.SETTINGS) }
        MoreRow("♙", "My account", "Sign in or manage your member profile") { onNavigate(ZionTab.ACCOUNT) }
        MoreRow("₹", "Give / Donate", "Support your church using your UPI app") { onNavigate(ZionTab.DONATE) }
    }
}

@Composable
private fun MoreRow(symbol: String, title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(symbol, color = Color(0xFF3154A4), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
            }
            Text("›", color = Color(0xFF64748B), style = MaterialTheme.typography.headlineMedium)
        }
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
    churches: List<ZionChurch>, selected: ZionChurch?, onSelected: (ZionChurch?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(selected?.name ?: "Others — I am not part of a church")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text("Others — I am not part of a church")
                        Text("Use Zion without joining a church", style = MaterialTheme.typography.bodySmall)
                    }
                },
                onClick = { expanded = false; onSelected(null) }
            )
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
        Text(church?.name ?: "Others — content shared with non-church users.",
            color = Color(0xFF64748B), style = MaterialTheme.typography.bodyMedium)
        if (onSelectType != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 10.dp)
            ) {
                listOf(
                    "songs" to "Songs",
                    "verses" to "Daily verses",
                    "audiobooks" to "Audiobooks",
                    "videos" to "Videos",
                    "groups" to "Groups"
                ).forEach { (key, label) ->
                    FilterChipButton(label, selected = type == key) { onSelectType(key) }
                }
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
            loading -> EmptyState("Loading…", "Connecting to Zion.")
            error != null -> EmptyState("Couldn't load content", error)
            items.isEmpty() -> EmptyState("Nothing published here yet",
                "Your church administrators will add content here. Check again soon.")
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
    if (selected) Button(onClick = onClick) { Text(label) }
    else OutlinedButton(onClick = onClick) { Text(label) }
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
                "quotes" -> "Encouragement"
                "events" -> "Church event"
                "verses" -> "Daily Bible verse"
                "audiobooks" -> "Audiobook"
                "videos" -> "Video"
                "groups" -> "Church group"
                else -> item.subtitle
            }
            Text(tag, color = Color(0xFF3154A4), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(5.dp))
            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (item.subtitle.isNotBlank() && item.type !in listOf("songs", "quotes")) {
                Spacer(Modifier.height(4.dp))
                Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
            }
            if (item.body.isNotBlank() && item.type != "events" && item.type != "groups") {
                Spacer(Modifier.height(10.dp))
                Text(item.body, style = MaterialTheme.typography.bodyMedium)
            }
            if (item.type == "events") {
                if (item.startAt.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text("When: ${item.startAt}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                }
                if (item.body.isNotBlank()) Text(item.body, style = MaterialTheme.typography.bodyMedium)
                if (item.venue.isNotBlank()) Text("Where: ${item.venue}", style = MaterialTheme.typography.bodySmall)
            }
            if (item.type == "groups" && item.body.isNotBlank()) Text(item.body, style = MaterialTheme.typography.bodyMedium)
            if (item.audioUrl.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onOpenUrl(item.audioUrl) }) {
                    Text(if (item.type == "audiobooks") "Listen to audiobook" else "Listen to audio")
                }
            }
            if (item.videoUrl.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onOpenUrl(item.videoUrl) }) { Text("Watch video") }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
private fun QuizScreen(
    church: ZionChurch?,
    items: List<ZionContentItem>,
    loading: Boolean,
    error: String?,
    feedback: Map<String, String>,
    onSubmit: (ZionContentItem, Map<String, String>) -> Unit,
    onRefresh: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text("Quizzes & activities", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(church?.name ?: "Others — quizzes shared with non-church users.", color = Color(0xFF64748B))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onRefresh) { Text("Refresh ↻") }
        }
        when {
            loading -> EmptyState("Loading quizzes…", "Connecting to Zion.")
            error != null -> EmptyState("Couldn't load quizzes", error)
            items.isEmpty() -> EmptyState("No quizzes published yet", "Your church will publish activities here.")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(items, key = { it.id }) { item ->
                    QuizCard(item, feedback[item.id], onSubmit)
                }
            }
        }
    }
}

@Composable
private fun QuizCard(
    item: ZionContentItem,
    feedback: String?,
    onSubmit: (ZionContentItem, Map<String, String>) -> Unit
) {
    var answers by remember(item.id) { mutableStateOf(emptyMap<String, String>()) }
    val questions = item.quizQuestions.ifEmpty {
        listOf(ZionQuizQuestion(item.id + "_legacy", 1, item.questionText.ifBlank { item.title },
            if (item.activityType == "ANSWER") "TEXT" else "MCQ", item.answerOptions, 1))
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (item.body.isNotBlank()) Text(item.body, color = Color(0xFF64748B))
            questions.forEachIndexed { index, question ->
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text((index + 1).toString() + ". " + question.questionText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (question.questionType == "TEXT" || question.answerOptions.isEmpty()) {
                        OutlinedTextField(
                            value = answers[question.id].orEmpty(),
                            onValueChange = { answers = answers + (question.id to it) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Your answer") }
                        )
                    } else {
                        question.answerOptions.forEach { option ->
                            OutlinedButton(onClick = { answers = answers + (question.id to option) }, modifier = Modifier.fillMaxWidth()) {
                                Text(if (answers[question.id] == option) "● " + option else option)
                            }
                        }
                    }
                }
            }
            Button(onClick = { onSubmit(item, answers) },
                enabled = questions.all { !answers[it.id].isNullOrBlank() }, modifier = Modifier.fillMaxWidth()) {
                Text("Submit all answers (" + answers.size + "/" + questions.size + ")")
            }
            feedback?.let { Text(it, color = Color(0xFF475569)) }
        }
    }
}

@Composable
private fun PrayerChoiceField(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    onSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == value }?.second ?: value
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label: $selectedLabel")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.second) },
                    onClick = { expanded = false; onSelected(option.first) }
                )
            }
        }
    }
}

@Composable
private fun PrayerRequestScreen(
    church: ZionChurch?,
    status: String?,
    submitting: Boolean,
    onSubmit: (Map<String, String>, Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("OTHER") }
    var urgency by remember { mutableStateOf("NORMAL") }
    var preferredContact by remember { mutableStateOf("NONE") }
    var requestText by remember { mutableStateOf("") }
    var keepPrivate by remember { mutableStateOf(true) }
    var validation by remember { mutableStateOf("") }

    val categories = listOf(
        "HEALTH" to "Health",
        "FAMILY" to "Family",
        "WORK_STUDY" to "Work / studies",
        "FINANCIAL" to "Financial needs",
        "SPIRITUAL" to "Spiritual growth",
        "THANKSGIVING" to "Thanksgiving",
        "OTHER" to "Other"
    )
    val priorities = listOf("NORMAL" to "Normal", "URGENT" to "Urgent")
    val contacts = listOf(
        "NONE" to "No response needed",
        "EMAIL" to "Email",
        "PHONE" to "Phone call",
        "WHATSAPP" to "WhatsApp"
    )

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Prayer request", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(church?.name ?: "Others — not part of a church", color = Color(0xFF64748B))
        Card(colors = CardDefaults.cardColors(containerColor = if (church == null) Color(0xFFEFF6FF) else Color.White)) {
            Text(
                if (church == null) {
                    "You can send a prayer request without joining a church or creating an account. It will be received by the Zion central prayer team."
                } else {
                    "Your request will be sent to the prayer team of ${church.name}."
                },
                Modifier.padding(14.dp), color = Color(0xFF475569)
            )
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("How can we pray with you?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(80) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Your name (optional)") }
                )
                OutlinedTextField(
                    value = email, onValueChange = { email = it.take(190) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Email (optional)") }
                )
                OutlinedTextField(
                    value = phone, onValueChange = { phone = it.take(40) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Phone number (optional)") }
                )
                OutlinedTextField(
                    value = city, onValueChange = { city = it.take(100) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("City (optional)") }
                )
                PrayerChoiceField("Prayer category", category, categories) { category = it }
                PrayerChoiceField("Priority", urgency, priorities) { urgency = it }
                PrayerChoiceField("Preferred response", preferredContact, contacts) { preferredContact = it }
                Text(
                    "Contact details are optional. Choose a response method only when you would like the prayer team to contact you.",
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = requestText, onValueChange = { requestText = it.take(1500) },
                    modifier = Modifier.fillMaxWidth(), minLines = 5,
                    label = { Text("Write your prayer request") },
                    placeholder = { Text("Share what you would like the prayer team to pray for…") }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = keepPrivate, onCheckedChange = { keepPrivate = it })
                    Column {
                        Text("Keep this request private", fontWeight = FontWeight.SemiBold)
                        Text("Only the prayer team can view private requests.", style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF64748B))
                    }
                }
                if (validation.isNotBlank()) {
                    Text(validation, color = Color(0xFFB45309), style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = {
                        validation = when {
                            requestText.trim().length < 10 -> "Please write at least 10 characters."
                            preferredContact == "EMAIL" && email.isBlank() -> "Enter an email address or choose No response needed."
                            preferredContact in listOf("PHONE", "WHATSAPP") && phone.isBlank() -> "Enter a phone number or choose No response needed."
                            preferredContact == "EMAIL" && !android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches() -> "Enter a valid email address."
                            else -> ""
                        }
                        if (validation.isBlank()) {
                            onSubmit(
                                mapOf(
                                    "display_name" to name.trim(),
                                    "requester_email" to email.trim(),
                                    "requester_phone" to phone.trim(),
                                    "requester_city" to city.trim(),
                                    "category" to category,
                                    "urgency" to urgency,
                                    "preferred_contact" to preferredContact,
                                    "request_text" to requestText.trim()
                                ),
                                keepPrivate
                            )
                        }
                    },
                    enabled = requestText.trim().length >= 10 && !submitting,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (submitting) "Submitting…" else "Send prayer request") }
            }
        }
        status?.let {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEFF6FF))) {
                Text(it, Modifier.padding(14.dp), color = Color(0xFF1E40AF))
            }
            if (it.startsWith("Your prayer request was") || it.startsWith("Your request was")) {
                Button(
                    onClick = {
                        requestText = ""; name = ""; email = ""; phone = ""; city = ""; validation = ""
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Write another request") }
            }
        }
        Text(
            "Requests go to your selected church prayer team, or to the Zion central prayer team when you are using Others. Never include passwords or financial account details.",
            color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun ChurchDirectoryScreen(
    churches: List<ZionChurch>,
    selectedChurchId: String,
    onSelect: (ZionChurch) -> Unit,
    onOpenMap: (ZionChurch) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text("Church directory", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Find a Zion church and open directions.", color = Color(0xFF64748B))
        Spacer(Modifier.height(12.dp))
        if (churches.isEmpty()) {
            EmptyState("No churches available", "Please reconnect and refresh the app.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(churches, key = { it.id }) { church ->
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color.White)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (church.photoUrl.isNotBlank()) {
                                AsyncImage(
                                    model = church.photoUrl,
                                    contentDescription = church.name + " church photo",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().height(164.dp)
                                )
                            } else {
                                Box(
                                    Modifier.fillMaxWidth().height(112.dp)
                                        .background(Brush.verticalGradient(listOf(Color(0xFF174C4A), Color(0xFF5A9B86)))),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("✝", color = Color.White, style = MaterialTheme.typography.displayMedium)
                                }
                            }
                            Text(church.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            val address = listOf(
                                church.addressLine1, church.addressLine2, church.city,
                                church.state, church.postalCode, church.country
                            ).filter { it.isNotBlank() }.joinToString(", ")
                            Text(address.ifBlank { listOf(church.city, church.state, church.country).filter { it.isNotBlank() }.joinToString(", ") },
                                color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (church.id == selectedChurchId) {
                                    OutlinedButton(onClick = { onSelect(church) }, enabled = false) { Text("Selected") }
                                } else {
                                    OutlinedButton(onClick = { onSelect(church) }) { Text("Choose church") }
                                }
                                Button(onClick = { onOpenMap(church) }) { Text("Directions") }
                            }
                            if (church.website.startsWith("https://") || church.website.startsWith("http://")) {
                                TextButton(onClick = { onOpenUrl(church.website) }) { Text("Church website") }
                            }
                        }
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
            EmptyState("Nothing saved yet", "Save songs, verses, media and church events to find them here.")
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
                                "verses" -> "Bible verse"
                                "audiobooks" -> "Audiobook"
                                "videos" -> "Video"
                                "quizzes" -> "Quiz"
                                "groups" -> "Church group"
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
private fun SettingsScreen(
    selectedChurch: ZionChurch?,
    churches: List<ZionChurch>,
    onChurchSelected: (ZionChurch?) -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("About Zion", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp)) {
                Text("Your church (optional)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(selectedChurch?.name ?: "Others — I am not part of a church")
                Text("Choose a church or select Others. You do not need to be a church member to use Zion.",
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                ChurchPicker(churches, selectedChurch, onChurchSelected)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp)) {
                Text("Zion Gospel Ministries", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Songs, Scripture, media, church events and community.", color = Color(0xFF64748B))
                Spacer(Modifier.height(6.dp))
                Text("Version 1.0", color = Color(0xFF64748B))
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
