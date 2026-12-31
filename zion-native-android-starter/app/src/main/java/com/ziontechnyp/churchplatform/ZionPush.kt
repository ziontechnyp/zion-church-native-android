package com.ziontechnyp.churchplatform

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class ZionChurch(
    val id: String,
    val name: String,
    val city: String,
    val state: String
)

data class ZionContentItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val body: String = "",
    val venue: String = "",
    val audioUrl: String = "",
    val videoUrl: String = ""
)

internal object ZionApi {
    private const val BASE_URL =
        "https://church-management-platform-api.zion-church-admin.workers.dev"

    fun fetchChurches(): List<ZionChurch> {
        val response = request("/api/public/churches", "GET")
        val array = response.optJSONArray("churches") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id")
                val name = item.optString("name")
                if (id.isNotBlank() && name.isNotBlank()) {
                    add(ZionChurch(id, name, item.optString("city"), item.optString("state")))
                }
            }
        }
    }

    fun fetchContent(type: String, churchId: String): List<ZionContentItem> {
        val query = "?type=${encode(type)}&church_id=${encode(churchId)}&limit=100"
        val response = request("/api/public/content$query", "GET")
        val array = response.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val content = when (type) {
                    "songs" -> ZionContentItem(
                        id = item.optString("id"),
                        title = item.optString("title"),
                        subtitle = item.optString("language"),
                        body = item.optString("lyrics"),
                        audioUrl = item.optString("audio_url"),
                        videoUrl = item.optString("video_url")
                    )
                    "quotes" -> ZionContentItem(
                        id = item.optString("id"),
                        title = item.optString("quote_text"),
                        subtitle = item.optString("author"),
                    )
                    "events" -> ZionContentItem(
                        id = item.optString("id"),
                        title = item.optString("title"),
                        subtitle = item.optString("start_at"),
                        body = item.optString("description"),
                        venue = item.optString("venue")
                    )
                    else -> null
                }
                if (content != null && content.title.isNotBlank()) add(content)
            }
        }
    }

    fun registerPushToken(token: String, churchId: String) {
        if (token.length < 40) throw IOException("Firebase returned an invalid registration token.")
        val body = JSONObject()
            .put("platform", "android")
            .put("token", token)
            .put("church_id", churchId)
        request("/api/push/register", "POST", body)
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun request(path: String, method: String, body: JSONObject? = null): JSONObject {
        val connection = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { output ->
                    output.write(body.toString().toByteArray(Charsets.UTF_8))
                }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = if (text.isBlank()) JSONObject() else JSONObject(text)
            if (status !in 200..299) {
                throw IOException(json.optString("error", "Server returned HTTP $status"))
            }
            return json
        } finally {
            connection.disconnect()
        }
    }
}

internal object ZionNotificationChannels {
    const val CHANNEL_ID = "zion_announcements"

    fun create(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Zion announcements",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Church announcements and updates"
            }
            manager.createNotificationChannel(channel)
        }
    }
}

class ZionMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val preferences = getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val churchId = preferences.getString(KEY_CHURCH_ID, null)
        if (!churchId.isNullOrBlank() && canReceiveNotifications()) {
            Thread {
                runCatching { ZionApi.registerPushToken(token, churchId) }
                    .onSuccess { preferences.edit().putString(KEY_FCM_TOKEN, token).apply() }
            }.start()
        }
    }

    private fun canReceiveNotifications(): Boolean {
        val runtimePermissionGranted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
        return runtimePermissionGranted && NotificationManagerCompat.from(this).areNotificationsEnabled()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title ?: message.data["title"] ?: "Zion Church"
        val body = message.notification?.body ?: message.data["body"] ?: "You have a new church update."
        ZionNotificationChannels.create(this)
        if (!canReceiveNotifications()) return

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            message.data.forEach { (key, value) -> putExtra(key, value) }
        }
        val pendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                (System.currentTimeMillis() and 0x7fffffff).toInt(),
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val notification = NotificationCompat.Builder(this, ZionNotificationChannels.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .apply { if (pendingIntent != null) setContentIntent(pendingIntent) }
            .build()
        NotificationManagerCompat.from(this).notify(
            (System.currentTimeMillis() and 0x7fffffff).toInt(),
            notification
        )
    }

    companion object {
        const val PREFERENCES = "zion_device_settings"
        const val KEY_CHURCH_ID = "selected_church_id"
        const val KEY_FCM_TOKEN = "firebase_messaging_token"
        const val KEY_NOTIFICATION_PROMPTED = "notification_permission_prompted"
    }
}
