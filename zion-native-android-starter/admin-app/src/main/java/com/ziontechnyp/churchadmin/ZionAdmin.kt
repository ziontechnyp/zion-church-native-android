package com.ziontechnyp.churchadmin

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.math.BigDecimal
import java.math.RoundingMode

private const val ZION_ADMIN_API = "https://church-management-platform-api.zion-church-admin.workers.dev"
private const val ZION_ADMIN_PREFS = "zion_admin_secure"
private const val ZION_ADMIN_LEGACY_PREFS = "zion_native_admin"
private const val ZION_ADMIN_TOKEN = "admin_session"

internal object ZionAdminApi {
    private fun securePreferences(context: Context) =
        ZionSecurePreferences.get(context, ZION_ADMIN_PREFS)

    fun savedToken(context: Context): String {
        return try {
            val secure = securePreferences(context)
            val current = secure.getString(ZION_ADMIN_TOKEN, "").orEmpty()
            if (current.isNotBlank()) return current
            val legacyPrefs = context.getSharedPreferences(ZION_ADMIN_LEGACY_PREFS, Context.MODE_PRIVATE)
            val legacy = legacyPrefs.getString(ZION_ADMIN_TOKEN, "").orEmpty()
            if (legacy.isNotBlank()) secure.edit().putString(ZION_ADMIN_TOKEN, legacy).apply()
            legacyPrefs.edit().remove(ZION_ADMIN_TOKEN).apply()
            legacy
        } catch (_: Exception) {
            context.getSharedPreferences(ZION_ADMIN_LEGACY_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
            ""
        }
    }

    fun saveToken(context: Context, token: String) {
        securePreferences(context).edit().putString(ZION_ADMIN_TOKEN, token).apply()
        context.getSharedPreferences(ZION_ADMIN_LEGACY_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun clearToken(context: Context) {
        runCatching { securePreferences(context).edit().remove(ZION_ADMIN_TOKEN).apply() }
        context.getSharedPreferences(ZION_ADMIN_LEGACY_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    fun call(path: String, method: String = "GET", body: JSONObject? = null, token: String = ""): JSONObject {
        val connection = (URL(ZION_ADMIN_API + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20000
            readTimeout = 30000
            setRequestProperty("Accept", "application/json")
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer " + token)
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val result = if (raw.isBlank()) JSONObject() else JSONObject(raw)
            if (status !in 200..299) throw IOException(result.optString("error", "Request failed (HTTP " + status + ")"))
            return result
        } finally {
            connection.disconnect()
        }
    }

    fun login(email: String, password: String): JSONObject =
        call("/api/login", "POST", JSONObject().put("email", email).put("password", password))

    fun me(token: String): JSONObject = call("/api/me", token = token)
    fun churches(token: String): List<JSONObject> = jsonObjects(call("/api/churches", token = token).optJSONArray("churches"))
    fun dashboard(token: String): JSONObject = call("/api/dashboard", token = token)

    fun moduleItems(token: String, module: String, churchId: String): List<JSONObject> {
        if (module == "approvals") {
            val access = call("/api/access-requests", token = token)
            val transfers = call("/api/transfers", token = token)
            val notifications = call("/api/notifications", token = token)
            val result = mutableListOf<JSONObject>()
            jsonObjects(access.optJSONArray("requests")).forEach {
                it.put("approval_type", "ACCESS")
                it.put("title", "Access — " + it.optString("user_name") + " · " + it.optString("module_key"))
                result.add(it)
            }
            jsonObjects(transfers.optJSONArray("transfers")).forEach {
                it.put("approval_type", "TRANSFER")
                it.put("title", "Transfer — " + it.optString("member_name"))
                result.add(it)
            }
            jsonObjects(notifications.optJSONArray("notifications")).forEach {
                it.put("approval_type", "NOTIFICATION")
                it.put("title", "Notification — " + it.optString("title"))
                result.add(it)
            }
            return result.sortedByDescending { it.optString("status") == "PENDING" }
        }
        if (module == "admins") return jsonObjects(call("/api/admins", token = token).optJSONArray("admins"))
        val path = if (module == "attendance") {
            "/api/attendance?church_id=" + enc(churchId)
        } else if (module == "members") {
            "/api/members?church_id=" + enc(churchId)
        } else if (module == "churches") {
            "/api/churches"
        } else {
            "/api/modules/" + enc(module) + "?church_id=" + enc(churchId)
        }
        val response = call(path, token = token)
        val key = when (module) {
            "attendance" -> "sessions"
            "members" -> "members"
            "churches" -> "churches"
            else -> "items"
        }
        return jsonObjects(response.optJSONArray(key))
    }

    fun financeSummary(token: String, churchId: String): JSONObject =
        call("/api/finance/events?church_id=" + enc(churchId), token = token).optJSONObject("totals") ?: JSONObject()

    fun attendanceDetails(token: String, sessionId: String): JSONObject =
        call("/api/attendance/" + enc(sessionId) + "/records", token = token)

    fun saveAttendance(token: String, sessionId: String, statuses: Map<String, String>): JSONObject {
        val rows = JSONArray()
        statuses.forEach { (memberId, status) ->
            if (status.isNotBlank()) rows.put(JSONObject().put("member_id", memberId).put("status", status))
        }
        return call("/api/attendance/" + enc(sessionId) + "/records", "POST", JSONObject().put("records", rows), token)
    }

    fun saveModule(token: String, module: String, id: String?, payload: JSONObject): JSONObject {
        if (module == "churches") {
            return if (id.isNullOrBlank()) call("/api/churches", "POST", payload, token)
            else call("/api/churches/" + enc(id), "PUT", payload, token)
        }
        if (module == "members") {
            return if (id.isNullOrBlank()) call("/api/members", "POST", payload, token)
            else call("/api/members/" + enc(id), "PUT", payload, token)
        }
        if (module == "attendance") return call("/api/attendance", "POST", payload, token)
        return if (id.isNullOrBlank()) call("/api/modules/" + enc(module), "POST", payload, token)
        else call("/api/modules/" + enc(module) + "/" + enc(id), "PATCH", payload, token)
    }

    fun notifyContent(token: String, module: String, id: String): JSONObject =
        call("/api/modules/" + enc(module) + "/" + enc(id) + "/notify", "POST", JSONObject(), token)

    fun sendNotification(token: String, title: String, message: String, audience: String, churchId: String, destination: String): JSONObject {
        val body = JSONObject()
            .put("title", title)
            .put("message", message)
            .put("recipient_scope", audience)
            .put("target_screen", destination)
        if (audience == "CHURCH") body.put("church_id", churchId)
        return call("/api/notifications/send", "POST", body, token)
    }

    fun reviewNotification(token: String, id: String, approved: Boolean): JSONObject =
        call("/api/notifications/" + enc(id) + "/review", "POST",
            JSONObject().put("status", if (approved) "APPROVED" else "REJECTED"), token)

    fun reviewApproval(token: String, type: String, id: String, approved: Boolean): JSONObject {
        val status = if (approved) "APPROVED" else "REJECTED"
        val path = when (type) {
            "ACCESS" -> "/api/access-requests/" + enc(id) + "/review"
            "TRANSFER" -> "/api/transfers/" + enc(id) + "/review"
            else -> "/api/notifications/" + enc(id) + "/review"
        }
        return call(path, "POST", JSONObject().put("status", status), token)
    }

    fun setAdminActive(token: String, id: String, active: Boolean): JSONObject =
        call("/api/admins/" + enc(id), "PATCH", JSONObject().put("is_active", active), token)

    fun assignMemberAsAdmin(token: String, memberId: String, password: String, churchId: String, modules: Set<String>): JSONObject {
        val assignments = JSONArray()
        modules.forEach { module ->
            assignments.put(JSONObject()
                .put("church_id", churchId)
                .put("module_key", module)
                .put("can_view", true)
                .put("can_create", true)
                .put("can_edit", true)
                .put("can_delete", false))
        }
        return call("/api/admins/from-member", "POST",
            JSONObject().put("member_id", memberId).put("password", password).put("assignments", assignments), token)
    }

    fun adminPermissions(token: String, adminId: String): List<JSONObject> =
        jsonObjects(call("/api/admins/" + enc(adminId) + "/permissions", token = token).optJSONArray("assignments"))

    fun saveAdminPermissions(token: String, adminId: String, selections: Set<String>): JSONObject {
        val assignments = JSONArray()
        selections.forEach { selection ->
            val parts = selection.split("|", limit = 2)
            if (parts.size == 2) assignments.put(JSONObject()
                .put("church_id", parts[0])
                .put("module_key", parts[1])
                .put("can_view", true)
                .put("can_create", true)
                .put("can_edit", true)
                .put("can_delete", false))
        }
        return call("/api/admins/" + enc(adminId) + "/permissions", "PUT",
            JSONObject().put("assignments", assignments), token)
    }

    fun logout(token: String) {
        call("/api/logout", "POST", JSONObject(), token)
    }

    private fun jsonObjects(array: JSONArray?): List<JSONObject> {
        if (array == null) return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(item)
            }
        }
    }
}

private data class ZionAdminField(
    val key: String,
    val label: String,
    val required: Boolean = false,
    val multiline: Boolean = false,
    val hint: String = ""
)

private data class ZionAdminModule(
    val key: String,
    val title: String,
    val description: String,
    val fields: List<ZionAdminField>,
    val mainOnly: Boolean = false,
    val createAllowed: Boolean = true
)

private fun af(key: String, label: String, required: Boolean = false, multiline: Boolean = false, hint: String = "") =
    ZionAdminField(key, label, required, multiline, hint)

private val ZION_ADMIN_MODULES = listOf(
    ZionAdminModule("churches", "Churches", "Create and maintain church profiles.", listOf(
        af("name", "Church name", true), af("code", "Church code", true), af("email", "Email"),
        af("phone", "Phone"), af("website", "Website URL"), af("logo_url", "Church photo URL (HTTPS)"),
        af("address_line1", "Address line 1"), af("address_line2", "Address line 2"),
        af("city", "City"), af("state", "State"), af("postal_code", "Postal / PIN code"),
        af("country", "Country", hint = "India"), af("latitude", "Map latitude"),
        af("longitude", "Map longitude"), af("is_active", "Active (1 or 0)", hint = "1")
    ), mainOnly = true),
    ZionAdminModule("members", "Members", "Member profiles and membership status.", listOf(
        af("name", "Full name", true), af("member_code", "Member code"), af("email", "Email"),
        af("phone", "Phone"), af("gender", "Gender"), af("date_of_birth", "Date of birth (YYYY-MM-DD)"),
        af("address", "Address", multiline = true), af("city", "City"), af("status", "Status", hint = "ACTIVE")
    )),
    ZionAdminModule("attendance", "Attendance", "Create service or event attendance sessions.", listOf(
        af("title", "Session title", true), af("session_date", "Date (YYYY-MM-DD)", true),
        af("service_name", "Service name", hint = "Sunday service")
    )),
    ZionAdminModule("events", "Events", "Manage published and upcoming church events.", listOf(
        af("title", "Event title", true), af("description", "Description", multiline = true),
        af("start_at", "Start date/time (ISO 8601)", true, hint = "2027-01-10T09:00:00+05:30"),
        af("end_at", "End date/time (ISO 8601)", hint = "2027-01-10T12:00:00+05:30"),
        af("venue", "Venue"), af("status", "Status", hint = "DRAFT"), af("audience_scope", "Audience", hint = "CHURCH")
    )),
    ZionAdminModule("songs", "Songs", "Worship lyrics and audio/video references.", listOf(
        af("title", "Song title", true), af("language", "Language"), af("lyrics", "Lyrics", multiline = true),
        af("audio_url", "Audio URL"), af("video_url", "Video URL"), af("status", "Status", hint = "DRAFT"),
        af("audience_scope", "Audience", hint = "CHURCH")
    )),
    ZionAdminModule("quotes", "Encouragement", "Quotes and encouragement shared with users.", listOf(
        af("quote_text", "Quote text", true, true), af("author", "Author / source"), af("language", "Language"),
        af("status", "Status", hint = "DRAFT"), af("audience_scope", "Audience", hint = "CHURCH")
    )),
    ZionAdminModule("verses", "Daily Bible verses", "Schedule and publish scripture verses.", listOf(
        af("verse_date", "Date (YYYY-MM-DD)", true), af("reference", "Bible reference", true),
        af("text", "Verse text", true, true), af("language", "Language"),
        af("status", "Status", hint = "DRAFT"), af("audience_scope", "Audience", hint = "CHURCH")
    )),
    ZionAdminModule("quizzes", "Quizzes", "Create a quiz with one question, then expand it in the web Quiz Builder if needed.", listOf(
        af("title", "Quiz title", true), af("description", "Description", multiline = true),
        af("question_text", "Question", true, true), af("answer_options", "Answer choices (one per line)", true, true),
        af("correct_answer", "Correct answer (exact choice)", true), af("status", "Status", hint = "DRAFT"),
        af("audience_scope", "Audience", hint = "CHURCH")
    )),
    ZionAdminModule("groups", "Groups & ministries", "Prayer groups, Bible studies and ministries.", listOf(
        af("name", "Group name", true), af("description", "Description", multiline = true),
        af("leader_member_id", "Leader member ID"), af("meeting_day", "Meeting day"),
        af("meeting_time", "Meeting time"), af("is_active", "Active (1 or 0)", hint = "1"),
        af("audience_scope", "Audience", hint = "CHURCH")
    )),
    ZionAdminModule("media", "Media library", "Manage videos, audiobooks and other media links.", listOf(
        af("title", "Media title", true), af("media_type", "Type (VIDEO/AUDIOBOOK)", true),
        af("description", "Description", multiline = true), af("author", "Speaker / author"),
        af("language", "Language"), af("cover_image_url", "Cover image URL"),
        af("media_url", "Media URL"), af("external_url", "External provider URL"),
        af("duration_seconds", "Duration in seconds"), af("status", "Status", hint = "DRAFT"),
        af("audience_scope", "Audience", hint = "CHURCH")
    )),
    ZionAdminModule("prayer_requests", "Prayer requests", "Read and update prayer requests sent by users.", listOf(
        af("status", "Status (PENDING/REVIEWED/PRAYED/COMPLETED)", true),
        af("review_note", "Admin note", multiline = true)
    ), createAllowed = false),
    ZionAdminModule("finance", "Financial records", "Record income and event expenses. Event expenses are restricted until the event ends.", listOf(
        af("entry_type", "Type (INCOME/EXPENSE)", true), af("category", "Category", true),
        af("amount_minor", "Amount in rupees", true, hint = "1000.00"),
        af("entry_date", "Date (YYYY-MM-DD)", true), af("description", "Description", multiline = true),
        af("event_id", "Linked event ID (optional)")
    )),
    ZionAdminModule("notifications", "Push notifications", "View notification history. Use Notify on published content to alert its audience.", emptyList(), createAllowed = false),
    ZionAdminModule("approvals", "Approvals", "Review pending access requests, member transfers and notification requests.", emptyList(), mainOnly = true, createAllowed = false),
    ZionAdminModule("admins", "Admin accounts", "View and activate or deactivate Small Admin accounts.", emptyList(), mainOnly = true, createAllowed = false),
    ZionAdminModule("donations", "Donation settings", "Configure UPI details for church or public donations.", listOf(
        af("upi_vpa", "UPI ID", true), af("payee_name", "Payee name", true),
        af("donation_note", "Donation note"), af("suggested_amounts_json", "Suggested amounts (comma separated)", hint = "100,200,500"),
        af("status", "Status", hint = "ACTIVE"), af("audience_scope", "Audience", hint = "CHURCH")
    ), mainOnly = true)
)

private fun jsonValue(item: JSONObject?, key: String): String {
    if (item == null || !item.has(key) || item.isNull(key)) return ""
    val value = item.opt(key)
    return when (value) {
        is JSONObject -> value.toString()
        is JSONArray -> value.toString()
        else -> value.toString()
    }
}

private fun zionAdminRecordTitle(item: JSONObject): String {
    val keys = listOf("title", "name", "quote_text", "reference", "display_name", "category", "member_code", "id")
    for (key in keys) {
        val value = item.optString(key, "").trim()
        if (value.isNotBlank() && value != "null") return value
    }
    return "Record"
}

private fun zionAdminRecordSubtitle(item: JSONObject, module: String): String {
    val values = mutableListOf<String>()
    listOf("status", "audience_scope", "church_name", "event_title", "entry_type", "category", "session_date", "verse_date", "created_at").forEach { key ->
        val value = item.optString(key, "").trim()
        if (value.isNotBlank() && value != "null") values.add(value)
    }
    if (module == "finance") {
        val amount = item.optLong("amount_minor", 0L).toDouble() / 100.0
        if (amount > 0) values.add("₹" + String.format(java.util.Locale.ROOT, "%.2f", amount))
    }
    if (module == "prayer_requests") {
        val body = item.optString("request_text", "")
        if (body.isNotBlank()) values.add(body.take(110))
    }
    return values.distinct().joinToString(" · ").ifBlank { item.optString("id", "") }
}

@Composable
internal fun ZionAdminScreen(onExit: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(ZionAdminApi.savedToken(context)) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var userName by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("") }
    var permissions by remember { mutableStateOf(emptyList<JSONObject>()) }
    var churches by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selectedChurch by remember { mutableStateOf("*") }
    var selectedModule by remember { mutableStateOf<ZionAdminModule?>(null) }
    var records by remember { mutableStateOf(emptyList<JSONObject>()) }
    var dashboard by remember { mutableStateOf<JSONObject?>(null) }
    var financeTotals by remember { mutableStateOf<JSONObject?>(null) }
    var loading by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var editorModule by remember { mutableStateOf<ZionAdminModule?>(null) }
    var editingRecord by remember { mutableStateOf<JSONObject?>(null) }
    var formValues by remember { mutableStateOf(emptyMap<String, String>()) }
    var expandedChurchPicker by remember { mutableStateOf(false) }
    var attendanceSession by remember { mutableStateOf<JSONObject?>(null) }
    var attendanceMembers by remember { mutableStateOf(emptyList<JSONObject>()) }
    var attendanceStatuses by remember { mutableStateOf(emptyMap<String, String>()) }
    var showAdminAssignDialog by remember { mutableStateOf(false) }
    var memberCandidates by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selectedCandidateId by remember { mutableStateOf("") }
    var assignmentChurchId by remember { mutableStateOf("") }
    var assignmentPassword by remember { mutableStateOf("") }
    var assignmentModules by remember { mutableStateOf(setOf("members")) }
    var showNotificationDialog by remember { mutableStateOf(false) }
    var notificationTitle by remember { mutableStateOf("") }
    var notificationBody by remember { mutableStateOf("") }
    var notificationAudience by remember { mutableStateOf("CHURCH") }
    var notificationDestination by remember { mutableStateOf("home") }
    var notificationBusy by remember { mutableStateOf(false) }
    var notificationMessage by remember { mutableStateOf("") }
    var assignmentBusy by remember { mutableStateOf(false) }
    var assignmentMessage by remember { mutableStateOf("") }
    var showPermissionEditor by remember { mutableStateOf(false) }
    var permissionAdminId by remember { mutableStateOf("") }
    var permissionAdminName by remember { mutableStateOf("") }
    var selectedPermissionPairs by remember { mutableStateOf(emptySet<String>()) }

    fun loadProfile(activeToken: String) {
        scope.launch {
            loading = true
            try {
                val result = withContext(Dispatchers.IO) {
                    val profile = ZionAdminApi.me(activeToken)
                    val churchRows = ZionAdminApi.churches(activeToken)
                    Pair(profile, churchRows)
                }
                val user = result.first.optJSONObject("user") ?: JSONObject()
                userName = user.optString("name", "Administrator")
                role = user.optString("role", "")
                permissions = ZionAdminPermissions(result.first.optJSONArray("permissions"))
                churches = result.second
                selectedChurch = if (role == "MAIN_ADMIN") "*" else {
                    val assigned = permissions.firstOrNull()?.optString("church_id").orEmpty()
                    assigned.ifBlank { churches.firstOrNull()?.optString("id").orEmpty() }
                }
                message = "Signed in as " + role.replace("_", " ")
                if (role == "MAIN_ADMIN") {
                    dashboard = withContext(Dispatchers.IO) { ZionAdminApi.dashboard(activeToken) }
                } else {
                    dashboard = null
                }
            } catch (error: Exception) {
                ZionAdminApi.clearToken(context)
                token = ""
                message = error.message ?: "Admin session expired. Sign in again."
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(token) {
        if (token.isNotBlank() && role.isBlank()) loadProfile(token)
    }

    fun loadModule(module: ZionAdminModule, churchId: String) {
        scope.launch {
            loading = true
            message = ""
            try {
                val result = withContext(Dispatchers.IO) {
                    val items = ZionAdminApi.moduleItems(token, module.key, churchId)
                    val totals = if (module.key == "finance" && churchId.isNotBlank()) {
                        ZionAdminApi.financeSummary(token, churchId)
                    } else null
                    Pair(items, totals)
                }
                records = result.first
                financeTotals = result.second
            } catch (error: Exception) {
                records = emptyList()
                financeTotals = null
                message = error.message ?: "Could not load this section."
            } finally {
                loading = false
            }
        }
    }

    fun openEditor(module: ZionAdminModule, record: JSONObject?) {
        editorModule = module
        editingRecord = record
        val defaults = module.fields.associate { field ->
            val existing = jsonValue(record, field.key)
            field.key to if (existing.isNotBlank()) existing else field.hint
        }.toMutableMap()
        if (module.key == "donations" && record != null) {
            val savedAmounts = record.optString("suggested_amounts_json", "")
            defaults["suggested_amounts_json"] = runCatching {
                val parsed = JSONArray(savedAmounts)
                (0 until parsed.length()).map { parsed.optString(it) }.joinToString(",")
            }.getOrDefault(savedAmounts)
        }
        if (record != null && selectedChurch == "*" && record.optString("church_id").isNotBlank()) {
            selectedChurch = record.optString("church_id")
        }
        if (module.key != "churches" && record == null) defaults["church_id"] = selectedChurch
        if (module.key == "finance" && record != null && record.has("amount_minor")) {
            defaults["amount_minor"] = BigDecimal(record.optLong("amount_minor")).divide(BigDecimal("100")).setScale(2, RoundingMode.HALF_UP).toPlainString()
        }
        formValues = defaults
        message = ""
    }

    fun saveEditor() {
        val module = editorModule ?: return
        scope.launch {
            submitting = true
            message = ""
            try {
                val payload = JSONObject()
                formValues.forEach { (key, value) ->
                    if (key == "suggested_amounts_json") {
                        val amounts = JSONArray()
                        value.split(",").map { it.trim() }.filter { it.isNotBlank() }.forEach { amounts.put(it.toIntOrNull() ?: 0) }
                        if (module.key == "donations" && editingRecord == null) payload.put("suggested_amounts", amounts)
                        else payload.put("suggested_amounts_json", amounts.toString())
                    } else if (key == "is_active" && module.key == "churches") {
                        payload.put("is_active", value.trim() != "0")
                    } else if (key == "amount_minor") {
                        val minor = try {
                            BigDecimal(value.trim()).multiply(BigDecimal("100")).setScale(0, RoundingMode.HALF_UP).longValueExact()
                        } catch (_: Exception) { 0L }
                        payload.put("amount_minor", minor)
                        payload.put("currency", "INR")
                    } else {
                        payload.put(key, value.trim())
                    }
                }
                if (module.key != "churches" && editingRecord == null) payload.put("church_id", selectedChurch)
                if (module.key in listOf("events", "songs", "quotes", "verses", "quizzes", "groups", "media") &&
                    !payload.has("audience_scope")) payload.put("audience_scope", "CHURCH")
                if (module.key == "quizzes") {
                    val options = JSONArray()
                    formValues["answer_options"].orEmpty().split("\n").map { it.trim() }.filter { it.isNotBlank() }.forEach { options.put(it) }
                    val question = JSONObject()
                        .put("question_text", formValues["question_text"].orEmpty())
                        .put("question_type", "MCQ")
                        .put("answer_options", options)
                        .put("correct_answer", formValues["correct_answer"].orEmpty())
                        .put("points", 1)
                    payload.put("questions", JSONArray().put(question))
                }
                if (module.key == "groups") {
                    val value = formValues["is_active"].orEmpty()
                    payload.put("is_active", if (value == "0") 0 else 1)
                }
                val currentId = editingRecord?.optString("id").orEmpty().takeIf { it.isNotBlank() }
                withContext(Dispatchers.IO) {
                    ZionAdminApi.saveModule(token, module.key, currentId, payload)
                }
                editorModule = null
                editingRecord = null
                message = module.title + " saved successfully."
                loadModule(module, selectedChurch)
            } catch (error: Exception) {
                message = error.message ?: "The record could not be saved."
            } finally {
                submitting = false
            }
        }
    }

    fun signOut() {
        val oldToken = token
        scope.launch(Dispatchers.IO) {
            try { ZionAdminApi.logout(oldToken) } catch (_: Exception) { }
            ZionAdminApi.clearToken(context)
        }
        token = ""
        role = ""
        userName = ""
        permissions = emptyList()
        selectedModule = null
        editorModule = null
        records = emptyList()
        dashboard = null
        message = "Signed out."
    }

    val visibleModules = ZION_ADMIN_MODULES.filter { module ->
        if (module.mainOnly && role != "MAIN_ADMIN") false
        else if (role == "MAIN_ADMIN") true
        else permissions.any { it.optString("module_key") == module.key && (it.optInt("can_view") == 1 || it.optInt("can_create") == 1) }
    }
    val canCreate = selectedModule?.let { module ->
        role == "MAIN_ADMIN" || permissions.any { it.optString("module_key") == module.key && it.optInt("can_create") == 1 }
    } ?: false
    val canEdit = selectedModule?.let { module ->
        role == "MAIN_ADMIN" || permissions.any { it.optString("module_key") == module.key && it.optInt("can_edit") == 1 }
    } ?: false

    BackHandler(enabled = token.isNotBlank()) {
        when {
            editorModule != null -> { editorModule = null; editingRecord = null }
            selectedModule != null -> { selectedModule = null; records = emptyList() }
            else -> onExit()
        }
    }

    if (token.isBlank()) {
        Column(
            Modifier.fillMaxSize().background(Color(0xFFF5F7FB)).animateContentSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text("ZION ADMIN", color = Color(0xFF3154A4), fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Administrator sign in", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Use your existing Zion Admin credentials. Member accounts cannot access this panel.", color = Color(0xFF64748B))
            Spacer(Modifier.height(22.dp))
            OutlinedTextField(email, { email = it }, label = { Text("Admin email") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation())
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    scope.launch {
                        loading = true
                        message = ""
                        try {
                            val result = withContext(Dispatchers.IO) { ZionAdminApi.login(email.trim(), password) }
                            val newToken = result.optString("token")
                            if (newToken.isBlank()) throw IOException("Admin login did not return a session.")
                            ZionAdminApi.saveToken(context, newToken)
                            role = ""
                            token = newToken
                            password = ""
                        } catch (error: Exception) {
                            message = error.message ?: "Admin sign in failed."
                        } finally {
                            loading = false
                        }
                    }
                },
                enabled = !loading && email.contains("@") && password.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (loading) "Signing in…" else "Sign in to Admin") }
            if (message.isNotBlank()) Text(message, color = Color(0xFFB45309), modifier = Modifier.padding(top = 12.dp))
            TextButton(onClick = onExit, modifier = Modifier.padding(top = 8.dp)) { Text("Close Admin app") }
        }
    } else if (editorModule != null) {
        val module = editorModule!!
        Column(Modifier.fillMaxSize().background(Color(0xFFF5F7FB)).animateContentSize()) {
            Row(
                Modifier.fillMaxWidth().background(Color.White).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { editorModule = null; editingRecord = null }) { Text("← Back") }
                Column(Modifier.weight(1f)) {
                    Text(if (editingRecord == null) "New " + module.title else "Edit " + module.title, fontWeight = FontWeight.Bold)
                    Text("Native Admin editor", color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                }
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (module.key != "churches") {
                    Text("Church: " + (churches.firstOrNull { it.optString("id") == selectedChurch }?.optString("name") ?: selectedChurch),
                        color = Color(0xFF64748B))
                }
                module.fields.forEach { field ->
                    OutlinedTextField(
                        value = formValues[field.key].orEmpty(),
                        onValueChange = { formValues = formValues + (field.key to it) },
                        label = { Text(field.label + if (field.required) " *" else "") },
                        placeholder = { if (field.hint.isNotBlank()) Text(field.hint) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = if (field.multiline) 3 else 1,
                        maxLines = if (field.multiline) 7 else 1
                    )
                }
                if (module.key == "finance") {
                    Text("Enter the amount in rupees. The app converts it to paise before saving. Event-linked expenses are accepted only after the event ends.",
                        color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                }
                if (module.key == "events" || module.key == "songs" || module.key == "quotes" ||
                    module.key == "verses" || module.key == "quizzes" || module.key == "groups" || module.key == "media") {
                    Text("Audience: enter CHURCH for the selected church. Main Admin can change the audience in the web Admin for All or Others.",
                        color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                }
                if (message.isNotBlank()) Text(message, color = Color(0xFFB45309))
            }
            Row(Modifier.fillMaxWidth().background(Color.White).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { editorModule = null; editingRecord = null }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                Button(onClick = { saveEditor() }, enabled = !submitting, modifier = Modifier.weight(1f)) {
                    Text(if (submitting) "Saving…" else "Save")
                }
            }
        }
    } else {
        Column(Modifier.fillMaxSize().background(Color(0xFFF5F7FB))) {
            Row(
                Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("ZION ADMIN", color = Color(0xFF3154A4), fontWeight = FontWeight.ExtraBold)
                    Text(userName + " · " + role.replace("_", " "), color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { signOut() }) { Text("Sign out") }
                TextButton(onClick = onExit) { Text("Close") }
            }
            if (selectedModule == null) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Administration", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("Manage church records through the shared Zion database. Your server-side role and church permissions remain in force.",
                        color = Color(0xFF64748B))
                    if (role == "MAIN_ADMIN" && dashboard != null) {
                        val stats = dashboard!!.optJSONObject("stats") ?: JSONObject()
                        Text("Platform overview", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ZionAdminStat("Churches", stats.optString("totalChurches", "0"), Modifier.weight(1f))
                            ZionAdminStat("Members", stats.optString("totalMembers", "0"), Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ZionAdminStat("Pending approvals", stats.optString("pendingAccessRequests", "0"), Modifier.weight(1f))
                            ZionAdminStat("Notifications", stats.optString("pendingNotifications", "0"), Modifier.weight(1f))
                        }
                    }
                    Text("Choose a section", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    visibleModules.forEach { module ->
                        Card(
                            onClick = {
                                selectedModule = module
                                val targetChurch = if (module.key == "attendance" && selectedChurch == "*") churches.firstOrNull()?.optString("id").orEmpty() else selectedChurch
                                if (module.key == "attendance" && targetChurch.isBlank()) {
                                    message = "Create or select a church before opening attendance."
                                    selectedModule = null
                                } else {
                                    if (targetChurch != selectedChurch) selectedChurch = targetChurch
                                    loadModule(module, targetChurch)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color.White)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(module.title, fontWeight = FontWeight.Bold)
                                    Text(module.description, color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                                }
                                Text("Open →", color = Color(0xFF3154A4), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (visibleModules.isEmpty()) Text("No Admin modules are assigned to this account. Ask the Main Admin to grant access.")
                    if (message.isNotBlank()) Text(message, color = Color(0xFFB45309))
                }
            } else {
                val module = selectedModule!!
                Row(
                    Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { selectedModule = null; records = emptyList() }) { Text("← Sections") }
                    Text(module.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { loadModule(module, selectedChurch) }) { Text("Refresh") }
                    if (module.key == "notifications" && canCreate) {
                        Button(onClick = {
                            notificationTitle = ""
                            notificationBody = ""
                            notificationAudience = if (role == "MAIN_ADMIN") {
                                if (selectedChurch == "*") "ALL" else "CHURCH"
                            } else "CHURCH"
                            notificationDestination = "home"
                            notificationMessage = ""
                            showNotificationDialog = true
                        }) { Text("＋ New notification") }
                    }
                    if (module.key == "admins" && role == "MAIN_ADMIN") {
                        Button(onClick = {
                            scope.launch {
                                assignmentBusy = true
                                assignmentMessage = ""
                                try {
                                    memberCandidates = withContext(Dispatchers.IO) {
                                        ZionAdminApi.moduleItems(token, "members", "*").filter {
                                            it.optString("status", "ACTIVE").uppercase() == "ACTIVE" &&
                                                it.optString("email").contains("@")
                                        }
                                    }
                                    assignmentChurchId = churches.firstOrNull()?.optString("id").orEmpty()
                                    selectedCandidateId = ""
                                    assignmentPassword = ""
                                    assignmentModules = setOf("members")
                                    showAdminAssignDialog = true
                                } catch (error: Exception) {
                                    message = error.message ?: "Could not load the Members directory."
                                } finally { assignmentBusy = false }
                            }
                        }, enabled = !assignmentBusy) { Text("＋ Assign member") }
                    }
                }
                if (role == "MAIN_ADMIN" || churches.size > 1) {
                    Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Box {
                            OutlinedButton(onClick = { expandedChurchPicker = true }) {
                                val churchName = if (selectedChurch == "*") "All churches" else churches.firstOrNull { it.optString("id") == selectedChurch }?.optString("name") ?: "Select church"
                                Text(churchName)
                            }
                            DropdownMenu(expanded = expandedChurchPicker, onDismissRequest = { expandedChurchPicker = false }) {
                                if (role == "MAIN_ADMIN") {
                                    DropdownMenuItem(text = { Text("All churches") }, onClick = {
                                        selectedChurch = "*"; expandedChurchPicker = false; loadModule(module, selectedChurch)
                                    })
                                }
                                churches.forEach { church ->
                                    DropdownMenuItem(text = { Text(church.optString("name")) }, onClick = {
                                        selectedChurch = church.optString("id")
                                        expandedChurchPicker = false
                                        loadModule(module, selectedChurch)
                                    })
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        if (module.createAllowed && canCreate &&
                            (selectedChurch != "*" || module.key == "churches")) {
                            Button(onClick = { openEditor(module, null) }) { Text("＋ Add") }
                        } else if (module.createAllowed && canCreate && selectedChurch == "*") {
                            Text("Choose one church before adding a record.", color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else if (module.createAllowed && canCreate && selectedChurch != "*") {
                    Row(Modifier.fillMaxWidth().background(Color.White).padding(12.dp), horizontalArrangement = Arrangement.End) {
                        Button(onClick = { openEditor(module, null) }) { Text("＋ Add") }
                    }
                }
                if (module.key == "finance" && financeTotals != null) {
                    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(14.dp)) {
                            Text("Finance totals", fontWeight = FontWeight.Bold)
                            Text("Received ₹" + String.format(java.util.Locale.ROOT, "%.2f", financeTotals!!.optLong("income_minor") / 100.0))
                            Text("Spent ₹" + String.format(java.util.Locale.ROOT, "%.2f", financeTotals!!.optLong("expense_minor") / 100.0))
                            Text("Balance ₹" + String.format(java.util.Locale.ROOT, "%.2f", financeTotals!!.optLong("balance_minor") / 100.0))
                            Text("General / unlinked transactions: " + financeTotals!!.optInt("general_count"), color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (loading) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else if (records.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(if (message.isNotBlank()) message else "No records found in this section.", color = Color(0xFF64748B))
                    }
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(records, key = { it.optString("id") }) { item ->
                            Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(zionAdminRecordTitle(item), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                    Text(zionAdminRecordSubtitle(item, module.key), color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                                    if (module.key == "prayer_requests") {
                                        Text(item.optString("request_text", ""), style = MaterialTheme.typography.bodyMedium)
                                        Text("From: " + item.optString("display_name", "Anonymous") + " · " + item.optString("preferred_contact", "No contact preference"),
                                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (module.key == "approvals" && item.optString("status") == "PENDING") {
                                            OutlinedButton(onClick = {
                                                scope.launch {
                                                    submitting = true
                                                    try {
                                                        withContext(Dispatchers.IO) {
                                                            ZionAdminApi.reviewApproval(token, item.optString("approval_type"), item.optString("id"), true)
                                                        }
                                                        message = "Request approved."
                                                        loadModule(module, selectedChurch)
                                                    } catch (error: Exception) { message = error.message ?: "Could not approve request." }
                                                    finally { submitting = false }
                                                }
                                            }, enabled = !submitting) { Text("Approve") }
                                            OutlinedButton(onClick = {
                                                scope.launch {
                                                    submitting = true
                                                    try {
                                                        withContext(Dispatchers.IO) {
                                                            ZionAdminApi.reviewApproval(token, item.optString("approval_type"), item.optString("id"), false)
                                                        }
                                                        message = "Request rejected."
                                                        loadModule(module, selectedChurch)
                                                    } catch (error: Exception) { message = error.message ?: "Could not reject request." }
                                                    finally { submitting = false }
                                                }
                                            }, enabled = !submitting) { Text("Reject") }
                                        }
                                        if (module.key == "attendance") {
                                            OutlinedButton(onClick = {
                                                scope.launch {
                                                    submitting = true
                                                    try {
                                                        val detail = withContext(Dispatchers.IO) {
                                                            ZionAdminApi.attendanceDetails(token, item.optString("id"))
                                                        }
                                                        attendanceSession = detail.optJSONObject("session") ?: item
                                                        attendanceMembers = ZionAdminPermissions(detail.optJSONArray("members"))
                                                        attendanceStatuses = attendanceMembers.associate {
                                                            it.optString("member_id") to it.optString("status")
                                                        }
                                                    } catch (error: Exception) {
                                                        message = error.message ?: "Could not load attendance members."
                                                    } finally { submitting = false }
                                                }
                                            }, enabled = !submitting) { Text("Mark attendance") }
                                        }
                                        if (module.key == "admins") {
                                            OutlinedButton(onClick = {
                                                scope.launch {
                                                    submitting = true
                                                    try {
                                                        val grants = withContext(Dispatchers.IO) {
                                                            ZionAdminApi.adminPermissions(token, item.optString("id"))
                                                        }
                                                        permissionAdminId = item.optString("id")
                                                        permissionAdminName = item.optString("name")
                                                        selectedPermissionPairs = grants.map {
                                                            it.optString("church_id") + "|" + it.optString("module_key")
                                                        }.toSet()
                                                        showPermissionEditor = true
                                                    } catch (error: Exception) {
                                                        message = error.message ?: "Could not load Admin permissions."
                                                    } finally { submitting = false }
                                                }
                                            }, enabled = !submitting) { Text("Permissions") }
                                            val currentlyActive = item.optInt("is_active") == 1
                                            OutlinedButton(onClick = {
                                                scope.launch {
                                                    submitting = true
                                                    try {
                                                        withContext(Dispatchers.IO) {
                                                            ZionAdminApi.setAdminActive(token, item.optString("id"), !currentlyActive)
                                                        }
                                                        message = if (currentlyActive) "Admin account deactivated." else "Admin account activated."
                                                        loadModule(module, selectedChurch)
                                                    } catch (error: Exception) { message = error.message ?: "Could not update admin account." }
                                                    finally { submitting = false }
                                                }
                                            }, enabled = !submitting) { Text(if (currentlyActive) "Deactivate" else "Activate") }
                                        }
                                        if (canEdit && module.key != "attendance" && module.key != "notifications" && module.key != "approvals" && module.key != "admins") {
                                            OutlinedButton(onClick = { openEditor(module, item) }) { Text("Edit") }
                                        }
                                        val canNotifyThisContent = role == "MAIN_ADMIN" ||
                                            (selectedChurch != "*" &&
                                                permissions.any { it.optString("church_id") == selectedChurch && it.optString("module_key") == module.key && it.optInt("can_view") == 1 } &&
                                                permissions.any { it.optString("church_id") == selectedChurch && it.optString("module_key") == "notifications" && it.optInt("can_create") == 1 })
                                        val contentIsPublished = if (module.key == "groups") item.optInt("is_active") == 1
                                            else item.optString("status").uppercase() in listOf("PUBLISHED", "ACTIVE")
                                        if (module.key in listOf("events", "songs", "quotes", "verses", "quizzes", "groups", "media") &&
                                            contentIsPublished && canNotifyThisContent) {
                                            OutlinedButton(onClick = {
                                                scope.launch {
                                                    submitting = true
                                                    try {
                                                        val result = withContext(Dispatchers.IO) {
                                                            ZionAdminApi.notifyContent(token, module.key, item.optString("id"))
                                                        }
                                                        message = if (result.optString("status") == "PENDING") "Notification request sent for Main Admin approval."
                                                            else if (result.optString("status") == "NO_SUBSCRIBERS") "Published, but no registered devices were found for this audience."
                                                            else "Notification request completed. Delivered: " + result.optInt("sent") + ", failed: " + result.optInt("failed")
                                                    } catch (error: Exception) {
                                                        message = error.message ?: "Notification could not be sent."
                                                    } finally { submitting = false }
                                                }
                                            }, enabled = !submitting) { Text("Notify users") }
                                        }
                                        if (module.key == "notifications" && role == "MAIN_ADMIN" && item.optString("status") == "PENDING") {
                                            OutlinedButton(onClick = {
                                                scope.launch {
                                                    submitting = true
                                                    try {
                                                        withContext(Dispatchers.IO) { ZionAdminApi.reviewNotification(token, item.optString("id"), true) }
                                                        message = "Notification approved and delivery attempted."
                                                        loadModule(module, selectedChurch)
                                                    } catch (error: Exception) { message = error.message ?: "Could not approve notification." }
                                                    finally { submitting = false }
                                                }
                                            }, enabled = !submitting) { Text("Approve") }
                                            OutlinedButton(onClick = {
                                                scope.launch {
                                                    submitting = true
                                                    try {
                                                        withContext(Dispatchers.IO) { ZionAdminApi.reviewNotification(token, item.optString("id"), false) }
                                                        message = "Notification request rejected."
                                                        loadModule(module, selectedChurch)
                                                    } catch (error: Exception) { message = error.message ?: "Could not reject notification." }
                                                    finally { submitting = false }
                                                }
                                            }, enabled = !submitting) { Text("Reject") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (message.isNotBlank()) Text(message, color = Color(0xFFB45309), modifier = Modifier.padding(12.dp))
            }
        }
    }
    if (showNotificationDialog) {
        ZionAdminComposeNotificationDialog(
            role = role,
            selectedChurch = selectedChurch,
            churches = churches,
            title = notificationTitle,
            onTitleChange = { notificationTitle = it },
            body = notificationBody,
            onBodyChange = { notificationBody = it },
            audience = notificationAudience,
            onAudienceChange = { notificationAudience = it },
            onChurchChange = { churchId ->
                selectedChurch = churchId
                selectedModule?.let { loadModule(it, churchId) }
            },
            destination = notificationDestination,
            onDestinationChange = { notificationDestination = it },
            busy = notificationBusy,
            message = notificationMessage,
            onDismiss = { if (!notificationBusy) showNotificationDialog = false },
            onSend = {
                scope.launch {
                    notificationBusy = true
                    notificationMessage = ""
                    try {
                        val response = withContext(Dispatchers.IO) {
                            ZionAdminApi.sendNotification(token, notificationTitle.trim(), notificationBody.trim(),
                                notificationAudience, selectedChurch, notificationDestination)
                        }
                        showNotificationDialog = false
                        message = if (response.optString("status") == "NO_SUBSCRIBERS") {
                            "Notification saved, but no registered devices were found for this audience."
                        } else {
                            "Notification sent. Firebase accepted " + response.optInt("sent") +
                                " devices; failed: " + response.optInt("failed") + "."
                        }
                        selectedModule?.let { loadModule(it, selectedChurch) }
                    } catch (error: Exception) {
                        notificationMessage = error.message ?: "Notification could not be sent."
                    } finally { notificationBusy = false }
                }
            }
        )
    }
    if (showPermissionEditor) {
        ZionAdminPermissionDialog(
            adminName = permissionAdminName,
            churches = churches,
            selections = selectedPermissionPairs,
            onSelectionsChange = { selectedPermissionPairs = it },
            onDismiss = { showPermissionEditor = false },
            onSave = {
                scope.launch {
                    submitting = true
                    try {
                        withContext(Dispatchers.IO) {
                            ZionAdminApi.saveAdminPermissions(token, permissionAdminId, selectedPermissionPairs)
                        }
                        showPermissionEditor = false
                        message = "Admin permissions updated."
                        selectedModule?.let { loadModule(it, selectedChurch) }
                    } catch (error: Exception) {
                        message = error.message ?: "Admin permissions could not be saved."
                    } finally { submitting = false }
                }
            },
            busy = submitting
        )
    }
    if (showAdminAssignDialog) {
        ZionAdminAssignmentDialog(
            members = memberCandidates,
            churches = churches,
            selectedMemberId = selectedCandidateId,
            onMemberChange = { selectedCandidateId = it },
            selectedChurchId = assignmentChurchId,
            onChurchChange = { assignmentChurchId = it },
            password = assignmentPassword,
            onPasswordChange = { assignmentPassword = it },
            selectedModules = assignmentModules,
            onModulesChange = { assignmentModules = it },
            busy = assignmentBusy,
            message = assignmentMessage,
            onDismiss = { showAdminAssignDialog = false },
            onSave = {
                scope.launch {
                    assignmentBusy = true
                    assignmentMessage = ""
                    try {
                        withContext(Dispatchers.IO) {
                            ZionAdminApi.assignMemberAsAdmin(token, selectedCandidateId, assignmentPassword,
                                assignmentChurchId, assignmentModules)
                        }
                        showAdminAssignDialog = false
                        assignmentPassword = ""
                        message = "Small Admin access assigned to the selected member."
                        selectedModule?.let { loadModule(it, selectedChurch) }
                    } catch (error: Exception) {
                        assignmentMessage = error.message ?: "Could not assign Admin access."
                    } finally { assignmentBusy = false }
                }
            }
        )
    }
    attendanceSession?.let { session ->
        ZionAttendanceDialog(
            session = session,
            members = attendanceMembers,
            statuses = attendanceStatuses,
            onStatusChange = { memberId, status -> attendanceStatuses = attendanceStatuses + (memberId to status) },
            onDismiss = { attendanceSession = null },
            onSave = {
                scope.launch {
                    submitting = true
                    try {
                        val saved = withContext(Dispatchers.IO) {
                            ZionAdminApi.saveAttendance(token, session.optString("id"), attendanceStatuses)
                        }
                        message = "Attendance saved for " + saved.optInt("saved") + " members."
                        attendanceSession = null
                        selectedModule?.let { loadModule(it, selectedChurch) }
                    } catch (error: Exception) {
                        message = error.message ?: "Attendance could not be saved."
                    } finally { submitting = false }
                }
            }
        )
    }
}

@Composable
private fun ZionAdminComposeNotificationDialog(
    role: String,
    selectedChurch: String,
    churches: List<JSONObject>,
    title: String,
    onTitleChange: (String) -> Unit,
    body: String,
    onBodyChange: (String) -> Unit,
    audience: String,
    onAudienceChange: (String) -> Unit,
    onChurchChange: (String) -> Unit,
    destination: String,
    onDestinationChange: (String) -> Unit,
    busy: Boolean,
    message: String,
    onDismiss: () -> Unit,
    onSend: () -> Unit
) {
    val destinations = listOf(
        "home" to "Home",
        "events" to "Events",
        "songs" to "Songs",
        "quotes" to "Encouragement",
        "quizzes" to "Quizzes",
        "audiobooks" to "Audiobooks",
        "videos" to "Videos",
        "verses" to "Daily verses",
        "groups" to "Groups"
    )
    var audienceExpanded by remember { mutableStateOf(false) }
    var destinationExpanded by remember { mutableStateOf(false) }
    var churchExpanded by remember { mutableStateOf(false) }
    val churchName = churches.firstOrNull { it.optString("id") == selectedChurch }?.optString("name")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New push notification", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, onTitleChange, label = { Text("Notification title") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(body, onBodyChange, label = { Text("Message") },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6)
                Text("Audience", fontWeight = FontWeight.SemiBold)
                Box {
                    OutlinedButton(onClick = { audienceExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(when (audience) {
                            "ALL" -> "All users — church and non-church"
                            "OTHERS" -> "Others — users without a church"
                            else -> "One church — " + (churchName ?: "select a church")
                        })
                    }
                    DropdownMenu(expanded = audienceExpanded, onDismissRequest = { audienceExpanded = false }) {
                        DropdownMenuItem(text = { Text("One church") }, onClick = { onAudienceChange("CHURCH"); audienceExpanded = false })
                        if (role == "MAIN_ADMIN") {
                            DropdownMenuItem(text = { Text("All users") }, onClick = { onAudienceChange("ALL"); audienceExpanded = false })
                            DropdownMenuItem(text = { Text("Others only") }, onClick = { onAudienceChange("OTHERS"); audienceExpanded = false })
                        }
                    }
                }
                if (audience == "CHURCH") {
                    Box {
                        OutlinedButton(onClick = { churchExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(churchName ?: "Choose one church")
                        }
                        DropdownMenu(expanded = churchExpanded, onDismissRequest = { churchExpanded = false }) {
                            churches.forEach { church ->
                                DropdownMenuItem(text = { Text(church.optString("name")) }, onClick = {
                                    onChurchChange(church.optString("id"))
                                    churchExpanded = false
                                })
                            }
                        }
                    }
                    Text("Notifications will go only to devices registered for this church.",
                        color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                }
                Text("Open destination", fontWeight = FontWeight.SemiBold)
                Box {
                    OutlinedButton(onClick = { destinationExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(destinations.firstOrNull { it.first == destination }?.second ?: "Home")
                    }
                    DropdownMenu(expanded = destinationExpanded, onDismissRequest = { destinationExpanded = false }) {
                        destinations.forEach { (value, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { onDestinationChange(value); destinationExpanded = false })
                        }
                    }
                }
                Text("FCM accepted counts do not prove that a person opened the notification. Test a registered device.",
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                if (message.isNotBlank()) Text(message, color = Color(0xFFB45309))
            }
        },
        confirmButton = {
            Button(onClick = onSend,
                enabled = !busy && title.isNotBlank() && body.isNotBlank() &&
                    (audience != "CHURCH" || (selectedChurch.isNotBlank() && selectedChurch != "*"))) {
                Text(if (busy) "Sending…" else "Send notification")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } }
    )
}

@Composable
private fun ZionAdminPermissionDialog(
    adminName: String,
    churches: List<JSONObject>,
    selections: Set<String>,
    onSelectionsChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    busy: Boolean
) {
    val modules = listOf(
        "members" to "Members",
        "groups" to "Groups",
        "attendance" to "Attendance",
        "events" to "Events",
        "songs" to "Songs",
        "quotes" to "Encouragement",
        "verses" to "Daily verses",
        "quizzes" to "Quizzes",
        "tests" to "Tests",
        "finance" to "Finance",
        "notifications" to "Notifications",
        "media" to "Media",
        "prayer_requests" to "Prayer requests",
        "donations" to "Donations",
        "reports" to "Reports",
        "settings" to "Settings",
        "dashboard" to "Dashboard"
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Permissions · " + adminName, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Select the modules this Small Admin can access. Each checked module receives view, create and edit permission for that church. Saving replaces this Admin's current assignments.",
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                churches.forEach { church ->
                    val churchId = church.optString("id")
                    Text(church.optString("name"), fontWeight = FontWeight.Bold)
                    modules.forEach { (moduleKey, label) ->
                        val key = churchId + "|" + moduleKey
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = selections.contains(key),
                                onCheckedChange = { checked ->
                                    onSelectionsChange(if (checked) selections + key else selections - key)
                                }
                            )
                            Text(label)
                        }
                    }
                    HorizontalDivider()
                }
                Text("Delete permission is not granted by this editor.", color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = onSave, enabled = !busy && selections.isNotEmpty()) {
                Text(if (busy) "Saving…" else "Save permissions")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } }
    )
}

@Composable
private fun ZionAdminAssignmentDialog(
    members: List<JSONObject>,
    churches: List<JSONObject>,
    selectedMemberId: String,
    onMemberChange: (String) -> Unit,
    selectedChurchId: String,
    onChurchChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    selectedModules: Set<String>,
    onModulesChange: (Set<String>) -> Unit,
    busy: Boolean,
    message: String,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    val contextModules = listOf(
        "members" to "Members",
        "groups" to "Groups",
        "attendance" to "Attendance",
        "events" to "Events",
        "songs" to "Songs",
        "quotes" to "Encouragement",
        "verses" to "Daily verses",
        "quizzes" to "Quizzes",
        "finance" to "Finance",
        "notifications" to "Notifications",
        "media" to "Media",
        "prayer_requests" to "Prayer requests"
    )
    var memberPicker by remember { mutableStateOf(false) }
    var churchPicker by remember { mutableStateOf(false) }
    val selectedMember = members.firstOrNull { it.optString("id") == selectedMemberId }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Assign Small Admin access", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Select an existing active member. The member needs a valid email address. Permissions will be limited to the selected church.",
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                Box {
                    OutlinedButton(onClick = { memberPicker = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(selectedMember?.let { it.optString("name") + " · " + it.optString("email") } ?: "Choose member")
                    }
                    DropdownMenu(expanded = memberPicker, onDismissRequest = { memberPicker = false }) {
                        members.forEach { member ->
                            DropdownMenuItem(
                                text = { Text(member.optString("name") + " · " + member.optString("email")) },
                                onClick = { onMemberChange(member.optString("id")); memberPicker = false }
                            )
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { churchPicker = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(churches.firstOrNull { it.optString("id") == selectedChurchId }?.optString("name") ?: "Choose church")
                    }
                    DropdownMenu(expanded = churchPicker, onDismissRequest = { churchPicker = false }) {
                        churches.forEach { church ->
                            DropdownMenuItem(text = { Text(church.optString("name")) }, onClick = {
                                onChurchChange(church.optString("id"))
                                churchPicker = false
                            })
                        }
                    }
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = { Text("Temporary sign-in password (12+ characters)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation()
                )
                Text("Grant access to these sections", fontWeight = FontWeight.SemiBold)
                contextModules.forEach { (key, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = selectedModules.contains(key),
                            onCheckedChange = { checked ->
                                onModulesChange(if (checked) selectedModules + key else selectedModules - key)
                            }
                        )
                        Text(label)
                    }
                }
                if (message.isNotBlank()) Text(message, color = Color(0xFFB45309))
            }
        },
        confirmButton = {
            Button(
                onClick = onSave,
                enabled = !busy && selectedMemberId.isNotBlank() && selectedChurchId.isNotBlank() &&
                    password.length >= 12 && selectedModules.isNotEmpty()
            ) { Text(if (busy) "Saving…" else "Assign access") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } }
    )
}

@Composable
private fun ZionAttendanceDialog(
    session: JSONObject,
    members: List<JSONObject>,
    statuses: Map<String, String>,
    onStatusChange: (String, String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    val choices = listOf("PRESENT", "ABSENT", "LATE", "EARLY_OUT", "HALF_DAY", "ON_LEAVE")
    var expandedMember by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Mark attendance", fontWeight = FontWeight.Bold)
                Text(session.optString("title") + " · " + session.optString("session_date"),
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Choose a status for each person. Only members with a selected status will be saved.",
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                members.forEach { member ->
                    val id = member.optString("member_id")
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(member.optString("name", "Member"), fontWeight = FontWeight.SemiBold)
                            Text(member.optString("member_code"), color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
                        }
                        Box {
                            OutlinedButton(onClick = { expandedMember = if (expandedMember == id) "" else id }) {
                                Text(statuses[id]?.ifBlank { "Not marked" } ?: "Not marked")
                            }
                            DropdownMenu(expanded = expandedMember == id, onDismissRequest = { expandedMember = "" }) {
                                choices.forEach { choice ->
                                    DropdownMenuItem(text = { Text(choice.replace("_", " ")) }, onClick = {
                                        onStatusChange(id, choice)
                                        expandedMember = ""
                                    })
                                }
                                DropdownMenuItem(text = { Text("Clear") }, onClick = {
                                    onStatusChange(id, "")
                                    expandedMember = ""
                                })
                            }
                        }
                    }
                    HorizontalDivider()
                }
                if (members.isEmpty()) Text("No active members are available for this attendance session.")
            }
        },
        confirmButton = { Button(onClick = onSave, enabled = members.isNotEmpty() && statuses.values.any { it.isNotBlank() }) { Text("Save attendance") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ZionAdminStat(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(14.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(label, color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun ZionAdminPermissions(array: JSONArray?): List<JSONObject> {
    if (array == null) return emptyList()
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            add(item)
        }
    }
}
