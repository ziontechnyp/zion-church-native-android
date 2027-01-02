package com.ziontechnyp.churchplatform

import android.content.Context
import android.content.Intent
import android.provider.OpenableColumns
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val MEMBER_PREFS = "zion_member_account_secure"
private const val MEMBER_LEGACY_PREFS = "zion_member_account"
private const val MEMBER_TOKEN = "member_session_token"
private const val API_BASE = "https://church-management-platform-api.zion-church-admin.workers.dev"

data class ZionBibleTranslation(val id:String,val name:String,val language:String,val offline:Boolean)
data class ZionBibleBook(val id:String,val name:String,val chapters:Int)
data class ZionBibleVerse(val id:String,val bookId:String,val chapter:Int,val number:Int,val text:String)

internal object ZionMemberApi {
    private fun securePreferences(c:Context)=ZionSecurePreferences.get(c,MEMBER_PREFS)
    fun token(c:Context):String {
        return try {
            val secure=securePreferences(c)
            val current=secure.getString(MEMBER_TOKEN,"").orEmpty()
            if(current.isNotBlank()) return current
            val legacyPrefs=c.getSharedPreferences(MEMBER_LEGACY_PREFS,0)
            val legacy=legacyPrefs.getString(MEMBER_TOKEN,"").orEmpty()
            if(legacy.isNotBlank()) secure.edit().putString(MEMBER_TOKEN,legacy).apply()
            legacyPrefs.edit().remove(MEMBER_TOKEN).apply()
            legacy
        } catch (_:Exception) {
            c.getSharedPreferences(MEMBER_LEGACY_PREFS,0).edit().clear().apply()
            ""
        }
    }
    fun save(c:Context,t:String){
        securePreferences(c).edit().putString(MEMBER_TOKEN,t).apply()
        c.getSharedPreferences(MEMBER_LEGACY_PREFS,0).edit().clear().apply()
    }
    fun clear(c:Context){
        runCatching{securePreferences(c).edit().remove(MEMBER_TOKEN).apply()}
        c.getSharedPreferences(MEMBER_LEGACY_PREFS,0).edit().clear().apply()
    }
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    fun call(path:String,method:String="GET",body:JSONObject?=null,token:String=""):JSONObject {
        val c=(URL(API_BASE+path).openConnection() as HttpURLConnection).apply {
            requestMethod=method;connectTimeout=20000;readTimeout=30000
            setRequestProperty("Accept","application/json")
            if(token.isNotBlank())setRequestProperty("Authorization","Bearer "+token)
            if(body!=null){doOutput=true;setRequestProperty("Content-Type","application/json; charset=utf-8")}
        }
        try {
            if(body!=null)c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
            val status=c.responseCode;val stream=if(status in 200..299)c.inputStream else c.errorStream
            val raw=stream?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}.orEmpty()
            val json=if(raw.isBlank())JSONObject() else JSONObject(raw)
            if(status !in 200..299)throw IOException(json.optString("error","HTTP "+status))
            return json
        }finally{c.disconnect()}
    }
    fun login(email:String,password:String)=call("/api/app/login","POST",JSONObject().put("email",email).put("password",password))
    fun register(church:String,name:String,email:String,phone:String,password:String):JSONObject {
        val body=JSONObject().put("name",name).put("email",email).put("phone",phone).put("password",password)
        if(church.isNotBlank()) body.put("church_id",church)
        return call("/api/app/register","POST",body)
    }
    fun profile(token:String)=call("/api/app/me",token=token).optJSONObject("user")
    fun update(token:String,name:String,phone:String)=call("/api/app/me","PATCH",JSONObject().put("name",name).put("phone",phone),token)
    fun logout(token:String){call("/api/app/logout","POST",JSONObject(),token)}
    fun translations():List<ZionBibleTranslation>{
        val a=call("/api/public/bible/translations").optJSONArray("translations")?:JSONArray()
        return buildList{for(i in 0 until a.length()){val x=a.optJSONObject(i)?:continue;add(ZionBibleTranslation(x.optString("id"),x.optString("name"),x.optString("language"),x.optInt("offline_download_allowed")==1))}}
    }
    fun books(id:String):List<ZionBibleBook>{
        val a=call("/api/public/bible/books?translation_id="+enc(id)).optJSONArray("books")?:JSONArray()
        return buildList{for(i in 0 until a.length()){val x=a.optJSONObject(i)?:continue;add(ZionBibleBook(x.optString("id"),x.optString("name"),x.optInt("chapter_count",1)))}}
    }
    fun verses(a:JSONArray,fallback:String=""):List<ZionBibleVerse>{
        return buildList{for(i in 0 until a.length()){val x=a.optJSONObject(i)?:continue;add(ZionBibleVerse(x.optString("id"),x.optString("book_id",fallback),x.optInt("chapter_number"),x.optInt("verse_number"),x.optString("verse_text")))}}
    }
    fun chapter(t:String,b:String,c:Int)=verses(call("/api/public/bible/chapter?translation_id="+enc(t)+"&book_id="+enc(b)+"&chapter="+c).optJSONArray("verses")?:JSONArray(),b)
    fun download(t:String,offset:Int)=call("/api/public/bible/download?translation_id="+enc(t)+"&offset="+offset+"&limit=500")

    fun studyChat(question:String,token:String=""):JSONObject =
        call("/api/app/study/chat","POST",JSONObject().put("question",question),token)

    fun studyResources(token:String):JSONObject =
        call("/api/app/study/resources", token=token)

    fun uploadStudyPdf(token:String,filename:String,title:String,language:String,bytes:ByteArray,shareWithAll:Boolean=false):JSONObject {
        val boundary="ZionStudy"+java.util.UUID.randomUUID().toString().replace("-","")
        val connection=(URL(API_BASE+"/api/app/study/resources").openConnection() as HttpURLConnection).apply {
            requestMethod="POST";connectTimeout=30000;readTimeout=150000;doOutput=true
            setRequestProperty("Accept","application/json")
            setRequestProperty("Authorization","Bearer "+token)
            setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary)
        }
        val body=ByteArrayOutputStream()
        fun field(name:String,value:String){
            body.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+name+"\"\r\n\r\n"+value+"\r\n").toByteArray(Charsets.UTF_8))
        }
        field("title",title)
        field("language",language)
        field("scope",if(shareWithAll)"SHARED" else "PERSONAL")
        body.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\""+filename.replace("\"","")+"\"\r\nContent-Type: application/pdf\r\n\r\n").toByteArray(Charsets.UTF_8))
        body.write(bytes)
        body.write(("\r\n--"+boundary+"--\r\n").toByteArray(Charsets.UTF_8))
        try{
            connection.outputStream.use{it.write(body.toByteArray())}
            val status=connection.responseCode
            val stream=if(status in 200..299)connection.inputStream else connection.errorStream
            val raw=stream?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}.orEmpty()
            val json=if(raw.isBlank())JSONObject() else JSONObject(raw)
            if(status !in 200..299)throw IOException(json.optString("error","PDF upload failed (HTTP "+status+")"))
            return json
        }finally{connection.disconnect()}
    }
    fun donation(church:String)=call(
        if(church.isBlank()) "/api/public/donation-settings?audience=OTHERS"
        else "/api/public/donation-settings?audience=CHURCH&church_id="+enc(church)
    )
}

