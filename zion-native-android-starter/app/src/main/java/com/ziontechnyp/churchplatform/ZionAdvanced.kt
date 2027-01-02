package com.ziontechnyp.churchplatform

import android.content.Context
import android.content.Intent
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

    fun studyChat(question:String,token:String="",messages:JSONArray=JSONArray()):JSONObject {
        val body=JSONObject().put("question",question)
        if(messages.length()>0)body.put("messages",messages)
        return call("/api/app/study/chat","POST",body,token)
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
    val paymentApps=listOf(
        "Google Pay" to "com.google.android.apps.nbu.paisa.user",
        "PhonePe" to "com.phonepe.app",
        "Paytm" to "net.one97.paytm",
        "BHIM" to "in.org.npci.upiapp"
    )
    var availableApps by remember{mutableStateOf(emptyList<Pair<String,String>>())}
    var showPaymentPicker by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}

    fun launchPaymentApp(packageName:String){
        val launch=ctx.packageManager.getLaunchIntentForPackage(packageName)
        if(launch==null){message="That payment app is no longer available on this device.";return}
        runCatching{ctx.startActivity(launch)}
            .onSuccess{message=""}
            .onFailure{message="The selected payment app could not be opened."}
    }

    Column(Modifier.fillMaxSize().padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Payments",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
        Text("Open a payment app installed on this device.",
            color=Color(0xFF64748B),style=MaterialTheme.typography.bodySmall)
        Button(onClick={
            availableApps=paymentApps.filter{ctx.packageManager.getLaunchIntentForPackage(it.second)!=null}
            when(availableApps.size){
                0->message="No supported payment app is installed. Install Google Pay, PhonePe, Paytm or BHIM and try again."
                1->launchPaymentApp(availableApps.first().second)
                else->showPaymentPicker=true
            }
        },modifier=Modifier.fillMaxWidth()){Text("Open payment app")}
        if(message.isNotBlank())Text(message,color=Color(0xFF3154A4),style=MaterialTheme.typography.bodySmall)
    }
    if(showPaymentPicker){
        AlertDialog(
            onDismissRequest={showPaymentPicker=false},
            title={Text("Choose payment app")},
            text={
                Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                    availableApps.forEach{(label,packageName)->
                        TextButton(onClick={showPaymentPicker=false;launchPaymentApp(packageName)},modifier=Modifier.fillMaxWidth()){
                            Text(label,modifier=Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton={TextButton(onClick={showPaymentPicker=false}){Text("Cancel")}}
        )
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

@Composable internal fun ZionAIChatScreen(){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val sessionToken=remember{mutableStateOf(ZionMemberApi.token(context))}.value
    var draft by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var messages by remember{
        mutableStateOf(listOf(ZionStudyMessage(false,
            "Hi! I'm Zion AI. We can chat casually, or explore a difficult Bible or general question in depth. What's on your mind?")))
    }

    Column(Modifier.fillMaxSize().padding(horizontal=16.dp, vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Zion AI",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
        Text("Friendly for everyday conversation. Careful, detailed and source-aware for challenging questions.",
            color=Color(0xFF64748B),style=MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.weight(1f,fill=true),verticalArrangement=Arrangement.spacedBy(10.dp)){
            items(messages){message->
                Card(
                    modifier=Modifier.fillMaxWidth(),
                    colors=CardDefaults.cardColors(containerColor=if(message.fromMember)Color(0xFFEAF1FF) else Color.White)
                ){
                    Column(Modifier.padding(13.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                        Text(if(message.fromMember)"You" else "Zion AI",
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
            OutlinedTextField(value=draft,onValueChange={draft=it.take(4000)},modifier=Modifier.weight(1f),
                placeholder={Text("Message Zion AI…")},maxLines=5,enabled=!busy)
            Button(onClick={
                val question=draft.trim()
                if(question.isNotEmpty()){
                    val history=JSONArray()
                    messages.takeLast(12).forEach{item->
                        history.put(JSONObject()
                            .put("role",if(item.fromMember)"user" else "assistant")
                            .put("content",item.text))
                    }
                    draft=""
                    messages=messages+ZionStudyMessage(true,question)
                    busy=true;status="Thinking…"
                    scope.launch{
                        try{
                            val result=withContext(Dispatchers.IO){ZionMemberApi.studyChat(question,sessionToken,history)}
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
                                "CASUAL_CHAT"->""
                                "AI_WITH_CITATIONS"->"Checked against the published Bible and study resources."
                                "AI_GENERAL"->"Answered with general knowledge; no matching published Zion source was found."
                                else->""
                            }
                        }catch(error:Exception){
                            messages=messages+ZionStudyMessage(false,"I couldn't complete that request: "+(error.message?:"Network error"))
                            status="Please check your connection and try again."
                        }finally{busy=false}
                    }
                }
            },enabled=!busy&&draft.trim().isNotEmpty()){Text(if(busy)"…" else "Send")}
        }
        Text("Bible translations and shared study books are managed by Main Admin. Members can chat but cannot change the library.",
            color=Color(0xFF64748B),style=MaterialTheme.typography.labelSmall)
    }
}
