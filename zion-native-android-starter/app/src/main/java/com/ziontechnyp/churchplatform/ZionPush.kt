package com.ziontechnyp.churchplatform

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

data class ZionChurch(
    val id: String,
    val name: String,
    val city: String,
    val state: String,
    val addressLine1: String = "",
    val addressLine2: String = "",
    val postalCode: String = "",
    val country: String = "",
    val website: String = "",
    val photoUrl: String = "",
    val phone: String = "",
    val welcomeMessage: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null
)

data class ZionQuizQuestion(
    val id: String,
    val position: Int,
    val questionText: String,
    val questionType: String,
    val answerOptions: List<String>,
    val points: Int = 1
)

data class ZionContentItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val body: String = "",
    val venue: String = "",
    val audioUrl: String = "",
    val videoUrl: String = "",
    val startAt: String = "",
    val type: String = "",
    val churchId: String = "",
    val coverImageUrl: String = "",
    val externalUrl: String = "",
    val durationSeconds: Long? = null,
    val activityType: String = "",
    val questionText: String = "",
    val answerOptions: List<String> = emptyList(),
    val gameStyle: String = "",
    val quizQuestions: List<ZionQuizQuestion> = emptyList()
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
                    add(
                        ZionChurch(
                            id = id,
                            name = name,
                            city = item.optString("city"),
                            state = item.optString("state"),
                            addressLine1 = item.optString("address_line1"),
                            addressLine2 = item.optString("address_line2"),
                            postalCode = item.optString("postal_code"),
                            country = item.optString("country"),
                            website = item.optString("website"),
                            photoUrl = item.optString("logo_url"),
                            phone = item.optString("phone"),
                            welcomeMessage = item.optString("welcome_message"),
                            latitude = if (item.isNull("latitude")) null else item.optDouble("latitude"),
                            longitude = if (item.isNull("longitude")) null else item.optDouble("longitude")
                        )
                    )
                }
            }
        }
    }

    fun fetchContent(type: String, churchId: String, query: String = ""): List<ZionContentItem> {
        val audience = if (churchId.isBlank()) "OTHERS" else "CHURCH"
        val churchParameter = if (churchId.isBlank()) "" else "&church_id=${encode(churchId)}"
        val params = "?type=${encode(type)}&audience=$audience$churchParameter&limit=100&q=${encode(query)}"
        val response = request("/api/public/content$params", "GET")
        val array = response.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val content = when (type) {
                    "songs" -> ZionContentItem(
                        id = item.optString("id"), title = item.optString("title"),
                        subtitle = item.optString("language"), body = item.optString("lyrics"),
                        audioUrl = item.optString("audio_url"), videoUrl = item.optString("video_url"),
                        type = type, churchId = churchId
                    )
                    "quotes" -> ZionContentItem(
                        id = item.optString("id"), title = item.optString("quote_text"),
                        subtitle = item.optString("author"), type = type, churchId = churchId
                    )
                    "events" -> ZionContentItem(
                        id = item.optString("id"), title = item.optString("title"),
                        subtitle = item.optString("start_at"), body = item.optString("description"),
                        venue = item.optString("venue"), startAt = item.optString("start_at"),
                        type = type, churchId = churchId
                    )
                    "verses" -> ZionContentItem(
                        id = item.optString("id"), title = item.optString("reference"),
                        subtitle = item.optString("verse_date"), body = item.optString("text"),
                        type = type, churchId = churchId
                    )
                    "quizzes" -> {
                        val options = item.optJSONArray("answer_options")?.let { array ->
                            buildList { for (i in 0 until array.length()) add(array.optString(i)) }
                        } ?: emptyList()
                        val questions = item.optJSONArray("questions")?.let { array ->
                            buildList {
                                for (i in 0 until array.length()) {
                                    val question = array.optJSONObject(i) ?: continue
                                    val choices = question.optJSONArray("answer_options")?.let { values ->
                                        buildList { for (j in 0 until values.length()) add(values.optString(j)) }
                                    } ?: emptyList()
                                    add(ZionQuizQuestion(
                                        id = question.optString("id"),
                                        position = question.optInt("position", i + 1),
                                        questionText = question.optString("question_text"),
                                        questionType = question.optString("question_type", "MCQ"),
                                        answerOptions = choices,
                                        points = question.optInt("points", 1)
                                    ))
                                }
                            }
                        } ?: emptyList()
                        ZionContentItem(
                            id = item.optString("id"), title = item.optString("title"),
                            subtitle = item.optString("activity_type"), body = item.optString("description"),
                            type = type, churchId = churchId, activityType = item.optString("activity_type"),
                            questionText = item.optString("question_text"), answerOptions = options,
                            gameStyle = item.optString("game_style"), startAt = item.optString("starts_at"),
                            quizQuestions = questions
                        )
                    }
                    "audiobooks" -> ZionContentItem(
                        id = item.optString("id"), title = item.optString("title"),
                        subtitle = item.optString("author").ifBlank { item.optString("language") },
                        body = item.optString("description"),
                        audioUrl = item.optString("media_url").ifBlank { item.optString("external_url") },
                        coverImageUrl = item.optString("cover_image_url"),
                        externalUrl = item.optString("external_url"),
                        durationSeconds = if (item.isNull("duration_seconds")) null else item.optLong("duration_seconds"),
                        type = type, churchId = churchId
                    )
                    "videos" -> ZionContentItem(
                        id = item.optString("id"), title = item.optString("title"),
                        subtitle = item.optString("author").ifBlank { item.optString("language") },
                        body = item.optString("description"),
                        videoUrl = item.optString("external_url").ifBlank { item.optString("media_url") },
                        coverImageUrl = item.optString("cover_image_url"),
                        externalUrl = item.optString("external_url"),
                        durationSeconds = if (item.isNull("duration_seconds")) null else item.optLong("duration_seconds"),
                        type = type, churchId = churchId
                    )
                    "groups" -> ZionContentItem(
                        id = item.optString("id"), title = item.optString("name"),
                        subtitle = listOf(item.optString("meeting_day"), item.optString("meeting_time"))
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        body = item.optString("description"), type = type, churchId = churchId
                    )
                    else -> null
                }
                if (content != null && content.title.isNotBlank()) add(content)
            }
        }
    }

    fun registerPushToken(token: String, churchId: String) {
        if (token.length < 40) throw IOException("Firebase returned an invalid registration token.")
        val audience = if (churchId.isBlank()) "OTHERS" else "CHURCH"
        val body = JSONObject()
            .put("platform", "android")
            .put("token", token)
            .put("audience_scope", audience)
        if (churchId.isNotBlank()) body.put("church_id", churchId)
        request("/api/push/register", "POST", body)
    }

    fun submitQuiz(quizId: String, answers: Map<String, String>, participantName: String = ""): JSONObject {
        val answerArray = JSONArray()
        answers.forEach { (questionId, answer) ->
            answerArray.put(JSONObject().put("question_id", questionId).put("answer", answer))
        }
        val body = JSONObject().put("answers", answerArray).put("participant_name", participantName)
        return request("/api/public/quizzes/${encode(quizId)}/submit", "POST", body)
    }

    fun submitPrayerRequest(fields: Map<String, String>, isPrivate: Boolean): JSONObject {
        val body = JSONObject()
            .put("request_text", fields["request_text"].orEmpty())
            .put("display_name", fields["display_name"].orEmpty())
            .put("requester_email", fields["requester_email"].orEmpty())
            .put("requester_phone", fields["requester_phone"].orEmpty())
            .put("requester_city", fields["requester_city"].orEmpty())
            .put("category", fields["category"] ?: "OTHER")
            .put("urgency", fields["urgency"] ?: "NORMAL")
            .put("preferred_contact", fields["preferred_contact"] ?: "NONE")
            .put("is_private", isPrivate)
        fields["church_id"]?.takeIf { it.isNotBlank() }?.let { body.put("church_id", it) }
        return request("/api/public/prayer-requests", "POST", body)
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
            if (body != null) connection.outputStream.use {
                it.write(body.toString().toByteArray(Charsets.UTF_8))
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

internal object ZionSavedLibrary {
    private const val PREFS = "zion_device_settings"
    private const val KEY = "saved_content_v1"

    private fun toJson(item: ZionContentItem): JSONObject {
        val options = JSONArray()
        item.answerOptions.forEach { options.put(it) }
        return JSONObject()
            .put("id", item.id)
            .put("title", item.title)
            .put("subtitle", item.subtitle)
            .put("body", item.body)
            .put("venue", item.venue)
            .put("audio_url", item.audioUrl)
            .put("video_url", item.videoUrl)
            .put("start_at", item.startAt)
            .put("type", item.type)
            .put("church_id", item.churchId)
            .put("cover_image_url", item.coverImageUrl)
            .put("external_url", item.externalUrl)
            .put("duration_seconds", item.durationSeconds ?: JSONObject.NULL)
            .put("activity_type", item.activityType)
            .put("question_text", item.questionText)
            .put("answer_options", options)
            .put("game_style", item.gameStyle)
            .put("quiz_questions", JSONArray().apply {
                item.quizQuestions.forEach { q ->
                    put(JSONObject().put("id", q.id).put("position", q.position)
                        .put("question_text", q.questionText).put("question_type", q.questionType)
                        .put("answer_options", JSONArray(q.answerOptions)).put("points", q.points))
                }
            })
    }

    private fun fromJson(item: JSONObject): ZionContentItem {
        val options = item.optJSONArray("answer_options")?.let { array ->
            buildList { for (i in 0 until array.length()) add(array.optString(i)) }
        } ?: emptyList()
        val quizQuestions = item.optJSONArray("quiz_questions")?.let { array ->
            buildList {
                for (i in 0 until array.length()) {
                    val q = array.optJSONObject(i) ?: continue
                    val choices = q.optJSONArray("answer_options")?.let { values ->
                        buildList { for (j in 0 until values.length()) add(values.optString(j)) }
                    } ?: emptyList()
                    add(ZionQuizQuestion(q.optString("id"), q.optInt("position", i + 1),
                        q.optString("question_text"), q.optString("question_type"), choices, q.optInt("points", 1)))
                }
            }
        } ?: emptyList()
        return ZionContentItem(
            id = item.optString("id"),
            title = item.optString("title"),
            subtitle = item.optString("subtitle"),
            body = item.optString("body"),
            venue = item.optString("venue"),
            audioUrl = item.optString("audio_url"),
            videoUrl = item.optString("video_url"),
            startAt = item.optString("start_at"),
            type = item.optString("type"),
            churchId = item.optString("church_id"),
            coverImageUrl = item.optString("cover_image_url"),
            externalUrl = item.optString("external_url"),
            durationSeconds = if (item.isNull("duration_seconds")) null else item.optLong("duration_seconds"),
            activityType = item.optString("activity_type"),
            questionText = item.optString("question_text"),
            answerOptions = options,
            gameStyle = item.optString("game_style"),
            quizQuestions = quizQuestions
        )
    }

    private fun readArray(raw: String): List<ZionContentItem> {
        val array = JSONArray(raw)
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(fromJson(item))
            }
        }
    }

    private fun writeArray(context: Context, key: String, items: List<ZionContentItem>) {
        val array = JSONArray()
        items.forEach { array.put(toJson(it)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, array.toString()).apply()
    }

    fun load(context: Context): List<ZionContentItem> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        return runCatching { readArray(raw) }.getOrDefault(emptyList())
    }

    fun isSaved(context: Context, item: ZionContentItem): Boolean =
        load(context).any { it.id == item.id && it.type == item.type && it.churchId == item.churchId }

    fun cacheContent(context: Context, churchId: String, type: String, query: String, items: List<ZionContentItem>) {
        val key = "public_content_cache_${churchId}_${type}_${query.hashCode()}"
        writeArray(context, key, items)
    }

    fun cachedContent(context: Context, churchId: String, type: String, query: String): List<ZionContentItem>? {
        val key = "public_content_cache_${churchId}_${type}_${query.hashCode()}"
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null
        return runCatching { readArray(raw) }.getOrNull()
    }

    fun toggle(context: Context, item: ZionContentItem): Boolean {
        if (item.id.isBlank()) return false
        val current = load(context).toMutableList()
        val index = current.indexOfFirst {
            it.id == item.id && it.type == item.type && it.churchId == item.churchId
        }
        val nowSaved = index < 0
        if (nowSaved) current.add(0, item) else current.removeAt(index)
        writeArray(context, KEY, current)
        return nowSaved
    }

    fun remove(context: Context, item: ZionContentItem) {
        val current = load(context).filterNot {
            it.id == item.id && it.type == item.type && it.churchId == item.churchId
        }
        writeArray(context, KEY, current)
    }
}

