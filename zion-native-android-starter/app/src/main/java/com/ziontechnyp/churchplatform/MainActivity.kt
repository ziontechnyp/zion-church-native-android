package com.ziontechnyp.churchplatform

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var notificationPermissionLauncher: ActivityResultLauncher<String>

    private var pushStatus by mutableStateOf("Preparing notifications…")
    private var notificationDestination by mutableStateOf<String?>(null)
    private var selectedChurchId by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ZionNotificationChannels.create(this)
        readNotificationIntent(intent)

        selectedChurchId = getSharedPreferences(
            ZionMessagingService.PREFERENCES,
            MODE_PRIVATE
        ).getString(ZionMessagingService.KEY_CHURCH_ID, "").orEmpty()

        notificationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                pushStatus = "Notifications allowed. Connecting this device…"
                if (selectedChurchId.isNotBlank()) {
                    registerPushToken(selectedChurchId)
                } else {
                    pushStatus = "Notifications allowed. Select your church to finish setup."
                }
            } else {
                pushStatus = "Notifications are off. You can allow them in Android app settings."
            }
        }

        setContent {
            MaterialTheme {
                var churches by remember { mutableStateOf(emptyList<ZionChurch>()) }
                var loadingMessage by remember { mutableStateOf("Loading churches…") }

                LaunchedEffect(Unit) {
                    try {
                        val loaded = withContext(Dispatchers.IO) { ZionApi.fetchChurches() }
                        churches = loaded
                        loadingMessage = if (loaded.isEmpty()) {
                            "No active churches were returned by the server."
                        } else {
                            "Choose your church to receive its announcements."
                        }
                        if (selectedChurchId.isNotBlank() && loaded.none { it.id == selectedChurchId }) {
                            selectedChurchId = ""
                        } else if (selectedChurchId.isNotBlank() && canReceiveNotifications()) {
                            registerPushToken(selectedChurchId)
                        }
                    } catch (error: Exception) {
                        loadingMessage = "Couldn't load churches: ${error.message ?: "network error"}"
                    }
                }

                ZionChurchScreen(
                    churches = churches,
                    selectedChurchId = selectedChurchId,
                    loadingMessage = loadingMessage,
                    pushStatus = pushStatus,
                    notificationDestination = notificationDestination,
                    onChurchSelected = { church ->
                        selectedChurchId = church.id
                        getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                            .edit()
                            .putString(ZionMessagingService.KEY_CHURCH_ID, church.id)
                            .apply()

                        if (canReceiveNotifications()) {
                            registerPushToken(church.id)
                        } else {
                            pushStatus = "Church selected: ${church.name}. Notifications are currently off; allow them in Android app settings."
                        }
                    }
                )
            }
        }

        // Show Android's native notification permission dialog automatically on first launch.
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

    private fun requestNotificationPermissionOnFirstLaunch() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || canReceiveNotifications()) {
            if (selectedChurchId.isNotBlank()) registerPushToken(selectedChurchId)
            return
        }

        val preferences = getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
        val alreadyPrompted = preferences.getBoolean(
            ZionMessagingService.KEY_NOTIFICATION_PROMPTED,
            false
        )
        if (!alreadyPrompted) {
            preferences.edit()
                .putBoolean(ZionMessagingService.KEY_NOTIFICATION_PROMPTED, true)
                .apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            pushStatus = "Notifications are off. You can allow them in Android app settings."
        }
    }

    private fun canReceiveNotifications(): Boolean {
        val runtimePermissionGranted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED

        return runtimePermissionGranted &&
            NotificationManagerCompat.from(this).areNotificationsEnabled()
    }

    private fun readNotificationIntent(source: Intent?) {
        val link = source?.getStringExtra("link")
        if (link.isNullOrBlank()) return

        val uri = runCatching { Uri.parse(link) }.getOrNull() ?: return
        val tab = uri.getQueryParameter("tab") ?: "home"
        val itemId = uri.getQueryParameter("item_id")
        notificationDestination = if (itemId.isNullOrBlank()) {
            "Opened from a notification: ${tab.replaceFirstChar { it.uppercase() }}"
        } else {
            "Opened from a notification: ${tab.replaceFirstChar { it.uppercase() }} item ($itemId)"
        }
    }

    private fun registerPushToken(churchId: String) {
        if (!canReceiveNotifications()) return

        pushStatus = "Connecting this device to ${churchId}…"
        FirebaseMessaging.getInstance().token
            .addOnCompleteListener { task ->
                if (!task.isSuccessful) {
                    pushStatus = "Firebase token unavailable: ${task.exception?.message ?: "unknown error"}"
                    return@addOnCompleteListener
                }

                val token = task.result
                pushStatus = "Registering this device with Zion…"
                Thread {
                    try {
                        ZionApi.registerPushToken(token, churchId)
                        getSharedPreferences(ZionMessagingService.PREFERENCES, MODE_PRIVATE)
                            .edit()
                            .putString(ZionMessagingService.KEY_FCM_TOKEN, token)
                            .putString(ZionMessagingService.KEY_CHURCH_ID, churchId)
                            .apply()
                        runOnUiThread {
                            pushStatus = "Notifications are on for your selected church."
                        }
                    } catch (error: Exception) {
                        runOnUiThread {
                            pushStatus = "Device registration failed: ${error.message ?: "network error"}"
                        }
                    }
                }.start()
            }
    }
}

@Composable
private fun ZionChurchScreen(
    churches: List<ZionChurch>,
    selectedChurchId: String,
    loadingMessage: String,
    pushStatus: String,
    notificationDestination: String?,
    onChurchSelected: (ZionChurch) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val selectedChurch = churches.firstOrNull { it.id == selectedChurchId }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text("Zion Church", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "Stay connected with your church’s songs, encouragement, events and announcements.",
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(Modifier.height(28.dp))

            Text("Your church", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))

            Box {
                OutlinedButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        selectedChurch?.let { "${it.name} — ${it.city}" }
                            ?: if (churches.isEmpty()) "Church list unavailable" else "Select your church"
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    churches.forEach { church ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(church.name)
                                    Text(
                                        listOf(church.city, church.state).filter { it.isNotBlank() }
                                            .joinToString(", "),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            },
                            onClick = {
                                menuExpanded = false
                                onChurchSelected(church)
                            }
                        )
                    }
                }
            }

            if (churches.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(loadingMessage, style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(20.dp))
            Text(pushStatus, style = MaterialTheme.typography.bodyMedium)

            notificationDestination?.let {
                Spacer(Modifier.height(20.dp))
                Text(it, style = MaterialTheme.typography.labelLarge)
            }

            Spacer(Modifier.height(24.dp))
            Text(
                "You can change notification permission anytime in Android app settings.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