internal class ZionBibleStore(c:Context):SQLiteOpenHelper(c,"zion_bible_offline.db",null,1){
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE verses(id TEXT PRIMARY KEY,translation_id TEXT,book_id TEXT,chapter_number INTEGER,verse_number INTEGER,verse_text TEXT)")
        db.execSQL("CREATE INDEX bible_chapter ON verses(translation_id,book_id,chapter_number,verse_number)")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){}
    fun save(t:String,vs:List<ZionBibleVerse>){
        val db=writableDatabase;db.beginTransaction()
        try{val s=db.compileStatement("INSERT OR REPLACE INTO verses VALUES(?,?,?,?,?,?)");vs.forEach{v->s.clearBindings();s.bindString(1,v.id.ifBlank{t+":"+v.bookId+":"+v.chapter+":"+v.number});s.bindString(2,t);s.bindString(3,v.bookId);s.bindLong(4,v.chapter.toLong());s.bindLong(5,v.number.toLong());s.bindString(6,v.text);s.executeInsert()};db.setTransactionSuccessful()}finally{db.endTransaction()}
    }
    fun chapter(t:String,b:String,n:Int):List<ZionBibleVerse>{
        val c=readableDatabase.rawQuery("SELECT id,book_id,chapter_number,verse_number,verse_text FROM verses WHERE translation_id=? AND book_id=? AND chapter_number=? ORDER BY verse_number",arrayOf(t,b,n.toString()))
        return c.use{buildList{while(it.moveToNext())add(ZionBibleVerse(it.getString(0),it.getString(1),it.getInt(2),it.getInt(3),it.getString(4)))}}
    }
}