internal object ZionNotificationChannels {
    const val CHANNEL_ID = "zion_announcements"
    const val REMINDER_CHANNEL_ID = "zion_event_reminders"

    fun create(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Zion announcements", NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = "Church announcements and updates" }
            )
            manager.createNotificationChannel(
                NotificationChannel(REMINDER_CHANNEL_ID, "Event reminders", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Reminders before your saved church events" }
            )
        }
    }
}

internal object ZionEventReminders {
    fun schedule(context: Context, item: ZionContentItem) {
        val startMillis = runCatching {
            val raw = item.startAt.trim()
            try {
                Instant.parse(raw).toEpochMilli()
            } catch (_: Exception) {
                try {
                    OffsetDateTime.parse(raw).toInstant().toEpochMilli()
                } catch (_: Exception) {
                    LocalDateTime.parse(raw.replace(" ", "T"))
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }
            }
        }.getOrElse { throw IllegalArgumentException("This event has no valid start date.") }
        val triggerAt = startMillis - 30L * 60L * 1000L
        if (triggerAt <= System.currentTimeMillis()) {
            throw IllegalArgumentException("This event starts in less than 30 minutes or has already started.")
        }
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent(context, item))
    }

    fun cancel(context: Context, item: ZionContentItem) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarm.cancel(pendingIntent(context, item))
    }

    private fun pendingIntent(context: Context, item: ZionContentItem): PendingIntent {
        val intent = Intent(context, ZionReminderReceiver::class.java)
            .setAction("com.ziontechnyp.churchplatform.EVENT_REMINDER")
            .setData(android.net.Uri.parse("zion://event/${item.id}"))
            .putExtra("title", item.title)
            .putExtra("venue", item.venue)
        val requestCode = item.id.hashCode() and 0x7fffffff
        return PendingIntent.getBroadcast(
            context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class ZionReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!allowed || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        ZionNotificationChannels.create(context)
        val title = intent.getStringExtra("title") ?: "Church event reminder"
        val venue = intent.getStringExtra("venue").orEmpty()
        val body = if (venue.isBlank()) "Your event starts in about 30 minutes." else "Your event starts in about 30 minutes · $venue"
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val contentIntent = launch?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(context, ZionNotificationChannels.REMINDER_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(body)
            .setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .apply { if (contentIntent != null) setContentIntent(contentIntent) }.build()
        NotificationManagerCompat.from(context).notify(intent.data?.lastPathSegment?.hashCode() ?: 1, notification)
    }
}

class ZionMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val preferences = getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val churchId = preferences.getString(KEY_CHURCH_ID, "").orEmpty()
        val audienceChosen = preferences.getBoolean(KEY_AUDIENCE_PROMPTED, false)
        // No saved church means this device belongs to the Others audience, but only after first-open choice.
        if (audienceChosen && canReceiveNotifications()) {
            Thread {
                runCatching { ZionApi.registerPushToken(token, churchId) }
                    .onSuccess {
                        preferences.edit()
                            .putString(KEY_FCM_TOKEN, token)
                            .putString(KEY_CHURCH_ID, churchId)
                            .apply()
                    }
            }.start()
        }
    }

    private fun canReceiveNotifications(): Boolean {
        val runtimePermissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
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
            PendingIntent.getActivity(this, (System.currentTimeMillis() and 0x7fffffff).toInt(), it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(this, ZionNotificationChannels.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true)
            .apply { if (pendingIntent != null) setContentIntent(pendingIntent) }.build()
        NotificationManagerCompat.from(this).notify(
            (System.currentTimeMillis() and 0x7fffffff).toInt(), notification
        )
    }

    companion object {
        const val PREFERENCES = "zion_device_settings"
        const val KEY_CHURCH_ID = "selected_church_id"
        const val KEY_FCM_TOKEN = "firebase_messaging_token"
        const val KEY_NOTIFICATION_PROMPTED = "notification_permission_prompted"
        const val KEY_AUDIENCE_PROMPTED = "audience_prompted"
    }
}
