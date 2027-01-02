package com.ziontechnyp.churchadmin

import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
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

    fun financeOverview(token: String, churchId: String): JSONObject =
        call("/api/finance/events?church_id=" + enc(churchId), token = token)

    fun attendanceEvents(token: String, churchId: String): List<JSONObject> =
        jsonObjects(call("/api/attendance?church_id=" + enc(churchId) + "&include_events=1", token = token).optJSONArray("events"))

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


    fun studyResources(token: String): List<JSONObject> =
        jsonObjects(call("/api/study/admin/resources", token = token).optJSONArray("resources"))

    fun uploadStudyPdf(token: String, filename: String, title: String, language: String, bytes: ByteArray): JSONObject {
        val boundary = "ZionAdminStudy" + java.util.UUID.randomUUID().toString().replace("-", "")
        val connection = (URL(ZION_ADMIN_API + "/api/study/admin/resources").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30000
            readTimeout = 150000
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer " + token)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary)
        }
        val body = ByteArrayOutputStream()
        fun field(name: String, value: String) {
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").toByteArray(Charsets.UTF_8))
        }
        field("title", title)
        field("language", language)
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" +
            filename.replace("\"", "") + "\"\r\nContent-Type: application/pdf\r\n\r\n").toByteArray(Charsets.UTF_8))
        body.write(bytes)
        body.write(("\r\n--" + boundary + "--\r\n").toByteArray(Charsets.UTF_8))
        try {
            connection.outputStream.use { it.write(body.toByteArray()) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = if (raw.isBlank()) JSONObject() else JSONObject(raw)
            if (status !in 200..299) throw IOException(json.optString("error", "PDF upload failed (HTTP " + status + ")"))
            return json
        } finally { connection.disconnect() }
    }

    private fun downloadTeluguIrvUsfm(token: String): ByteArray {
        val connection = (URL(ZION_ADMIN_API + "/api/admin/bible/default-telugu-irv/source").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30000
            readTimeout = 90000
            setRequestProperty("Accept", "application/zip")
            setRequestProperty("Authorization", "Bearer " + token)
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                val error = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IOException(runCatching { JSONObject(error).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: "Could not download Telugu IRV source (HTTP " + status + ").")
            }
            return connection.inputStream.use { it.readBytes() }
        } finally { connection.disconnect() }
    }

    private fun downloadTeluguOldVersion1929(token: String): ByteArray {
        val connection = (URL(ZION_ADMIN_API + "/api/admin/bible/telugu-old-version-1929/source").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30000
            readTimeout = 120000
            setRequestProperty("Accept", "application/zip")
            setRequestProperty("Authorization", "Bearer " + token)
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                val error = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IOException(runCatching { JSONObject(error).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: "Could not download Telugu Old Version 1929 source (HTTP " + status + ").")
            }
            return connection.inputStream.use { it.readBytes() }
        } finally { connection.disconnect() }
    }

    private data class TeluguVerseImport(val chapter: Int, val verse: Int, val text: String)
    private data class TeluguBookImport(
        val code: String, val name: String, val order: Int, val chapters: Int,
        val verses: List<TeluguVerseImport>
    )

    private val teluguBookCodes = listOf(
        "GEN","EXO","LEV","NUM","DEU","JOS","JDG","RUT","1SA","2SA","1KI","2KI","1CH","2CH","EZR","NEH","EST","JOB",
        "PSA","PRO","ECC","SNG","ISA","JER","LAM","EZK","DAN","HOS","JOL","AMO","OBA","JON","MIC","NAM","HAB","ZEP",
        "HAG","ZEC","MAL","MAT","MRK","LUK","JHN","ACT","ROM","1CO","2CO","GAL","EPH","PHP","COL","1TH","2TH","1TI",
        "2TI","TIT","PHM","HEB","JAS","1PE","2PE","1JN","2JN","3JN","JUD","REV"
    )
    private val teluguFallbackBookNames = listOf(
        "ఆదికాండము","నిర్గమకాండము","లేవీయకాండము","సంఖ్యాకాండము","ద్వితీయోపదేశకాండము","యెహోషువ","న్యాయాధిపతులు","రూతు",
        "1 సమూయేలు","2 సమూయేలు","1 రాజులు","2 రాజులు","1 దినవృత్తాంతములు","2 దినవృత్తాంతములు","ఎజ్రా","నెహెమ్యా","ఎస్తేరు","యోబు",
        "కీర్తనలు","సామెతలు","ప్రసంగి","పరమగీతము","యెషయా","యిర్మీయా","విలాపవాక్యములు","యెహెజ్కేలు","దానియేలు","హోషేయ","యోవేలు","ఆమోసు",
        "ఓబద్యా","యోనా","మీకా","నహూము","హబక్కూకు","జెఫన్యా","హగ్గయి","జెకర్యా","మలాకీ","మత్తయి","మార్కు","లూకా","యోహాను","అపొస్తలుల కార్యములు",
        "రోమీయులకు","1 కొరింథీయులకు","2 కొరింథీయులకు","గలతీయులకు","ఎఫెసీయులకు","ఫిలిప్పీయులకు","కొలొస్సయులకు","1 థెస్సలొనీకయులకు",
        "2 థెస్సలొనీకయులకు","1 తిమోతికి","2 తిమోతికి","తీతుకు","ఫిలేమోనుకు","హెబ్రీయులకు","యాకోబు","1 పేతురు","2 పేతురు",
        "1 యోహాను","2 యోహాను","3 యోహాను","యూదా","ప్రకటన గ్రంథము"
    )

    private fun usfmHeader(text: String, marker: String): String =
        Regex("\\\\" + marker + "\\s+([^\\r\\n]+)").find(text)?.groupValues?.get(1)?.substringBefore("\\").orEmpty().trim()

    private fun cleanUsfmVerse(source: String): String {
        var value = source
        value = Regex("\\\\f\\b[\\s\\S]*?\\\\f\\*").replace(value, " ")
        value = Regex("\\\\x\\b[\\s\\S]*?\\\\x\\*").replace(value, " ")
        value = Regex("\\\\w\\s+([^|\\\\]+)\\|[^\\\\]*\\\\w\\*").replace(value, "$1")
        value = Regex("\\\\[+]?[A-Za-z][A-Za-z0-9]*\\*?").replace(value, " ")
        return value.replace(Regex("[\\r\\n\\t]+"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun parseTeluguUsfmArchive(bytes: ByteArray): List<TeluguBookImport> {
        val parsed = mutableMapOf<String, TeluguBookImport>()
        val zip = ZipInputStream(ByteArrayInputStream(bytes), Charsets.UTF_8)
        zip.use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (!entry.isDirectory && (entry.name.endsWith(".sfm", true) || entry.name.endsWith(".usfm", true))) {
                    val source = input.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF")
                    val code = Regex("\\\\id\\s+([A-Z0-9]{3})").find(source)?.groupValues?.get(1)?.uppercase().orEmpty()
                    val order = teluguBookCodes.indexOf(code) + 1
                    if (order > 0) {
                        val tocName = usfmHeader(source, "toc2").ifBlank { usfmHeader(source, "toc1") }
                            .ifBlank { usfmHeader(source, "h") }
                        val chapterMarks = Regex("\\\\c\\s+(\\d+)").findAll(source).toList()
                        val verses = mutableListOf<TeluguVerseImport>()
                        chapterMarks.forEachIndexed chapterLoop@ { chapterIndex, chapterMark ->
                            val chapter = chapterMark.groupValues[1].toIntOrNull() ?: return@chapterLoop
                            val start = chapterMark.range.last + 1
                            val end = if (chapterIndex + 1 < chapterMarks.size) chapterMarks[chapterIndex + 1].range.first else source.length
                            val segment = source.substring(start, end)
                            val verseMarks = Regex("\\\\v\\s+(\\d+)(?:-[0-9]+)?\\s+").findAll(segment).toList()
                            verseMarks.forEachIndexed verseLoop@ { verseIndex, verseMark ->
                                val verseNumber = verseMark.groupValues[1].toIntOrNull() ?: return@verseLoop
                                val verseStart = verseMark.range.last + 1
                                val verseEnd = if (verseIndex + 1 < verseMarks.size) verseMarks[verseIndex + 1].range.first else segment.length
                                val verseText = cleanUsfmVerse(segment.substring(verseStart, verseEnd))
                                if (verseText.isNotBlank()) verses.add(TeluguVerseImport(chapter, verseNumber, verseText))
                            }
                        }
                        val chapters = chapterMarks.mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull() ?: 0
                        if (chapters > 0 && verses.isNotEmpty()) {
                            parsed[code] = TeluguBookImport(code, tocName.ifBlank { teluguFallbackBookNames[order - 1] },
                                order, chapters, verses.distinctBy { it.chapter to it.verse }.sortedWith(compareBy<TeluguVerseImport> { it.chapter }.thenBy { it.verse }))
                        }
                    }
                }
                input.closeEntry()
            }
        }
        return parsed.values.sortedBy { it.order }
    }

    fun installDefaultTeluguIrv(token: String, onProgress: (String) -> Unit): JSONObject {
        onProgress("Downloading the licensed full Telugu IRV Bible source…")
        val zipBytes = downloadTeluguIrvUsfm(token)
        onProgress("Reading and validating all Bible books…")
        val books = parseTeluguUsfmArchive(zipBytes)
        val totalVerses = books.sumOf { it.verses.size }
        if (books.size != 66 || books.map { it.code }.toSet().size != 66 || totalVerses < 20000) {
            val missing = teluguBookCodes.filterNot { code -> books.any { it.code == code } }
            throw IOException("The Telugu source must contain all 66 Bible books and at least 20,000 verses. Found " + books.size + " books and " + totalVerses + " verses. Missing: " + missing.joinToString(", ") + ". Nothing was published.")
        }
        val translation = call("/api/admin/bible/translations", "POST",
            JSONObject()
                .put("code", "IRVTEL2019")
                .put("name", "ఇండియన్ రివైజ్డ్ వెర్షన్ (IRV) - తెలుగు -2019")
                .put("language", "Telugu")
                .put("license_name", "Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0)")
                .put("license_url", "https://creativecommons.org/licenses/by-sa/4.0/")
                .put("copyright_notice", "Copyright © 2017, 2019 Bridge Connectivity Solutions. Telugu Indian Revised Version Bible. Source: eBible.org / Free Bibles India. Licensed under CC BY-SA 4.0. If modified, changes are not endorsed by the original licensor; redistributed adaptations must use the same licence.")
                .put("offline_download_allowed", true), token)
        val translationId = translation.optString("translation_id")
        if (translationId.isBlank()) throw IOException("Could not create Telugu IRV translation.")
        val booksPayload = JSONArray()
        books.forEach { book ->
            booksPayload.put(JSONObject().put("book_order", book.order).put("name", book.name)
                .put("abbreviation", book.code).put("chapter_count", book.chapters))
        }
        val savedBooks = call("/api/admin/bible/books", "POST",
            JSONObject().put("translation_id", translationId).put("books", booksPayload), token).optJSONArray("books")
            ?: throw IOException("Could not create Telugu Bible book list.")
        val bookIds = mutableMapOf<Int, String>()
        for (index in 0 until savedBooks.length()) {
            val item = savedBooks.optJSONObject(index) ?: continue
            bookIds[item.optInt("book_order")] = item.optString("book_id")
        }
        var uploaded = 0
        books.forEach { book ->
            val bookId = bookIds[book.order] ?: throw IOException("Missing database ID for " + book.name)
            book.verses.chunked(500).forEach { batch ->
                val verseArray = JSONArray()
                batch.forEach { verse ->
                    verseArray.put(JSONObject().put("chapter_number", verse.chapter).put("verse_number", verse.verse).put("verse_text", verse.text))
                }
                call("/api/admin/bible/verses/import", "POST",
                    JSONObject().put("translation_id", translationId).put("book_id", bookId).put("verses", verseArray), token)
                uploaded += batch.size
                onProgress("Importing Telugu IRV: " + uploaded + " / " + totalVerses + " verses…")
            }
        }
        val published = call("/api/admin/bible/translations/" + enc(translationId) + "/publish", "POST", JSONObject(), token)
        onProgress("Published the complete Telugu IRV Bible: " + published.optInt("books") + " books and " + published.optInt("verses") + " verses.")
        return published
    }
    fun installTeluguOldVersion1929(token: String, onProgress: (String) -> Unit): JSONObject {
        onProgress("Downloading the Telugu Old Version 1929 source and MIT licence…")
        val zipBytes = downloadTeluguOldVersion1929(token)
        onProgress("Reading and validating all 66 Telugu Old Version books…")
        val books = parseTeluguUsfmArchive(zipBytes)
        val totalVerses = books.sumOf { it.verses.size }
        if (books.size != 66 || books.map { it.code }.toSet().size != 66 || totalVerses < 20000) {
            val missing = teluguBookCodes.filterNot { code -> books.any { it.code == code } }
            throw IOException("Telugu Old Version 1929 must contain all 66 books and at least 20,000 verses. Found " +
                books.size + " books and " + totalVerses + " verses. Missing: " + missing.joinToString(", ") + ". Nothing was published.")
        }
        val translation = call("/api/admin/bible/translations", "POST",
            JSONObject()
                .put("code", "TBO1929")
                .put("name", "తెలుగు బైబిల్ — పాత వెర్షన్ (1929)")
                .put("language", "Telugu")
                .put("license_name", "MIT License")
                .put("license_url", "https://github.com/tfbf/Bible-Telugu-1929/blob/8d9f7541dc01046939cd75fe02da256d8a022b88/LICENSE")
                .put("copyright_notice", "Telugu Bible 1929 Edition. Source repository: The Free Bible Foundation, https://github.com/tfbf/Bible-Telugu-1929 (commit 8d9f7541dc01046939cd75fe02da256d8a022b88). Repository files are distributed under the MIT License; retain the copyright notice: Copyright (c) 2019 The Free Bible Foundation. This is the Telugu Old Version (1929), not a literal Telugu translation of the English King James Version.")
                .put("offline_download_allowed", true), token)
        val translationId = translation.optString("translation_id")
        if (translationId.isBlank()) throw IOException("Could not create the Telugu Old Version 1929 translation.")
        val booksPayload = JSONArray()
        books.forEach { book ->
            booksPayload.put(JSONObject().put("book_order", book.order).put("name", book.name)
                .put("abbreviation", book.code).put("chapter_count", book.chapters))
        }
        val savedBooks = call("/api/admin/bible/books", "POST",
            JSONObject().put("translation_id", translationId).put("books", booksPayload), token).optJSONArray("books")
            ?: throw IOException("Could not create the Telugu Old Version 1929 book list.")
        val bookIds = mutableMapOf<Int, String>()
        for (index in 0 until savedBooks.length()) {
            val item = savedBooks.optJSONObject(index) ?: continue
            bookIds[item.optInt("book_order")] = item.optString("book_id")
        }
        var uploaded = 0
        books.forEach { book ->
            val bookId = bookIds[book.order] ?: throw IOException("Missing database ID for " + book.name)
            book.verses.chunked(500).forEach { batch ->
                val verseArray = JSONArray()
                batch.forEach { verse ->
                    verseArray.put(JSONObject().put("chapter_number", verse.chapter).put("verse_number", verse.verse).put("verse_text", verse.text))
                }
                call("/api/admin/bible/verses/import", "POST",
                    JSONObject().put("translation_id", translationId).put("book_id", bookId).put("verses", verseArray), token)
                uploaded += batch.size
                onProgress("Importing Telugu Old Version 1929: " + uploaded + " / " + totalVerses + " verses…")
            }
        }
        val published = call("/api/admin/bible/translations/" + enc(translationId) + "/publish", "POST", JSONObject(), token)
        onProgress("Published Telugu Old Version 1929: " + published.optInt("books") + " books and " + published.optInt("verses") + " verses.")
        return published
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
        af("welcome_message", "User App welcome message", multiline = true, hint = "Grow in faith.\nStay connected."),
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
    ZionAdminModule("attendance", "Attendance", "Create a session once, then reopen it any time to review or edit saved attendance.", listOf(
        af("title", "Session / event title", true), af("session_date", "Date (YYYY-MM-DD)", true),
        af("service_name", "Service / session", hint = "Sunday service or Event")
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
    ZionAdminModule("prayer_requests", "Prayer requests", "Record a prayer request on behalf of someone and manage requests shared with your church.", listOf(
        af("display_name", "Person's name", true), af("request_text", "Prayer request", true, multiline = true),
        af("requester_phone", "Contact phone"), af("requester_email", "Contact email"), af("requester_city", "City"),
        af("category", "Category", hint = "OTHER"), af("urgency", "Priority", hint = "NORMAL"),
        af("preferred_contact", "Preferred contact", hint = "NONE"), af("is_private", "Keep this request private", hint = "1"),
        af("status", "Request status", hint = "PENDING"), af("review_note", "Admin note", multiline = true)
    ), createAllowed = true),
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
        af("donation_note", "Donation note"),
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

@OptIn(ExperimentalLayoutApi::class)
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
    var financeEvents by remember { mutableStateOf(emptyList<JSONObject>()) }
    var attendanceEvents by remember { mutableStateOf(emptyList<JSONObject>()) }
    var searchQuery by remember { mutableStateOf("") }
    var memberStatusFilter by remember { mutableStateOf("ALL") }
    var financeTypeFilter by remember { mutableStateOf("ALL") }
    var attendanceEventPickerExpanded by remember { mutableStateOf(false) }
    var selectedAttendanceEventId by remember { mutableStateOf("") }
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
    var showStudyLibrary by remember { mutableStateOf(false) }
    var studyResources by remember { mutableStateOf(emptyList<JSONObject>()) }
    var studyLibraryBusy by remember { mutableStateOf(false) }
    var studyLibraryLoading by remember { mutableStateOf(false) }
    var studyLibraryMessage by remember { mutableStateOf("") }
    var studyPdfTitle by remember { mutableStateOf("") }
    var studyPdfLanguage by remember { mutableStateOf("Telugu") }

    fun loadStudyResources() {
        if (role != "MAIN_ADMIN" || token.isBlank()) return
        scope.launch {
            studyLibraryLoading = true
            try {
                studyResources = withContext(Dispatchers.IO) { ZionAdminApi.studyResources(token) }
            } catch (error: Exception) {
                studyLibraryMessage = error.message ?: "Could not load the shared study library."
            } finally { studyLibraryLoading = false }
        }
    }

    val studyPdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && role == "MAIN_ADMIN") {
            scope.launch {
                studyLibraryBusy = true
                studyLibraryMessage = "Reading PDF…"
                try {
                    val saved = withContext(Dispatchers.IO) {
                        val filename = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        } ?: "study-resource.pdf"
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: throw IOException("Could not read the selected PDF.")
                        if (bytes.size > 4 * 1024 * 1024) throw IOException("Choose a text-searchable PDF smaller than 4 MiB.")
                        if (!filename.endsWith(".pdf", true)) throw IOException("Only PDF files are supported.")
                        ZionAdminApi.uploadStudyPdf(token, filename, studyPdfTitle.ifBlank { filename.substringBeforeLast(".") },
                            studyPdfLanguage, bytes)
                    }
                    studyPdfTitle = ""
                    studyLibraryMessage = saved.optString("message", "PDF added to the shared library.")
                    loadStudyResources()
                } catch (error: Exception) {
                    studyLibraryMessage = error.message ?: "PDF upload failed."
                } finally { studyLibraryBusy = false }
            }
        }
    }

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

    LaunchedEffect(role, token) {
        if (role == "MAIN_ADMIN" && token.isNotBlank()) loadStudyResources()
    }

    fun loadModule(module: ZionAdminModule, churchId: String) {
        scope.launch {
            loading = true
            message = ""
            try {
                val result = withContext(Dispatchers.IO) {
                    val items = ZionAdminApi.moduleItems(token, module.key, churchId)
                    val overview = if (module.key == "finance" && churchId.isNotBlank()) {
                        ZionAdminApi.financeOverview(token, churchId)
                    } else null
                    val events = if (module.key == "attendance" && churchId.isNotBlank()) {
                        ZionAdminApi.attendanceEvents(token, churchId)
                    } else emptyList()
                    Triple(items, overview, events)
                }
                records = result.first
                financeTotals = result.second?.optJSONObject("totals")
                financeEvents = result.second?.optJSONArray("items")?.let { ZionAdminPermissions(it) } ?: emptyList()
                attendanceEvents = result.third
            } catch (error: Exception) {
                records = emptyList()
                financeTotals = null
                financeEvents = emptyList()
                attendanceEvents = emptyList()
                val reason = error.message ?: "Could not load this section."
                message = when {
                    module.key == "members" && reason.contains("Access denied", ignoreCase = true) ->
                        "Your Small Admin account needs Members · View permission from the Main Admin before the member directory can load."
                    module.key == "attendance" && reason.contains("Access denied", ignoreCase = true) ->
                        "Your Small Admin account needs Attendance · View, Create or Edit permission for this church."
                    else -> reason
                }
            } finally {
                loading = false
            }
        }
    }

    fun openEditor(module: ZionAdminModule, record: JSONObject?) {
        editorModule = module
        editingRecord = record
        attendanceEventPickerExpanded = false
        selectedAttendanceEventId = ""
        val defaults = module.fields.associate { field ->
            val existing = jsonValue(record, field.key)
            field.key to if (existing.isNotBlank()) existing else field.hint
        }.toMutableMap()
        if (module.key == "attendance" && record == null) {
            defaults["service_name"] = "Event"
        }
        if (module.key == "prayer_requests" && record == null) {
            defaults["category"] = "OTHER"
            defaults["urgency"] = "NORMAL"
            defaults["preferred_contact"] = "NONE"
            defaults["is_private"] = "1"
        }
        if (module.key == "finance" && record == null) {
            defaults["entry_type"] = "INCOME"
            defaults["category"] = "OFFERING"
            defaults["event_id"] = ""
            defaults["amount_minor"] = ""
        }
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
                val saved = withContext(Dispatchers.IO) {
                    ZionAdminApi.saveModule(token, module.key, currentId, payload)
                }
                editorModule = null
                editingRecord = null
                selectedAttendanceEventId = ""
                message = if (module.key == "attendance" && saved.optBoolean("already_exists")) {
                    "This session already exists. Open the existing attendance row to review or edit it."
                } else if (module.key == "prayer_requests") {
                    "Prayer request saved privately for the selected church."
                } else {
                    module.title + " saved successfully."
                }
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
        financeEvents = emptyList()
        attendanceEvents = emptyList()
        searchQuery = ""
        message = "Signed out."
    }

    val visibleModules = ZION_ADMIN_MODULES.filter { module ->
        when {
            module.mainOnly && role != "MAIN_ADMIN" -> false
            role == "MAIN_ADMIN" -> true
            else -> permissions.any {
                it.optString("module_key") == module.key &&
                    (it.optInt("can_view") == 1 || it.optInt("can_create") == 1 || it.optInt("can_edit") == 1)
            }
        }
    }
    val canCreate = selectedModule?.let { module ->
        role == "MAIN_ADMIN" || permissions.any { it.optString("module_key") == module.key && it.optInt("can_create") == 1 }
    } ?: false
    val canEdit = selectedModule?.let { module ->
        role == "MAIN_ADMIN" || permissions.any { it.optString("module_key") == module.key && it.optInt("can_edit") == 1 }
    } ?: false
    val canView = selectedModule?.let { module ->
        role == "MAIN_ADMIN" || permissions.any { it.optString("module_key") == module.key && it.optInt("can_view") == 1 }
    } ?: false
    val canManageAttendance = role == "MAIN_ADMIN" || permissions.any {
        it.optString("module_key") == "attendance" && it.optString("church_id") == selectedChurch &&
            (it.optInt("can_create") == 1 || it.optInt("can_edit") == 1)
    }
    val currentModuleKey = selectedModule?.key.orEmpty()
    val visibleRecords = records.filter { item ->
        val matchesSearch = searchQuery.isBlank() || item.toString().contains(searchQuery.trim(), ignoreCase = true)
        val recordStatus = if (currentModuleKey == "churches") {
            if (item.optInt("is_active", 1) == 1) "ACTIVE" else "INACTIVE"
        } else item.optString("status").uppercase()
        val matchesStatus = when {
            currentModuleKey !in listOf("members", "churches") -> true
            memberStatusFilter == "ALL" -> true
            else -> recordStatus == memberStatusFilter
        }
        val matchesFinance = currentModuleKey != "finance" || financeTypeFilter == "ALL" ||
            item.optString("entry_type").equals(financeTypeFilter, ignoreCase = true)
        matchesSearch && matchesStatus && matchesFinance
    }

    fun openModule(module: ZionAdminModule) {
        searchQuery = ""
        memberStatusFilter = "ALL"
        financeTypeFilter = "ALL"
        selectedModule = module
        val targetChurch = if (module.key == "attendance" && selectedChurch == "*")
            churches.firstOrNull()?.optString("id").orEmpty() else selectedChurch
        if (module.key == "attendance" && targetChurch.isBlank()) {
            message = "Create or select a church before opening attendance."
            selectedModule = null
        } else {
            if (targetChurch != selectedChurch) selectedChurch = targetChurch
            loadModule(module, targetChurch)
        }
    }

    BackHandler(enabled = token.isNotBlank()) {
        when {
            editorModule != null -> { editorModule = null; editingRecord = null }
            selectedModule != null -> { selectedModule = null; records = emptyList() }
            else -> onExit()
        }
    }

    if (token.isBlank()) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFFF4F6FB)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    color = Color.White,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, Color(0xFFE7EBF3))
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(28.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Box(
                                Modifier.size(56.dp).clip(RoundedCornerShape(18.dp))
                                    .background(Brush.linearGradient(listOf(Color(0xFF172B63), Color(0xFF3155B7)))),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Z", color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black)
                            }
                            Column {
                                Text("ZION", color = Color(0xFF182B5B), fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge)
                                Text("CHURCH ADMIN", color = Color(0xFF73809A), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Welcome back", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                        Text(
                            "Sign in to manage your church workspace, people and ministry activity.",
                            color = Color(0xFF667085),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text("Admin email") },
                            placeholder = { Text("name@church.org") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFF3155B7),
                                unfocusedBorderColor = Color(0xFFD8DFEA)
                            )
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Password") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            visualTransformation = PasswordVisualTransformation(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFF3155B7),
                                unfocusedBorderColor = Color(0xFFD8DFEA)
                            )
                        )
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
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF294DAA))
                        ) {
                            if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                            else Text("Sign in to Admin", fontWeight = FontWeight.SemiBold)
                        }
                        if (message.isNotBlank()) {
                            Surface(color = Color(0xFFFFF3F0), shape = RoundedCornerShape(12.dp)) {
                                Text(message, color = Color(0xFFB54708), modifier = Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Text(
                            "Secure administrator access · Member accounts cannot open this workspace.",
                            color = Color(0xFF98A2B3),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                TextButton(onClick = onExit, modifier = Modifier.padding(top = 10.dp)) { Text("Close Admin app", color = Color(0xFF667085)) }
            }
        }
    } else if (editorModule != null) {
        val module = editorModule!!
        Column(Modifier.fillMaxSize().background(Color(0xFFF4F6FB))) {
            Surface(color = Color.White, shadowElevation = 2.dp) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { editorModule = null; editingRecord = null }) { Text("‹  Back", color = Color(0xFF294DAA), fontWeight = FontWeight.SemiBold) }
                    Column(Modifier.weight(1f)) {
                        Text(if (editingRecord == null) "Create " + module.title else "Edit " + module.title, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                        Text("Workspace form", color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, Color(0xFFE7EBF3))
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                        if (module.key != "churches") {
                            Text(
                                "Church · " + (churches.firstOrNull { it.optString("id") == selectedChurch }?.optString("name") ?: selectedChurch),
                                color = Color(0xFF667085),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (module.key == "attendance" && editingRecord == null && attendanceEvents.isNotEmpty()) {
                            Text("Link this session to an existing event", fontWeight = FontWeight.SemiBold, color = Color(0xFF344054))
                            ZionAdminChoiceField(
                                label = "Select event",
                                value = selectedAttendanceEventId,
                                options = listOf("" to "Custom service / session") + attendanceEvents.map { event ->
                                    event.optString("id") to (event.optString("title") + " · " + event.optString("start_at").take(10))
                                },
                                onValueChange = { eventId ->
                                    selectedAttendanceEventId = eventId
                                    val event = attendanceEvents.firstOrNull { it.optString("id") == eventId }
                                    if (event != null) {
                                        val date = event.optString("start_at").take(10)
                                        formValues = formValues +
                                            ("title" to event.optString("title")) +
                                            ("session_date" to date) +
                                            ("service_name" to "Event")
                                    }
                                }
                            )
                            Text("Choosing an event fills its title and date. The app checks for an existing session before creating another one.",
                                color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                        }
                        module.fields.forEach { field ->
                            when {
                                module.key == "finance" && field.key == "entry_type" -> ZionAdminChoiceField(
                                    label = "Transaction type",
                                    value = formValues[field.key].orEmpty().ifBlank { "INCOME" },
                                    options = listOf("INCOME" to "Income received", "EXPENSE" to "Expense paid"),
                                    onValueChange = { nextType ->
                                        val selectedEvent = financeEvents.firstOrNull { it.optString("id") == formValues["event_id"] }
                                        val nextEventId = if (nextType == "EXPENSE" && selectedEvent != null &&
                                            !selectedEvent.optBoolean("event_ended", false)) "" else formValues["event_id"].orEmpty()
                                        formValues = formValues + (field.key to nextType) + ("event_id" to nextEventId)
                                    }
                                )
                                module.key == "finance" && field.key == "category" -> {
                                    val categories = if (formValues["entry_type"] == "EXPENSE")
                                        listOf("UTILITIES", "MAINTENANCE", "OUTREACH", "EVENT_EXPENSE", "STAFF", "TRANSPORT", "OTHER")
                                    else listOf("TITHES", "OFFERING", "DONATION", "EVENT_INCOME", "MISSIONS", "OTHER")
                                    val categoryOptions = (categories + formValues[field.key].orEmpty()).filter { it.isNotBlank() }.distinct()
                                    ZionAdminChoiceField(
                                        label = "Category",
                                        value = formValues[field.key].orEmpty().ifBlank { categories.first() },
                                        options = categoryOptions.map { it to it.replace("_", " ").lowercase().replaceFirstChar { c -> c.uppercase() } },
                                        onValueChange = { formValues = formValues + (field.key to it) }
                                    )
                                }
                                module.key == "finance" && field.key == "event_id" -> {
                                    val eligibleEvents = if (formValues["entry_type"] == "EXPENSE") {
                                        financeEvents.filter { it.optBoolean("event_ended", false) }
                                    } else financeEvents
                                    ZionAdminChoiceField(
                                        label = "Link to event (optional)",
                                        value = formValues[field.key].orEmpty(),
                                        options = listOf("" to "General / not linked to an event") + eligibleEvents.map { event ->
                                            event.optString("id") to (event.optString("title") + " · " + event.optString("start_at").take(10))
                                        },
                                        onValueChange = { formValues = formValues + (field.key to it) }
                                    )
                                    if (formValues["entry_type"] == "EXPENSE" && eligibleEvents.isEmpty()) {
                                        Text("Event expenses can be linked only after an event has ended. You can still record a general expense.",
                                            color = Color(0xFFB7791F), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                module.key == "prayer_requests" && field.key == "category" -> ZionAdminChoiceField(
                                    label = "Prayer category",
                                    value = formValues[field.key].orEmpty().ifBlank { "OTHER" },
                                    options = listOf("SPIRITUAL" to "Spiritual growth", "FAMILY" to "Family", "HEALTH" to "Health", "FINANCIAL" to "Financial needs", "OTHER" to "Other"),
                                    onValueChange = { formValues = formValues + (field.key to it) }
                                )
                                module.key == "prayer_requests" && field.key == "urgency" -> ZionAdminChoiceField(
                                    label = "Priority",
                                    value = formValues[field.key].orEmpty().ifBlank { "NORMAL" },
                                    options = listOf("NORMAL" to "Normal", "HIGH" to "High", "URGENT" to "Urgent"),
                                    onValueChange = { formValues = formValues + (field.key to it) }
                                )
                                module.key == "prayer_requests" && field.key == "preferred_contact" -> ZionAdminChoiceField(
                                    label = "Preferred contact",
                                    value = formValues[field.key].orEmpty().ifBlank { "NONE" },
                                    options = listOf("NONE" to "No contact requested", "PHONE" to "Phone", "EMAIL" to "Email"),
                                    onValueChange = { formValues = formValues + (field.key to it) }
                                )
                                module.key == "prayer_requests" && field.key == "status" -> ZionAdminChoiceField(
                                    label = "Request status",
                                    value = formValues[field.key].orEmpty().ifBlank { "PENDING" },
                                    options = listOf("PENDING" to "Pending", "APPROVED" to "Reviewed / approved", "ARCHIVED" to "Archived"),
                                    onValueChange = { formValues = formValues + (field.key to it) }
                                )
                                (module.key == "prayer_requests" && field.key == "is_private") ||
                                    (module.key == "churches" && field.key == "is_active") -> {
                                    val checked = formValues[field.key] != "0" && formValues[field.key] != "false"
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = checked, onCheckedChange = {
                                            formValues = formValues + (field.key to if (it) "1" else "0")
                                        })
                                        Column(Modifier.weight(1f)) {
                                            Text(if (field.key == "is_private") "Keep this prayer request private" else "Church is active",
                                                fontWeight = FontWeight.Medium, color = Color(0xFF344054))
                                            Text(if (field.key == "is_private") "Only authorised church administrators can view it." else "Inactive churches are hidden from member selection.",
                                                style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                                        }
                                    }
                                }
                                module.key == "members" && field.key == "status" -> ZionAdminChoiceField(
                                    label = "Membership status",
                                    value = formValues[field.key].orEmpty().ifBlank { "ACTIVE" },
                                    options = listOf("ACTIVE" to "Active", "INACTIVE" to "Inactive"),
                                    onValueChange = { formValues = formValues + (field.key to it) }
                                )
                                else -> OutlinedTextField(
                                    value = formValues[field.key].orEmpty(),
                                    onValueChange = { formValues = formValues + (field.key to it) },
                                    label = { Text(field.label + if (field.required) " *" else "") },
                                    placeholder = { if (field.hint.isNotBlank()) Text(field.hint) },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = if (field.multiline) 3 else 1,
                                    maxLines = if (field.multiline) 7 else 1,
                                    shape = RoundedCornerShape(13.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = Color(0xFF3155B7),
                                        unfocusedBorderColor = Color(0xFFD8DFEA)
                                    )
                                )
                            }
                        }
                        if (module.key == "finance") {
                            Text("Enter the amount in rupees. The app converts it to paise before saving. Event-linked expenses are accepted only after the event ends.",
                                color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                        }
                        if (module.key in listOf("events", "songs", "quotes", "verses", "quizzes", "groups", "media")) {
                            Text("Audience: CHURCH · This record will be associated with the selected church.",
                                color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                        }
                        if (message.isNotBlank()) {
                            Surface(color = Color(0xFFFFF3F0), shape = RoundedCornerShape(12.dp)) {
                                Text(message, color = Color(0xFFB54708), modifier = Modifier.fillMaxWidth().padding(12.dp))
                            }
                        }
                    }
                }
            }
            Surface(color = Color.White, shadowElevation = 8.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { editorModule = null; editingRecord = null },
                        modifier = Modifier.weight(1f).height(50.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Cancel") }
                    Button(
                        onClick = { saveEditor() },
                        enabled = !submitting,
                        modifier = Modifier.weight(1f).height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF294DAA))
                    ) { Text(if (submitting) "Saving…" else "Save changes") }
                }
            }
        }
    } else {
        Column(Modifier.fillMaxSize().background(Color(0xFFF4F6FB))) {
            Surface(color = Color.White, shadowElevation = 2.dp) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 18.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(42.dp).clip(RoundedCornerShape(13.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF172B63), Color(0xFF3155B7)))),
                        contentAlignment = Alignment.Center
                    ) { Text("Z", color = Color.White, fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleLarge) }
                    Column(Modifier.weight(1f).padding(start = 11.dp)) {
                        Text("ZION", color = Color(0xFF182B5B), fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
                        Text("ADMIN WORKSPACE", color = Color(0xFF98A2B3), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                    }
                    Surface(shape = RoundedCornerShape(50), color = Color(0xFFEAF0FF)) {
                        Text(userName.trim().take(1).uppercase().ifBlank { "A" }, color = Color(0xFF294DAA), fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                    }
                    TextButton(onClick = { signOut() }) { Text("Sign out", color = Color(0xFF667085)) }
                }
            }

            if (selectedModule == null) {
                val managementModules = visibleModules.filter { it.key in setOf("churches", "members", "attendance", "finance", "prayer_requests", "approvals", "admins", "donations") }
                val ministryModules = visibleModules.filterNot { it.key in setOf("churches", "members", "attendance", "finance", "prayer_requests", "approvals", "admins", "donations") }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 30.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF172B63), Color(0xFF3155B7), Color(0xFF287C89))))
                                .padding(22.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Surface(color = Color.White.copy(alpha = 0.14f), shape = RoundedCornerShape(30.dp)) {
                                    Text(role.replace("_", " "), color = Color.White, style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                                }
                                Text("Welcome back, " + userName.substringBefore(" ").ifBlank { "Admin" },
                                    color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                Text("Your church operations, people and ministry tools in one place.",
                                    color = Color(0xFFDCE6FF), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (role == "MAIN_ADMIN" && dashboard != null) {
                        val stats = dashboard!!.optJSONObject("stats") ?: JSONObject()
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Platform overview", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230), modifier = Modifier.weight(1f))
                                    Text("LIVE", color = Color(0xFF16856E), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    ZionAdminStat("Churches", stats.optString("totalChurches", "0"), Modifier.weight(1f))
                                    ZionAdminStat("Members", stats.optString("totalMembers", "0"), Modifier.weight(1f))
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    ZionAdminStat("Pending approvals", stats.optString("pendingAccessRequests", "0"), Modifier.weight(1f))
                                    ZionAdminStat("Notifications", stats.optString("pendingNotifications", "0"), Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    if (role == "MAIN_ADMIN") {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                border = BorderStroke(1.dp, Color(0xFFE1E8F0))
                            ) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Bible & Study Library", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                                    Text("Install the default Telugu Bible and add shared study PDFs. Only Main Admin can change this library.",
                                        style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                                    Button(onClick = { showStudyLibrary = true; loadStudyResources() }, modifier = Modifier.fillMaxWidth()) {
                                        Text("Manage Bible & Study Library")
                                    }
                                }
                            }
                        }
                    }
                    if (managementModules.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("Administration", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                                Text("People, church operations and platform controls", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                            }
                        }
                        items(managementModules.chunked(2)) { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { module ->
                                    Box(Modifier.weight(1f)) {
                                        ZionAdminModuleTile(module) { openModule(module) }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (ministryModules.isNotEmpty()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("Content & ministry", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                                Text("Events, worship, media and communication", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                            }
                        }
                        items(ministryModules.chunked(2)) { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { module ->
                                    Box(Modifier.weight(1f)) {
                                        ZionAdminModuleTile(module) { openModule(module) }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (visibleModules.isEmpty()) {
                        item {
                            Surface(shape = RoundedCornerShape(18.dp), color = Color.White, border = BorderStroke(1.dp, Color(0xFFE7EBF3))) {
                                Text("No Admin modules are assigned to this account. Ask the Main Admin to grant access.",
                                    Modifier.fillMaxWidth().padding(18.dp), color = Color(0xFF667085))
                            }
                        }
                    }
                    if (message.isNotBlank()) {
                        item {
                            Surface(color = Color(0xFFEAF0FF), shape = RoundedCornerShape(14.dp)) {
                                Text(message, Modifier.fillMaxWidth().padding(13.dp), color = Color(0xFF294DAA), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            } else {
                val module = selectedModule!!
                Column(Modifier.fillMaxSize()) {
                    Surface(color = Color.White) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { selectedModule = null; records = emptyList() }) { Text("‹", style = MaterialTheme.typography.headlineMedium, color = Color(0xFF294DAA)) }
                                Column(Modifier.weight(1f)) {
                                    Text(module.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                                    Text(module.description, style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), maxLines = 2)
                                }
                                TextButton(onClick = { loadModule(module, selectedChurch) }) { Text("Refresh", color = Color(0xFF294DAA)) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (module.key == "notifications" && canCreate) {
                                    Button(
                                        onClick = {
                                            notificationTitle = ""
                                            notificationBody = ""
                                            notificationAudience = if (role == "MAIN_ADMIN") {
                                                if (selectedChurch == "*") "ALL" else "CHURCH"
                                            } else "CHURCH"
                                            notificationDestination = "home"
                                            notificationMessage = ""
                                            showNotificationDialog = true
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(13.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF294DAA))
                                    ) { Text("+ New notification") }
                                }
                                if (module.key == "admins" && role == "MAIN_ADMIN") {
                                    Button(
                                        onClick = {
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
                                        },
                                        enabled = !assignmentBusy,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(13.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF294DAA))
                                    ) { Text(if (assignmentBusy) "Loading…" else "+ Assign member") }
                                }
                                val canAddRecord = module.createAllowed && canCreate && (selectedChurch != "*" || module.key == "churches")
                                if (canAddRecord) {
                                    Button(
                                        onClick = { openEditor(module, null) },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(13.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF294DAA))
                                    ) { Text("+ Add new") }
                                }
                            }
                        }
                    }
                    if (role == "MAIN_ADMIN" || churches.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("CHURCH", color = Color(0xFF98A2B3), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                            Box {
                                OutlinedButton(
                                    onClick = { expandedChurchPicker = true },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF344054))
                                ) {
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
                        }
                    } else {
                        Text(
                            "CHURCH  ·  " + (churches.firstOrNull { it.optString("id") == selectedChurch }?.optString("name") ?: "Assigned church"),
                            Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            color = Color(0xFF667085), style = MaterialTheme.typography.labelMedium
                        )
                    }

                    if (module.key in listOf("churches", "members", "finance", "prayer_requests", "notifications")) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = RoundedCornerShape(13.dp),
                                label = { Text(when (module.key) {
                                    "members" -> "Search name, member ID, phone or email"
                                    "churches" -> "Search church name, code or city"
                                    "finance" -> "Search category, event or description"
                                    "prayer_requests" -> "Search person or prayer request"
                                    else -> "Search notifications"
                                }) },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color(0xFF3155B7),
                                    unfocusedBorderColor = Color(0xFFD8DFEA)
                                )
                            )
                            if (module.key == "members" || module.key == "churches") {
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                                    listOf("ALL" to "All", "ACTIVE" to "Active", "INACTIVE" to "Inactive").forEach { (value, label) ->
                                        FilterChip(
                                            selected = memberStatusFilter == value,
                                            onClick = { memberStatusFilter = value },
                                            label = { Text(label) }
                                        )
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Text("${visibleRecords.size} records", color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (module.key == "finance") {
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                                    listOf("ALL" to "All entries", "INCOME" to "Income", "EXPENSE" to "Expenses").forEach { (value, label) ->
                                        FilterChip(
                                            selected = financeTypeFilter == value,
                                            onClick = { financeTypeFilter = value },
                                            label = { Text(label) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (module.key == "finance" && financeTotals != null) {
                        Surface(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(18.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, Color(0xFFE7EBF3))
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Financial overview", fontWeight = FontWeight.Bold, color = Color(0xFF182230), modifier = Modifier.weight(1f))
                                    Text(financeTotals!!.optInt("entry_count").toString() + " entries",
                                        color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Received", color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                                        Text("₹" + String.format(java.util.Locale.ROOT, "%.2f", financeTotals!!.optLong("income_minor") / 100.0),
                                            fontWeight = FontWeight.Bold, color = Color(0xFF16856E), style = MaterialTheme.typography.titleMedium)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text("Spent", color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                                        Text("₹" + String.format(java.util.Locale.ROOT, "%.2f", financeTotals!!.optLong("expense_minor") / 100.0),
                                            fontWeight = FontWeight.Bold, color = Color(0xFFB54708), style = MaterialTheme.typography.titleMedium)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text("Balance", color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                                        Text("₹" + String.format(java.util.Locale.ROOT, "%.2f", financeTotals!!.optLong("balance_minor") / 100.0),
                                            fontWeight = FontWeight.Bold, color = Color(0xFF294DAA), style = MaterialTheme.typography.titleMedium)
                                    }
                                }
                                Text("General / unlinked transactions: " + financeTotals!!.optInt("general_count"),
                                    color = Color(0xFF98A2B3), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (loading) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color(0xFF3155B7))
                        }
                    } else if (visibleRecords.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            Surface(
                                Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(22.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, Color(0xFFE7EBF3))
                            ) {
                                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    Text("✦", color = Color(0xFF3155B7), style = MaterialTheme.typography.displaySmall)
                                    Text(if (message.isNotBlank()) "Unable to show records" else if (records.isNotEmpty()) "No matching records" else "Nothing here yet",
                                        fontWeight = FontWeight.Bold, color = Color(0xFF182230), style = MaterialTheme.typography.titleLarge)
                                    Text(if (message.isNotBlank()) message else if (records.isNotEmpty()) "Try a different search or filter." else "Records you create or receive will appear in this section.",
                                        color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                    if (module.createAllowed && canCreate && (selectedChurch != "*" || module.key == "churches")) {
                                        Button(onClick = { openEditor(module, null) }, shape = RoundedCornerShape(13.dp)) { Text("Create first record") }
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            items(visibleRecords, key = { it.optString("id") }) { item ->
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                    border = BorderStroke(1.dp, Color(0xFFE7EBF3))
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                        Row(verticalAlignment = Alignment.Top) {
                                            Column(Modifier.weight(1f)) {
                                                Text(zionAdminRecordTitle(item), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, color = Color(0xFF182230))
                                                Text(zionAdminRecordSubtitle(item, module.key), color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                            }
                                            val status = when (module.key) {
                                                "churches" -> if (item.optInt("is_active", 1) == 1) "ACTIVE" else "INACTIVE"
                                                "finance" -> item.optString("entry_type").uppercase().ifBlank { "TRANSACTION" }
                                                "attendance" -> if (item.optInt("marked_count") > 0) "MARKED" else "NOT MARKED"
                                                "groups" -> if (item.optInt("is_active") == 1) "ACTIVE" else "INACTIVE"
                                                else -> item.optString("status").uppercase().ifBlank { module.title.uppercase() }
                                            }
                                            val statusColor = when (status) {
                                                "PUBLISHED", "ACTIVE", "APPROVED", "PRESENT", "MARKED", "INCOME" -> Color(0xFF16856E)
                                                "PENDING", "DRAFT", "REVIEWED", "NOT MARKED" -> Color(0xFFB7791F)
                                                "REJECTED", "INACTIVE", "SUSPENDED", "EXPENSE" -> Color(0xFFB54708)
                                                else -> Color(0xFF475467)
                                            }
                                            Surface(color = statusColor.copy(alpha = 0.10f), shape = RoundedCornerShape(30.dp)) {
                                                Text(status.replace("_", " "), color = statusColor, fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp))
                                            }
                                        }
                                        when (module.key) {
                                            "churches" -> {
                                                val address = listOf("address_line1", "address_line2", "city", "state", "postal_code", "country")
                                                    .map { item.optString(it) }.filter { it.isNotBlank() }.joinToString(", ")
                                                Text("Church code · " + item.optString("code"), color = Color(0xFF3155B7), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                                if (address.isNotBlank()) Text(address, color = Color(0xFF475467), style = MaterialTheme.typography.bodySmall)
                                                val contact = listOf(item.optString("phone"), item.optString("email")).filter { it.isNotBlank() }.joinToString(" · ")
                                                if (contact.isNotBlank()) Text(contact, color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                if (item.optString("website").isNotBlank()) Text(item.optString("website"), color = Color(0xFF3155B7), style = MaterialTheme.typography.bodySmall)
                                            }
                                            "members" -> {
                                                val code = item.optString("member_code").ifBlank { "No member ID" }
                                                Text(code, color = Color(0xFF3155B7), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                                val contact = listOf(item.optString("phone"), item.optString("email")).filter { it.isNotBlank() }.joinToString(" · ")
                                                if (contact.isNotBlank()) Text(contact, color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                val locality = listOf(item.optString("city"), item.optString("address")).filter { it.isNotBlank() }.joinToString(" · ")
                                                if (locality.isNotBlank()) Text(locality, color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                val memberChurch = churches.firstOrNull { it.optString("id") == item.optString("church_id") }?.optString("name").orEmpty()
                                                if (memberChurch.isNotBlank()) Text(memberChurch, color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                                            }
                                            "finance" -> {
                                                val income = item.optString("entry_type").equals("INCOME", true)
                                                val rupees = item.optLong("amount_minor", 0L) / 100.0
                                                Text(
                                                    (if (income) "+ " else "− ") + "₹" + String.format(java.util.Locale.ROOT, "%,.2f", rupees),
                                                    color = if (income) Color(0xFF16856E) else Color(0xFFB54708),
                                                    style = MaterialTheme.typography.headlineSmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(item.optString("category").replace("_", " ") + " · " + item.optString("entry_date"),
                                                    color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                if (item.optString("event_title").isNotBlank()) Text("Event · " + item.optString("event_title"),
                                                    color = Color(0xFF3155B7), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
                                                if (item.optString("description").isNotBlank()) Text(item.optString("description"),
                                                    color = Color(0xFF475467), style = MaterialTheme.typography.bodyMedium)
                                            }
                                            "prayer_requests" -> {
                                                Surface(color = Color(0xFFF7F8FC), shape = RoundedCornerShape(12.dp)) {
                                                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        Text(item.optString("request_text", ""), color = Color(0xFF344054), style = MaterialTheme.typography.bodyMedium)
                                                        Text("For: " + item.optString("display_name", "Shared by Admin"), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                                                        val contact = listOf(item.optString("requester_phone"), item.optString("requester_email"))
                                                            .filter { it.isNotBlank() }.joinToString(" · ")
                                                        if (contact.isNotBlank()) Text("Contact · " + contact, color = Color(0xFF475467), style = MaterialTheme.typography.bodySmall)
                                                        val city = item.optString("requester_city")
                                                        if (city.isNotBlank()) Text("City · " + city, color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                        val metadata = listOf(item.optString("category"), item.optString("urgency"), if (item.optInt("is_private", 1) == 1) "PRIVATE" else "SHARED")
                                                            .filter { it.isNotBlank() }.joinToString(" · ")
                                                        Text(metadata, color = Color(0xFF7B61A8), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall)
                                                        if (item.optString("review_note").isNotBlank()) Text("Admin note · " + item.optString("review_note"), color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                    }
                                                }
                                            }
                                            "notifications" -> {
                                                val destination = item.optString("target_screen").ifBlank { "home" }
                                                val contentTitle = item.optString("target_item_title")
                                                if (contentTitle.isNotBlank()) {
                                                    Surface(color = Color(0xFFEAF0FF), shape = RoundedCornerShape(12.dp)) {
                                                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                            Text("CONTENT NOTIFICATION", color = Color(0xFF3155B7), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                                                            Text(contentTitle, color = Color(0xFF182B5B), fontWeight = FontWeight.SemiBold)
                                                            Text("Opens in · " + destination.replace("_", " ").replaceFirstChar { it.uppercase() },
                                                                color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                        }
                                                    }
                                                } else if (item.optString("message").isNotBlank()) {
                                                    Text(item.optString("message"), color = Color(0xFF475467), style = MaterialTheme.typography.bodySmall)
                                                }
                                                if (item.optString("delivery_error").isNotBlank()) Text("Delivery issue · " + item.optString("delivery_error"), color = Color(0xFFB54708), style = MaterialTheme.typography.bodySmall)
                                                if (item.optInt("sent_count") > 0 || item.optInt("failed_count") > 0) {
                                                    Text("Accepted by Firebase · " + item.optInt("sent_count") + " sent, " + item.optInt("failed_count") + " failed",
                                                        color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                }
                                            }
                                            "approvals" -> if (item.optString("approval_type") == "NOTIFICATION") {
                                                val contentTitle = item.optString("target_item_title")
                                                if (contentTitle.isNotBlank()) {
                                                    Surface(color = Color(0xFFEAF0FF), shape = RoundedCornerShape(12.dp)) {
                                                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                            Text("SMALL ADMIN CONTENT REQUEST", color = Color(0xFF3155B7), fontWeight = FontWeight.Bold,
                                                                style = MaterialTheme.typography.labelSmall)
                                                            Text(contentTitle, color = Color(0xFF182B5B), fontWeight = FontWeight.SemiBold)
                                                            Text("Send to · " + item.optString("church_name", "Assigned church") + " · Opens in " +
                                                                item.optString("target_screen", "home").replace("_", " "),
                                                                color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                        }
                                                    }
                                                }
                                                if (item.optString("message").isNotBlank()) Text(item.optString("message"),
                                                    color = Color(0xFF475467), style = MaterialTheme.typography.bodySmall)
                                            }
                                            "attendance" -> {
                                                val marked = item.optInt("marked_count")
                                                Text(if (marked > 0) "$marked member records saved · reopen to update them" else "No attendance has been marked yet",
                                                    color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                                                if (item.optString("service_name").isNotBlank()) Text(item.optString("service_name"), color = Color(0xFF3155B7), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            if (module.key == "approvals" && item.optString("status") == "PENDING") {
                                                OutlinedButton(
                                                    onClick = {
                                                        scope.launch {
                                                            submitting = true
                                                            try {
                                                                val reviewed = withContext(Dispatchers.IO) {
                                                                    ZionAdminApi.reviewApproval(token, item.optString("approval_type"), item.optString("id"), true)
                                                                }
                                                                message = if (item.optString("approval_type") == "NOTIFICATION") {
                                                                    val delivery = reviewed.optJSONObject("delivery") ?: JSONObject()
                                                                    val status = reviewed.optString("status")
                                                                    if (status == "NO_SUBSCRIBERS") "Notification approved, but no registered devices were found."
                                                                    else "Notification approved · Firebase accepted " + delivery.optInt("sent") + " devices; failed: " + delivery.optInt("failed") + "."
                                                                } else "Request approved."
                                                                loadModule(module, selectedChurch)
                                                            } catch (error: Exception) { message = error.message ?: "Could not approve request." }
                                                            finally { submitting = false }
                                                        }
                                                    },
                                                    enabled = !submitting,
                                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(11.dp)
                                                ) { Text("Approve") }
                                                OutlinedButton(
                                                    onClick = {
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
                                                    },
                                                    enabled = !submitting,
                                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(11.dp)
                                                ) { Text("Reject") }
                                            }
                                            if (module.key == "attendance" && (canView || canCreate || canEdit)) {
                                                OutlinedButton(
                                                    onClick = {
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
                                                    },
                                                    enabled = !submitting,
                                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(11.dp)
                                                ) { Text(if (item.optInt("marked_count") > 0) "Edit saved attendance" else "Open attendance") }
                                            }
                                            if (module.key == "admins") {
                                                OutlinedButton(
                                                    onClick = {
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
                                                    },
                                                    enabled = !submitting,
                                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(11.dp)
                                                ) { Text("Permissions") }
                                                val currentlyActive = item.optInt("is_active") == 1
                                                OutlinedButton(
                                                    onClick = {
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
                                                    },
                                                    enabled = !submitting,
                                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(11.dp)
                                                ) { Text(if (currentlyActive) "Deactivate" else "Activate") }
                                            }
                                            if (canEdit && module.key != "attendance" && module.key != "notifications" && module.key != "approvals" && module.key != "admins") {
                                                OutlinedButton(
                                                    onClick = { openEditor(module, item) },
                                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(11.dp)
                                                ) { Text("Edit") }
                                            }
                                            val canNotifyThisContent = role == "MAIN_ADMIN" ||
                                                (selectedChurch != "*" &&
                                                    permissions.any { it.optString("church_id") == selectedChurch && it.optString("module_key") == module.key && it.optInt("can_view") == 1 } &&
                                                    permissions.any { it.optString("church_id") == selectedChurch && it.optString("module_key") == "notifications" && it.optInt("can_create") == 1 })
                                            val contentIsPublished = if (module.key == "groups") item.optInt("is_active") == 1
                                                else item.optString("status").uppercase() in listOf("PUBLISHED", "ACTIVE")
                                            if (module.key in listOf("events", "songs", "quotes", "verses", "quizzes", "groups", "media") &&
                                                contentIsPublished && canNotifyThisContent) {
                                                OutlinedButton(
                                                    onClick = {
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
                                                    },
                                                    enabled = !submitting,
                                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(11.dp)
                                                ) { Text("Notify users") }
                                            }
                                            if (module.key == "notifications" && role == "MAIN_ADMIN" && item.optString("status") == "PENDING") {
                                                OutlinedButton(
                                                    onClick = {
                                                        scope.launch {
                                                            submitting = true
                                                            try {
                                                                val reviewed = withContext(Dispatchers.IO) { ZionAdminApi.reviewNotification(token, item.optString("id"), true) }
                                                                val delivery = reviewed.optJSONObject("delivery") ?: JSONObject()
                                                                val deliveryStatus = reviewed.optString("status")
                                                                message = if (deliveryStatus == "NO_SUBSCRIBERS") {
                                                                    "Approved, but there are no registered devices for this church yet."
                                                                } else {
                                                                    "Approved · Firebase accepted " + delivery.optInt("sent") + " devices; failed: " + delivery.optInt("failed") +
                                                                        ". The notification opens " + item.optString("target_screen", "home") + "."
                                                                }
                                                                loadModule(module, selectedChurch)
                                                            } catch (error: Exception) { message = error.message ?: "Could not approve notification." }
                                                            finally { submitting = false }
                                                        }
                                                    },
                                                    enabled = !submitting,
                                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(11.dp)
                                                ) { Text("Approve") }
                                                OutlinedButton(
                                                    onClick = {
                                                        scope.launch {
                                                            submitting = true
                                                            try {
                                                                withContext(Dispatchers.IO) { ZionAdminApi.reviewNotification(token, item.optString("id"), false) }
                                                                message = "Notification request rejected."
                                                                loadModule(module, selectedChurch)
                                                            } catch (error: Exception) { message = error.message ?: "Could not reject notification." }
                                                            finally { submitting = false }
                                                        }
                                                    },
                                                    enabled = !submitting,
                                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(11.dp)
                                                ) { Text("Reject") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (message.isNotBlank()) {
                        Surface(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            color = Color(0xFFEAF0FF),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(message, color = Color(0xFF294DAA), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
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
            canSave = canManageAttendance,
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
    if (showStudyLibrary && role == "MAIN_ADMIN") {
        AlertDialog(
            onDismissRequest = { if (!studyLibraryBusy) showStudyLibrary = false },
            title = { Text("Bible & Study Library", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Main Admin only. Members can ask questions in Bible Study Chat, but they cannot add, upload or modify library content.",
                        style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                    Button(
                        onClick = {
                            if (!studyLibraryBusy) {
                                studyLibraryBusy = true
                                studyLibraryMessage = "Starting Telugu Bible import…"
                                scope.launch {
                                    try {
                                        val published = withContext(Dispatchers.IO) {
                                            ZionAdminApi.installDefaultTeluguIrv(token) { progress ->
                                                scope.launch { studyLibraryMessage = progress }
                                            }
                                        }
                                        studyLibraryMessage = "Default Telugu IRV installed: " + published.optInt("books") +
                                            " books · " + published.optInt("verses") + " verses."
                                    } catch (error: Exception) {
                                        studyLibraryMessage = error.message ?: "Telugu Bible import failed."
                                    } finally {
                                        studyLibraryBusy = false
                                        loadStudyResources()
                                    }
                                }
                            }
                        },
                        enabled = !studyLibraryBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (studyLibraryBusy) "Import running…" else "Install default Telugu IRV Bible") }
                    Text("Indian Revised Version Telugu 2019 · CC BY-SA 4.0 · Full Bible. The source copyright and licence attribution are stored with the translation.",
                        color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = {
                            if (!studyLibraryBusy) {
                                studyLibraryBusy = true
                                studyLibraryMessage = "Starting Telugu Old Version 1929 import…"
                                scope.launch {
                                    try {
                                        val published = withContext(Dispatchers.IO) {
                                            ZionAdminApi.installTeluguOldVersion1929(token) { progress ->
                                                scope.launch { studyLibraryMessage = progress }
                                            }
                                        }
                                        studyLibraryMessage = "Telugu Old Version 1929 installed: " + published.optInt("books") +
                                            " books · " + published.optInt("verses") + " verses."
                                    } catch (error: Exception) {
                                        studyLibraryMessage = error.message ?: "Telugu Old Version import failed."
                                    } finally {
                                        studyLibraryBusy = false
                                        loadStudyResources()
                                    }
                                }
                            }
                        },
                        enabled = !studyLibraryBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (studyLibraryBusy) "Import running…" else "Install Telugu Old Version (1929)") }
                    Text("Full Telugu Bible · MIT licence (The Free Bible Foundation). This is the Telugu Old Version 1929, not a literal Telugu translation of the English KJV.",
                        color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                    Divider()
                    Text("Add a study PDF", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = studyPdfTitle, onValueChange = { studyPdfTitle = it.take(120) },
                        label = { Text("PDF title") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        enabled = !studyLibraryBusy
                    )
                    OutlinedTextField(
                        value = studyPdfLanguage, onValueChange = { studyPdfLanguage = it.take(30) },
                        label = { Text("Language") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        enabled = !studyLibraryBusy
                    )
                    OutlinedButton(
                        onClick = { studyPdfPicker.launch(arrayOf("application/pdf")) },
                        enabled = !studyLibraryBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Choose and upload PDF (up to 4 MiB)") }
                    Text("Free indexing accepts PDFs with selectable text. Scanned-image PDFs are not OCR-processed.",
                        color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Shared library", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { loadStudyResources() }, enabled = !studyLibraryBusy) { Text("Refresh") }
                    }
                    if (studyLibraryLoading) Text("Loading resources…", color = Color(0xFF667085))
                    if (studyResources.isEmpty() && !studyLibraryLoading) Text("No study PDFs have been added yet.", color = Color(0xFF667085))
                    studyResources.forEach { resource ->
                        Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFFF4F6FB)) {
                            Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(resource.optString("title", resource.optString("filename", "Study PDF")),
                                    fontWeight = FontWeight.SemiBold, color = Color(0xFF182230))
                                Text(resource.optString("language", "Unknown") + " · " +
                                    String.format(java.util.Locale.ROOT, "%.2f MiB", resource.optLong("byte_size", 0L).toDouble() / (1024.0 * 1024.0)),
                                    color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (studyLibraryMessage.isNotBlank()) Text(studyLibraryMessage, color = Color(0xFF294DAA), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showStudyLibrary = false }, enabled = !studyLibraryBusy) { Text("Close") }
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
    canSave: Boolean,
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
                Text(if (statuses.values.any { it.isNotBlank() }) "Review / edit attendance" else "Mark attendance", fontWeight = FontWeight.Bold)
                Text(session.optString("title") + " · " + session.optString("session_date"),
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (canSave) "Previous marks are already loaded. Change any person's status and save; reopening this same event later will show the latest saved attendance."
                    else "You have read-only access to this attendance session. Ask the Main Admin for attendance edit permission.",
                    color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall
                )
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
        confirmButton = {
            if (canSave) Button(
                onClick = onSave,
                enabled = members.isNotEmpty() && statuses.values.any { it.isNotBlank() }
            ) { Text("Save attendance changes") }
            else TextButton(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = { if (canSave) TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ZionAdminChoiceField(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    onValueChange: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == value }?.second
        ?: value.ifBlank { "Choose " + label.lowercase() }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = Color(0xFF344054), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF344054)),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 13.dp)
            ) {
                Text(selectedLabel, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
                Text("⌄", color = Color(0xFF667085))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (optionValue, optionLabel) ->
                    DropdownMenuItem(
                        text = { Text(optionLabel) },
                        onClick = { onValueChange(optionValue); expanded = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun ZionAdminStat(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, Color(0xFFE7EBF3))
    ) {
        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Color(0xFF182B5B))
            Text(label, color = Color(0xFF667085), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun ZionAdminModuleTile(module: ZionAdminModule, onClick: () -> Unit) {
    val accent = when (module.key) {
        "churches", "admins", "approvals" -> Color(0xFF3155B7)
        "members", "attendance", "groups" -> Color(0xFF16856E)
        "finance", "donations" -> Color(0xFFB7791F)
        "prayer_requests", "verses" -> Color(0xFF7B61A8)
        "notifications", "media" -> Color(0xFF287C89)
        else -> Color(0xFF536B92)
    }
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, Color(0xFFE7EBF3))
    ) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = accent.copy(alpha = 0.10f), shape = RoundedCornerShape(12.dp)) {
                    Text(
                        module.title.take(2).uppercase(),
                        color = accent,
                        fontWeight = FontWeight.ExtraBold,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                Text("›", color = Color(0xFF98A2B3), style = MaterialTheme.typography.titleLarge)
            }
            Text(
                module.title,
                color = Color(0xFF182230),
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                module.description,
                color = Color(0xFF667085),
                style = MaterialTheme.typography.bodySmall,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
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