@Composable internal fun ZionBibleReaderScreen(){
    val ctx=LocalContext.current;val scope=rememberCoroutineScope();val store=remember{ZionBibleStore(ctx)}
    var ts by remember{mutableStateOf(emptyList<ZionBibleTranslation>())};var bs by remember{mutableStateOf(emptyList<ZionBibleBook>())}
    var tid by remember{mutableStateOf("")};var bid by remember{mutableStateOf("")};var chapter by remember{mutableStateOf(1)}
    var verses by remember{mutableStateOf(emptyList<ZionBibleVerse>())};var message by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)};var downloading by remember{mutableStateOf(false)}
    var tMenu by remember{mutableStateOf(false)};var bMenu by remember{mutableStateOf(false)}
    LaunchedEffect(Unit){busy=true;try{ts=withContext(Dispatchers.IO){ZionMemberApi.translations()};tid=ts.firstOrNull()?.id.orEmpty()}catch(e:Exception){message=e.message.orEmpty()}finally{busy=false}}
    LaunchedEffect(tid){if(tid.isNotBlank())try{bs=withContext(Dispatchers.IO){ZionMemberApi.books(tid)};bid=bs.firstOrNull()?.id.orEmpty();chapter=1}catch(e:Exception){message=e.message.orEmpty()}}
    LaunchedEffect(tid,bid,chapter){if(tid.isNotBlank()&&bid.isNotBlank()){busy=true;try{verses=withContext(Dispatchers.IO){runCatching{ZionMemberApi.chapter(tid,bid,chapter)}.onSuccess{store.save(tid,it)}.getOrElse{err->store.chapter(tid,bid,chapter).ifEmpty{throw err}}}}catch(e:Exception){message=e.message.orEmpty()}finally{busy=false}}}
    Column(Modifier.fillMaxSize().padding(18.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
        Text("Bible reader",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
        Text("Download an authorised translation to read all its imported verses offline.",color=Color(0xFF64748B))
        OutlinedButton(onClick={tMenu=true},enabled=ts.isNotEmpty()){Text(ts.firstOrNull{it.id==tid}?.let{it.name+" · "+it.language}?: "Choose translation")}
        DropdownMenu(expanded=tMenu,onDismissRequest={tMenu=false}){ts.forEach{t->DropdownMenuItem(text={Text(t.name+" · "+t.language)},onClick={tMenu=false;tid=t.id})}}
        OutlinedButton(onClick={bMenu=true},enabled=bs.isNotEmpty()){Text(bs.firstOrNull{it.id==bid}?.name?: "Choose book")}
        DropdownMenu(expanded=bMenu,onDismissRequest={bMenu=false}){bs.forEach{b->DropdownMenuItem(text={Text(b.name)},onClick={bMenu=false;bid=b.id;chapter=1})}}
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedButton(onClick={if(chapter>1)chapter--},enabled=chapter>1){Text("Previous")}
            Text("Chapter "+chapter,Modifier.padding(top=12.dp))
            OutlinedButton(onClick={if(chapter<(bs.firstOrNull{it.id==bid}?.chapters?:1))chapter++},enabled=chapter<(bs.firstOrNull{it.id==bid}?.chapters?:1)){Text("Next")}
        }
        val selected=ts.firstOrNull{it.id==tid}
        Button(onClick={
            if(selected?.offline!=true)message="Offline use is not authorised by this translation's licence."
            else scope.launch{downloading=true;var offset=0;var total=0;var more=true;try{while(more){val page=withContext(Dispatchers.IO){ZionMemberApi.download(tid,offset)};val batch=ZionMemberApi.verses(page.optJSONArray("verses")?:JSONArray());withContext(Dispatchers.IO){store.save(tid,batch)};total+=batch.size;offset=page.optInt("next_offset",offset);more=!page.isNull("next_offset");message="Downloaded "+total+" / "+page.optInt("total")+" verses";if(batch.isEmpty())break};message="Offline Bible ready: "+total+" verses downloaded."}catch(e:Exception){message=e.message.orEmpty()}finally{downloading=false}}
        },enabled=selected!=null&&!downloading){Text(if(downloading)"Downloading…" else "Download complete Bible for offline use")}
        if(busy)Text("Loading chapter…")
        if(message.isNotBlank())Text(message,color=Color(0xFF3154A4),style=MaterialTheme.typography.bodySmall)
        LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)){items(verses,key={it.id}){v->Card(colors=CardDefaults.cardColors(containerColor=Color.White)){Text(v.number.toString()+". "+v.text,Modifier.padding(13.dp))}}}
    }
}

@Composable internal fun ZionAccountScreen(churchId:String,churchName:String?){
    val ctx=LocalContext.current;val scope=rememberCoroutineScope();var token by remember{mutableStateOf(ZionMemberApi.token(ctx))}
    var name by remember{mutableStateOf("")};var email by remember{mutableStateOf("")};var phone by remember{mutableStateOf("")};var password by remember{mutableStateOf("")}
    var registering by remember{mutableStateOf(false)};var message by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
    LaunchedEffect(token){if(token.isNotBlank())runCatching{withContext(Dispatchers.IO){ZionMemberApi.profile(token)}}.onSuccess{u->name=u?.optString("name").orEmpty();email=u?.optString("email").orEmpty();phone=u?.optString("phone").orEmpty()}.onFailure{ZionMemberApi.clear(ctx);token="";message="Please sign in again."}}
    Column(Modifier.fillMaxSize().padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Your Zion account",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
        Text("Members and church administrators can sign in here to manage their personal profile. Admin workspace controls remain in the separate Zion Admin app.",color=Color(0xFF64748B))
        Text(
            if(churchId.isBlank()) "Audience: Others — no church membership required."
            else "Selected church: "+(churchName ?: "Your church"),
            color=Color(0xFF64748B), style=MaterialTheme.typography.bodySmall
        )
        if(token.isBlank() && registering) Text(
            "Church selection is optional. Choose Others to create an account without a church.",
            color=Color(0xFF64748B), style=MaterialTheme.typography.bodySmall
        )
        if(token.isBlank()){
            if(registering)OutlinedTextField(name,{name=it},label={Text("Your name")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(email,{email=it},label={Text("Email")},modifier=Modifier.fillMaxWidth())
            if(registering)OutlinedTextField(phone,{phone=it},label={Text("Phone (optional)")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(password,{password=it},label={Text(if(registering)"Password (10 characters minimum)" else "Password")},modifier=Modifier.fillMaxWidth())
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val result = withContext(Dispatchers.IO) {
                                if (registering) ZionMemberApi.register(churchId, name, email, phone, password)
                                else ZionMemberApi.login(email, password)
                            }
                            token = result.optString("token")
                            ZionMemberApi.save(ctx, token)
                            message = "Welcome, " + result.optJSONObject("user")?.optString("name").orEmpty()
                        } catch (error: Exception) {
                            message = error.message.orEmpty()
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && email.contains("@") && password.isNotBlank() && (!registering || (password.length >= 10 && name.length >= 2)),
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (busy) "Please wait…" else if (registering) "Create account" else "Sign in") }
            OutlinedButton(onClick={registering=!registering},modifier=Modifier.fillMaxWidth()){Text(if(registering)"Already registered? Sign in" else "Create a member account")}
        }else{
            OutlinedTextField(name,{name=it},label={Text("Display name")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(email,{},label={Text("Email address")},enabled=false,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(phone,{phone=it},label={Text("Phone")},modifier=Modifier.fillMaxWidth())
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        try {
                            withContext(Dispatchers.IO) { ZionMemberApi.update(token, name, phone) }
                            message = "Profile saved."
                        } catch (error: Exception) {
                            message = error.message.orEmpty()
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && name.length >= 2,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save profile") }
            OutlinedButton(onClick={scope.launch{withContext(Dispatchers.IO){runCatching{ZionMemberApi.logout(token)}};ZionMemberApi.clear(ctx);token="";password=""}},modifier=Modifier.fillMaxWidth()){Text("Sign out")}
        }
        if(message.isNotBlank())Text(message,color=Color(0xFF3154A4))
    }
}

@Composable internal fun ZionDonationScreen(churchId:String,churchName:String?){
    val ctx=LocalContext.current
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var message by remember{mutableStateOf("")}
    var loading by remember{mutableStateOf(true)}
    LaunchedEffect(churchId){loading=true;try{data=withContext(Dispatchers.IO){ZionMemberApi.donation(churchId).takeIf{it.optBoolean("configured")}}}catch(e:Exception){message=e.message.orEmpty()}finally{loading=false}}
    Column(Modifier.fillMaxSize().padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text(
            if(churchId.isBlank()) "Give to Zion" else "Give to your church",
            style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold
        )
        Text(
            if(churchId.isBlank()) "Choose the Zion central payee."
            else "Supporting "+(churchName ?: "your church")+".",
            color=Color(0xFF64748B), style=MaterialTheme.typography.bodySmall
        )
        when{
            loading->Text("Loading UPI details…")
            data==null->Text("UPI donation details are not configured for this audience.")
            else->{
                val d=data!!
                Text(d.optString("payee_name"),style=MaterialTheme.typography.titleLarge)
                Text("UPI ID: "+d.optString("upi_vpa"))
                Text("Zion does not choose or prefill a donation amount. Enter the amount inside your UPI app after checking the recipient.",
                    color=Color(0xFF64748B),style=MaterialTheme.typography.bodySmall)
                Button(onClick={
                    val uri=Uri.Builder().scheme("upi").authority("pay")
                        .appendQueryParameter("pa",d.optString("upi_vpa"))
                        .appendQueryParameter("pn",d.optString("payee_name"))
                        .appendQueryParameter("cu","INR")
                        .appendQueryParameter("tn",d.optString("donation_note","Zion donation"))
                        .build()
                    runCatching{
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW,uri),"Pay with a UPI app"))
                        message="Enter the amount in your UPI app. Verify the payee before approving."
                    }.onFailure{message="No UPI app could open this payment link."}
                },modifier=Modifier.fillMaxWidth()){Text("Open UPI app and enter amount")}
                Text("Returning from the UPI app does not confirm payment settlement. Keep the payment reference for the church to verify.",
                    color=Color(0xFF64748B),style=MaterialTheme.typography.bodySmall)
            }
        }
        if(message.isNotBlank())Text(message,color=Color(0xFF3154A4))
    }
}
class ZionMediaPlayerActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);window.setFlags(WindowManager.LayoutParams.FLAG_SECURE,WindowManager.LayoutParams.FLAG_SECURE);val url=intent.getStringExtra(EXTRA_URL).orEmpty();val title=intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val web=WebView(this).apply{webViewClient=WebViewClient();webChromeClient=WebChromeClient();settings.javaScriptEnabled=true;settings.domStorageEnabled=true;settings.mediaPlaybackRequiresUserGesture=true;settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW}
        setContentView(web);web.loadDataWithBaseURL("https://ziontechnyp.github.io/",html(url,title),"text/html","UTF-8",null)
    }
    private fun html(raw:String,title:String):String{
        val uri=runCatching{Uri.parse(raw)}.getOrNull()?:return "<html><body>Invalid media URL</body></html>"
        if(uri.scheme !in listOf("https","http"))return "<html><body>Unsupported URL</body></html>"
        val host=uri.host.orEmpty().lowercase();val id=when{host=="youtu.be"->uri.lastPathSegment.orEmpty();host.contains("youtube.com")->uri.getQueryParameter("v")?:uri.lastPathSegment.orEmpty();else->""}
        val embed=when {
            id.isNotBlank() -> "https://www.youtube-nocookie.com/embed/"+Uri.encode(id)
            host.contains("vimeo.com") -> "https://player.vimeo.com/video/"+uri.lastPathSegment.orEmpty()
            host.contains("dailymotion.com") -> "https://www.dailymotion.com/embed/video/"+uri.lastPathSegment.orEmpty()
            host.contains("facebook.com")||host.contains("fb.watch") -> "https://www.facebook.com/plugins/video.php?href="+Uri.encode(raw)+"&show_text=false"
            host.contains("soundcloud.com") -> "https://w.soundcloud.com/player/?url="+Uri.encode(raw)+"&auto_play=false"
            host.contains("open.spotify.com") -> {
                val parts=uri.pathSegments
                if(parts.size>=2) "https://open.spotify.com/embed/"+parts[0]+"/"+parts[1] else ""
            }
            host.contains("mixcloud.com") -> "https://www.mixcloud.com/widget/iframe/?feed="+Uri.encode(uri.path)
            host.contains("twitch.tv") -> {
                val channel=uri.pathSegments.firstOrNull()
                if(!channel.isNullOrBlank()) "https://player.twitch.tv/?channel="+Uri.encode(channel)+"&parent=ziontechnyp.github.io" else ""
            }
            host.contains("cloudflarestream.com") -> {
                val streamId=uri.pathSegments.firstOrNull{it!="watch"}
                if(!streamId.isNullOrBlank()) uri.scheme+"://"+host+"/"+streamId+"/iframe" else ""
            }
            host.contains("drive.google.com") -> {
                val driveId=Regex("/file/d/([^/]+)").find(uri.path.orEmpty())?.groupValues?.getOrNull(1)
                if(!driveId.isNullOrBlank()) "https://drive.google.com/file/d/"+driveId+"/preview" else ""
            }
            else -> ""
        }
        val safe=title.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
        val player=if(embed.isNotBlank())"<iframe src=\"$embed\" allow=\"autoplay; encrypted-media; picture-in-picture; fullscreen\" allowfullscreen></iframe>" else when(uri.lastPathSegment.orEmpty().substringAfterLast('.',"").lowercase()){"mp3","m4a","aac","ogg","wav"->"<audio controls src=\"$raw\"></audio>";"mp4","webm","ogv","m4v","m3u8"->"<video controls playsinline src=\"$raw\"></video>";else->"<a href=\"$raw\">Open media provider</a>"}
        return """<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"><style>body{background:#101827;color:white;font:16px system-ui;padding:12px}iframe,video{width:100%;aspect-ratio:16/9;border:0}audio{width:100%}</style></head><body><h3>$safe</h3>$player</body></html>"""
    }
    companion object{const val EXTRA_URL="media_url";const val EXTRA_TITLE="media_title"}
}


private data class ZionStudyCitation(val title:String,val source:String,val resourceType:String)
private data class ZionStudyExcerpt(val source:Int,val text:String)
private data class ZionStudyMessage(
    val fromMember:Boolean,
    val text:String,
    val citations:List<ZionStudyCitation> = emptyList(),
    val excerpts:List<ZionStudyExcerpt> = emptyList()
)

@Composable internal fun ZionBibleChatScreen(){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val sessionToken=remember{ZionMemberApi.token(context)}
    var draft by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var uploading by remember{mutableStateOf(false)}
    var canPublishShared by remember{mutableStateOf(false)}
    var shareWithAll by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var messages by remember{
        mutableStateOf(listOf(ZionStudyMessage(false,
            "Peace be with you. Ask a Bible question, or attach a PDF Bible, study book, commentary or resource. I will search the material available to your account and show the sources used.")))
    }
    LaunchedEffect(sessionToken){
        if(sessionToken.isNotBlank()){
            runCatching{
                withContext(Dispatchers.IO){
                    ZionMemberApi.studyResources(sessionToken).optBoolean("can_publish_shared")
                }
            }.onSuccess{canPublishShared=it}
        }
    }

    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){
            scope.launch{
                uploading=true;status="Reading your PDF…"
                try{
                    val result=withContext(Dispatchers.IO){
                        val name=context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{cursor->
                            if(cursor.moveToFirst())cursor.getString(0) else null
                        }?: "study-resource.pdf"
                        val bytes=context.contentResolver.openInputStream(uri)?.use{it.readBytes()}
                            ?:throw IOException("Could not open this PDF.")
                        if(bytes.size>4*1024*1024)throw IOException("Choose a text-searchable PDF smaller than 4 MiB.")
                        val cleanName=name.substringAfterLast('/').take(120)
                        ZionMemberApi.uploadStudyPdf(sessionToken,cleanName,cleanName.removeSuffix(".pdf").removeSuffix(".PDF"),"Unknown",bytes,shareWithAll)
                    }
                    val resource=result.optJSONObject("resource")
                    status="Added: "+resource?.optString("title", "PDF resource")+". "+(if(shareWithAll)"It is now searchable by all Zion users." else "It is searchable only in your private study chat.")
                    messages=messages+ZionStudyMessage(false,if(shareWithAll)"Your PDF has been added to the shared Zion study library. All users can now ask questions about it." else "Your PDF has been indexed privately for your account. Ask a question about it whenever you are ready.")
                }catch(error:Exception){status=error.message?: "PDF upload failed."}
                finally{uploading=false}
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal=16.dp, vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Bible Study Chat",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
        Text("Ask questions across Scripture and your study PDFs. Answers show their sources.",
            color=Color(0xFF64748B),style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
            OutlinedButton(onClick={if(sessionToken.isBlank())status="Sign in to your Zion account before attaching a private PDF." else picker.launch(arrayOf("application/pdf"))},
                enabled=!uploading&&!busy){
                Text(if(uploading)"Indexing PDF…" else "＋ Attach PDF")
            }
            Text("Searchable PDF · up to 4 MiB",color=Color(0xFF64748B),style=MaterialTheme.typography.labelSmall)
        }
        if(canPublishShared){
            Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(checked=shareWithAll,onCheckedChange={shareWithAll=it},enabled=!uploading)
                Column {
                    Text("Share this PDF with all Zion users",fontWeight=FontWeight.SemiBold)
                    Text("Leave unchecked to keep it in your private library.",style=MaterialTheme.typography.bodySmall,color=Color(0xFF64748B))
                }
            }
        }
        if(sessionToken.isBlank())Text("You can ask about shared resources without signing in. Sign in to upload private PDFs.",
            color=Color(0xFF64748B),style=MaterialTheme.typography.bodySmall)
        Text("Free indexing supports PDFs with selectable text. Scanned-image PDFs are not OCR-processed.",
            color=Color(0xFF64748B),style=MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.weight(1f,fill=true),verticalArrangement=Arrangement.spacedBy(10.dp)){
            items(messages){message->
                Card(
                    modifier=Modifier.fillMaxWidth(),
                    colors=CardDefaults.cardColors(containerColor=if(message.fromMember)Color(0xFFEAF1FF) else Color.White)
                ){
                    Column(Modifier.padding(13.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                        Text(if(message.fromMember)"You" else "Zion Study Assistant",
                            style=MaterialTheme.typography.labelMedium,color=Color(0xFF3154A4),fontWeight=FontWeight.Bold)
                        Text(message.text,style=MaterialTheme.typography.bodyMedium)
                        if(message.citations.isNotEmpty()){
                            Text("Sources",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.Bold)
                            message.citations.forEachIndexed{index,citation->
                                Text("[Source "+(index+1)+"] "+citation.title,
                                    style=MaterialTheme.typography.bodySmall,fontWeight=FontWeight.SemiBold)
                                Text(citation.resourceType+" · "+citation.source,
                                    style=MaterialTheme.typography.labelSmall,color=Color(0xFF64748B))
                            }
                        }
                        if(message.excerpts.isNotEmpty()){
                            Text("Retrieved passages",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.Bold)
                            message.excerpts.forEach{excerpt->
                                Text("[Source "+excerpt.source+"] "+excerpt.text,style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        if(status.isNotBlank())Text(status,color=Color(0xFF3154A4),style=MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(value=draft,onValueChange={draft=it.take(1200)},modifier=Modifier.weight(1f),
                placeholder={Text("Ask a Bible question…")},maxLines=4,enabled=!busy)
            Button(onClick={
                val question=draft.trim()
                if(question.length>=3){
                    draft=""
                    messages=messages+ZionStudyMessage(true,question)
                    busy=true;status="Searching the Bible and your resources…"
                    scope.launch{
                        try{
                            val result=withContext(Dispatchers.IO){ZionMemberApi.studyChat(question,sessionToken)}
                            val citations=buildList{
                                val array=result.optJSONArray("citations")?:JSONArray()
                                for(i in 0 until array.length()){
                                    val item=array.optJSONObject(i)?:continue
                                    add(ZionStudyCitation(item.optString("title",item.optString("source")),
                                        item.optString("source"),item.optString("resource_type","PDF")))
                                }
                            }
                            val excerpts=buildList{
                                val array=result.optJSONArray("excerpts")?:JSONArray()
                                for(i in 0 until array.length()){
                                    val item=array.optJSONObject(i)?:continue
                                    add(ZionStudyExcerpt(item.optInt("source"),item.optString("text")))
                                }
                            }
                            messages=messages+ZionStudyMessage(false,result.optString("answer","I couldn't prepare an answer."),citations,excerpts)
                            status=when(result.optString("mode")){
                                "PASSAGE_ONLY"->"Source-search mode · AI generation is at its free daily limit."
                                "GENERAL_REFLECTION"->"No matching source found. The suggestion is a general study prompt, not a sourced answer."
                                else->"Answer grounded in the sources listed above."
                            }
                        }catch(error:Exception){messages=messages+ZionStudyMessage(false,"I couldn't complete the search: "+(error.message?:"Network error"))}
                        finally{busy=false}
                    }
                }
            },enabled=!busy&&draft.trim().length>=3){Text(if(busy)"…" else "Send")}
        }
        Text("Free usage is limited to protect the service from unexpected charges. Scripture interpretation can differ between Christian traditions; check the cited context.",
            color=Color(0xFF64748B),style=MaterialTheme.typography.labelSmall)
    }
}

