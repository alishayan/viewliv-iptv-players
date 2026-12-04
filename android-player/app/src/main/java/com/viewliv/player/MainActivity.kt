package com.viewliv.player
import android.app.Activity
import android.os.Bundle
import android.widget.*
import android.graphics.Color
import android.view.ViewGroup
import android.graphics.drawable.GradientDrawable
import android.text.TextWatcher
import android.text.Editable
import android.view.View
import android.view.WindowInsets
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.MediaItem
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

class MainActivity : Activity() {
 private val worker = Executors.newSingleThreadExecutor()
 private val guideExecutor = Executors.newSingleThreadExecutor()
 private lateinit var store: CatalogStore
 private lateinit var root: LinearLayout
 private var player: ExoPlayer? = null
 private var profile = ""
 private var section = "live"
 private var serverUrl=""
 private var loginUser=""
 private var loginPassword=""
 private var isM3u=false
 private var offset = 0
 private var activePage="Choose Your Profile"
 private val prefs by lazy { getSharedPreferences("viewliv_preferences",MODE_PRIVATE) }
 private fun itemKey(item:CatalogItem)=profile+"|"+section+"|"+item.id
 private fun rememberItem(item:CatalogItem) {
  // Store metadata only; playback URLs may contain credentials.
  prefs.edit().putString("meta:"+itemKey(item),org.json.JSONArray().put(item.name).put(item.category).toString()).apply()
 }
 private fun library(resume:Boolean) {
  applySystemBars()
  root.removeAllViews();label(if(resume) "Continue watching" else "My List")
  val list=ListView(this);root.addView(list,LinearLayout.LayoutParams(-1,0,1f))
  val p=profile
  val prefix=if(resume) "resume:" else "fav:"
  val keys=prefs.all.filter { (k,v)->k.startsWith(prefix+p+"|") && (if(resume) (v as? Long ?: 0)>0 else v==true) }.keys.toList()
  worker.execute {
   val entries=keys.mapNotNull { key ->
    val parts=key.removePrefix(prefix+p+"|").split("|",limit=2)
    if(parts.size!=2) null else {
     val s=parts[0];val id=parts[1]
     val item=store.find(p,s,id)
     if(item==null) null else s to item
    }
   }
   runOnUiThread { if(list.isAttachedToWindow) {
    list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,entries.map{it.second.name})
    if(entries.isEmpty()) Toast.makeText(this,"No saved catalog items",Toast.LENGTH_SHORT).show()
    list.setOnItemClickListener { _,_,i,_->section=entries[i].first;val item=entries[i].second;val open={if(resume || section=="live") play(item) else details(item)};if(locked(section,item.category)) authorize(open) else open() }
   } }
  }
  installChrome(if(resume) "Continue Watching" else "My List",if(resume) "My List" else "Favourites")
 }
 private fun catchUp() {
  applySystemBars();root.removeAllViews();label("Catch-up TV")
  root.addView(TextView(this).apply { text="Choose a channel to see its replayable programmes.";textSize=14f;setTextColor(navy) })
  if(isM3u) {
   root.addView(TextView(this).apply { text="Catch-up requires archive information from an Xtream provider. This M3U playlist does not expose compatible replay data.";textSize=16f;setTextColor(navy);setPadding(0,dp(14),0,dp(14)) })
   installChrome("Catch-up TV","Catch-up");return
  }
  val search=field("Search channels")
  val status=TextView(this).apply { text="Loading channels…";setTextColor(navy) }
  root.addView(status)
  val list=ListView(this);root.addView(list,LinearLayout.LayoutParams(-1,0,1f))
  val rows=mutableListOf<CatalogItem>()
  val adapter=object:BaseAdapter() {
   override fun getCount()=rows.size
   override fun getItem(position:Int)=rows[position]
   override fun getItemId(position:Int)=position.toLong()
   override fun getView(position:Int,convertView:View?,parent:ViewGroup):View = (convertView as? TextView ?: TextView(this@MainActivity).apply { textSize=16f;setTextColor(navy);setPadding(dp(16),dp(12),dp(16),dp(12));isFocusable=true }).apply { text=rows[position].name+"  ›" }
  }
  list.adapter=adapter
  var loading=false;var ended=false;var generation=0
  fun load(reset:Boolean=false) {
   if(reset){generation++;rows.clear();adapter.notifyDataSetChanged();loading=false;ended=false}
   if(loading||ended)return
   loading=true;status.text="Loading channels…";val token=generation;val q=search.text.toString();val start=rows.size;val p=profile
   worker.execute {
    val batch=runCatching { store.page(p,"live",null,q,start) }.getOrDefault(emptyList())
    runOnUiThread { if(token==generation && list.isAttachedToWindow) { rows.addAll(batch);adapter.notifyDataSetChanged();loading=false;ended=batch.size<60;status.text=if(rows.isEmpty()) "No channels found" else "Select a channel to open its programme guide" } }
   }
  }
  list.setOnItemClickListener { _,_,position,_->guide(rows[position]) }
  list.setOnScrollListener(object:AbsListView.OnScrollListener {
   override fun onScrollStateChanged(view:AbsListView?,state:Int) {}
   override fun onScroll(view:AbsListView?,first:Int,visible:Int,total:Int) { if(total>0 && first+visible>=total-8) load() }
  })
  val handler=android.os.Handler(mainLooper);val searchTask=Runnable{load(true)}
  search.addTextChangedListener(object:TextWatcher {
   override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
   override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { handler.removeCallbacks(searchTask);handler.postDelayed(searchTask,250) }
   override fun afterTextChanged(s:Editable?) {}
  })
  load()
  installChrome("Catch-up TV","Catch-up")
 }
 private fun favorite(item:CatalogItem)=prefs.getBoolean("fav:"+itemKey(item),false)
 private fun toggleFavorite(item:CatalogItem) {
  rememberItem(item)
  val value=!favorite(item);prefs.edit().putBoolean("fav:"+itemKey(item),value).apply()
  Toast.makeText(this,if(value) "Added to favourites" else "Removed from favourites",Toast.LENGTH_SHORT).show()
 }
 private fun savePosition() {
  val key=playingKey ?: return
  val position=player?.currentPosition ?: return
  if(position>=0) prefs.edit().putLong("resume:"+key,position).apply()
 }
 private var playingKey:String?=null
 private fun details(item:CatalogItem) {
  applySystemBars()
  root.removeAllViews();label(if(section=="series") "Series • "+item.name else "Movies • "+item.name)
  val wide=resources.configuration.screenWidthDp>resources.configuration.screenHeightDp
  val panel=LinearLayout(this).apply { orientation=if(wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
  root.addView(panel,LinearLayout.LayoutParams(-1,0,1f))
  val art=ImageView(this).apply { scaleType=ImageView.ScaleType.FIT_CENTER;background=shape(Color.rgb(16,43,54),18) }
  panel.addView(art,if(wide) LinearLayout.LayoutParams(0,-1,1f) else LinearLayout.LayoutParams(-1,dp(180)));artwork(art,item.logo)
  val scroll=ScrollView(this);val copy=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(12),dp(16),dp(12)) };scroll.addView(copy)
  panel.addView(scroll,if(wide) LinearLayout.LayoutParams(0,-1,2f) else LinearLayout.LayoutParams(-1,0,1f))
  copy.addView(TextView(this).apply { text=item.name;textSize=26f;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD) })
  copy.addView(TextView(this).apply { text=if(section=="series") "TV Series" else "Movie";setTextColor(navy);textSize=16f })
  copy.addView(button(if(section=="series") "Seasons and episodes" else if(prefs.getLong("resume:"+itemKey(item),0)>0) "Resume watching" else "Watch now"){if(item.url.isNotEmpty()) play(item) else openEpisodes(item)})
  copy.addView(button(if(favorite(item)) "Remove favourite" else "Add favourite"){toggleFavorite(item);details(item)})
  copy.addView(button("Back to library"){browse()})
  installChrome(if(section=="series") "Series details" else "Movie details",if(section=="series") "Series" else "Movies")
 }

 private val images=java.util.concurrent.ThreadPoolExecutor(3,3,0L,java.util.concurrent.TimeUnit.MILLISECONDS,java.util.concurrent.ArrayBlockingQueue<Runnable>(96),java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy())
 private val artCache=object:android.util.LruCache<String,android.graphics.Bitmap>(24*1024*1024) { override fun sizeOf(key:String,value:android.graphics.Bitmap)=value.byteCount }
 private val artDiskDir by lazy { java.io.File(cacheDir,"viewliv-artwork").apply { mkdirs() } }
 private fun artFile(url:String):java.io.File {
  val key=java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
  return java.io.File(artDiskDir,"$key.webp")
 }
 private fun trimArtDiskCache() {
  val files=artDiskDir.listFiles()?.sortedBy { it.lastModified() } ?: return
  var bytes=files.sumOf { it.length() };var index=0
  while(bytes>64L*1024*1024 && index<files.size) { val file=files[index++];bytes-=file.length();file.delete() }
 }
 private fun artwork(view:ImageView,url:String) {
  view.tag=url;view.setImageDrawable(null)
  if(url.isBlank()) return
  artCache.get(url)?.let { view.setImageBitmap(it);return }
  images.execute {
   val bitmap=runCatching {
    val file=artFile(url)
    val cached=if(file.isFile) android.graphics.BitmapFactory.decodeFile(file.absolutePath) else null
    cached ?: run {
     val conn=java.net.URL(url).openConnection().apply { connectTimeout=5000;readTimeout=5000 }
     val loaded=conn.getInputStream().use { android.graphics.BitmapFactory.decodeStream(it,null,android.graphics.BitmapFactory.Options().apply { inSampleSize=2 }) }
     if(loaded!=null) runCatching { file.outputStream().use { loaded.compress(android.graphics.Bitmap.CompressFormat.WEBP,84,it) };trimArtDiskCache() }
     loaded
    }
   }.getOrNull()
   if(bitmap!=null) { if(bitmap.byteCount<1024*1024) artCache.put(url,bitmap);runOnUiThread { if(view.tag==url) view.setImageBitmap(bitmap) } }
  }
 }
 private fun applyOrientation() {
  val tv=(resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK)==android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
  requestedOrientation=if(tv) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else when(prefs.getString("orientation","Landscape")) {
   "Portrait" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
   "Automatic" -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
   else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
  }
 }
 private fun applySystemBars() {
  window.statusBarColor=ivory
  window.navigationBarColor=ivory
  window.decorView.systemUiVisibility=if(darkTheme) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
 }
 private val refreshWorker=Executors.newSingleThreadExecutor()
 private val refreshing=java.util.concurrent.atomic.AtomicBoolean(false)
 private fun autoRefresh() {
  val p=profile;val address=serverUrl;val u=loginUser;val pw=loginPassword;val m3u=isM3u
  if(p.isBlank() || address.isBlank() || !prefs.getBoolean("auto_refresh",true)) return
  if(System.currentTimeMillis()-prefs.getLong("last_refresh:"+p,0)<86400000L) return
  if(!refreshing.compareAndSet(false,true)) return
  refreshWorker.execute {
   try {
    if(m3u) IptvSource().syncM3u(store,p,address)
    else for(s in listOf("live","movies","series")) IptvSource().syncXtream(store,p,address,u,pw,s)
    prefs.edit().putLong("last_refresh:"+p,System.currentTimeMillis()).apply()
   } catch(_:Exception) {} finally { refreshing.set(false) }
  }
 }
 private val refreshHandler=android.os.Handler(android.os.Looper.getMainLooper())
 private val refreshTick=object:Runnable {
  override fun run(){autoRefresh();refreshHandler.postDelayed(this,3600000L)}
 }
 override fun onStart(){super.onStart();refreshHandler.removeCallbacks(refreshTick);refreshHandler.post(refreshTick)}
 private fun home() {
  applySystemBars()
  closeMulti();savePosition();playingKey=null;player?.release();player=null;root.removeAllViews()
  val wide=resources.configuration.screenWidthDp>resources.configuration.screenHeightDp
  val shell=LinearLayout(this).apply { orientation=if(wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
  root.addView(shell,LinearLayout.LayoutParams(-1,0,1f))
  val rail=LinearLayout(this).apply { orientation=if(wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL;setPadding(dp(8),dp(6),dp(8),dp(6));background=shape(Color.rgb(16,43,54),18) }
  val railScroll:ViewGroup=if(wide) ScrollView(this) else HorizontalScrollView(this)
  railScroll.addView(rail)
  shell.addView(railScroll,if(wide) LinearLayout.LayoutParams(dp(174),-1) else LinearLayout.LayoutParams(-1,dp(60)))
  rail.addView(TextView(this).apply { text="ViewLiv";textSize=26f;setTextColor(Color.WHITE);setTypeface(null,android.graphics.Typeface.BOLD);setPadding(dp(8),dp(6),0,dp(12)) })
  fun nav(title:String,action:()->Unit) {
   val entry=button(title,action).apply {
    gravity=android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
    setPadding(dp(12),0,dp(8),0);textSize=14f
    background=android.graphics.drawable.StateListDrawable().apply {
     addState(intArrayOf(android.R.attr.state_focused),shape(Color.rgb(180,124,57)))
     addState(intArrayOf(android.R.attr.state_pressed),shape(Color.rgb(36,92,92)))
     addState(intArrayOf(),shape(if(title=="Home") terracotta else Color.rgb(16,43,54),8))
    }
   }
   rail.addView(entry,LinearLayout.LayoutParams(if(wide) -1 else -2,dp(46)))
  }
  nav("Home"){home()}
  nav("Live TV"){section="live";browse()}
  nav("Movies"){section="movies";browse()}
  nav("TV Series"){section="series";browse()}
  nav("TV Guide"){epgPage()}
  nav("Catch-up"){catchUp()}
  nav("My List"){library(false)}
  nav("Continue watching"){library(true)}
  nav("Multiscreen"){multiscreen()}
  nav("Settings"){settings()}
  nav("Switch profile"){profiles()}
  val scroll=ScrollView(this);val body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(12),0,0,0) };scroll.addView(body)
  shell.addView(scroll,if(wide) LinearLayout.LayoutParams(0,-1,1f) else LinearLayout.LayoutParams(-1,0,1f))
  val header=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL }
  body.addView(header)
  header.addView(ImageView(this).apply { setImageResource(R.drawable.viewliv_logo);contentDescription="ViewLiv";scaleType=ImageView.ScaleType.FIT_CENTER },LinearLayout.LayoutParams(dp(44),dp(44)).apply { marginEnd=dp(10) })
  val brand=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
  header.addView(brand,LinearLayout.LayoutParams(0,-2,1f))
  brand.addView(TextView(this).apply { text="ViewLiv IPTV Player";textSize=if(wide) 18f else 16f;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END })
  brand.addView(TextView(this).apply { text=if(wide) profile+"  •  "+java.text.DateFormat.getDateInstance().format(java.util.Date()) else profile; textSize=12f;setTextColor(navy);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END })
  if(wide) {
   header.addView(button("Search"){section="movies";browse()})
   header.addView(button("Settings"){settings()})
   header.addView(button("Profile"){profiles()})
  } else {
   val quickActions=LinearLayout(this);body.addView(quickActions)
   quickActions.addView(button("Search"){section="movies";browse()},LinearLayout.LayoutParams(0,dp(44),1f))
   quickActions.addView(button("Settings"){settings()},LinearLayout.LayoutParams(0,dp(44),1f))
   quickActions.addView(button("Profile"){profiles()},LinearLayout.LayoutParams(0,dp(44),1f))
  }
  val hero=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;background=shape(Color.rgb(16,43,54),18);setPadding(dp(12),dp(10),dp(12),dp(10)) }
  val heroHeight=(resources.configuration.screenHeightDp*0.24f).toInt().coerceIn(128,184)
  body.addView(hero,LinearLayout.LayoutParams(-1,dp(heroHeight)).apply { topMargin=dp(8) })
  val copy=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;gravity=android.view.Gravity.CENTER_VERTICAL }
  hero.addView(copy,LinearLayout.LayoutParams(0,-1,1f))
  val headline=TextView(this).apply { text="Your entertainment, all in one place";textSize=if(wide)20f else 18f;setTextColor(Color.WHITE);setTypeface(null,android.graphics.Typeface.BOLD);maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END }
  copy.addView(TextView(this).apply { text="FEATURED  •  MOVIES";textSize=12f;setTextColor(Color.rgb(230,185,118));setPadding(0,0,0,dp(8)) })
  copy.addView(headline)
  val art=ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP;setImageResource(R.drawable.viewliv_logo);setPadding(dp(20),dp(20),dp(20),dp(20)) }
  hero.addView(art,LinearLayout.LayoutParams(0,-1,1.2f))
  val actions=LinearLayout(this);copy.addView(actions)
  val p=profile
  worker.execute {
   val movie=store.page(p,"movies",null,"",0,30).firstOrNull{it.logo.isNotBlank() && it.url.isNotBlank()}
   val featured=movie ?: store.page(p,"live",null,"",0,30).firstOrNull{it.logo.isNotBlank() && it.url.isNotBlank()}
   runOnUiThread { if(hero.isAttachedToWindow && featured!=null) {
    val featuredSection=if(movie!=null) "movies" else "live"
    headline.text=featured.name;artwork(art,featured.logo)
    actions.addView(button("Watch now"){section=featuredSection;if(locked(section,featured.category)) authorize{play(featured)} else play(featured)})
    if(featuredSection=="movies") actions.addView(button("More info"){section="movies";if(locked(section,featured.category)) authorize{details(featured)} else details(featured)})
   } else if(hero.isAttachedToWindow) actions.addView(button("Add playlist"){login()}) }
  }
  val tiles=LinearLayout(this);body.addView(tiles)
  val colors=listOf(Color.rgb(36,92,92),terracotta,Color.rgb(16,43,54))
  for((i,pair) in listOf("live" to "▣  Live TV","movies" to "▶  Movies","series" to "▤  Series").withIndex()) {
   val (key,title)=pair
   val tile=button(title){section=key;browse()}
   tile.setTextColor(Color.WHITE)
   tile.background=android.graphics.drawable.StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused),shape(Color.rgb(180,124,57)));addState(intArrayOf(),shape(colors[i])) }
   tiles.addView(tile,LinearLayout.LayoutParams(0,dp(64),1f).apply { setMargins(dp(3),dp(10),dp(3),dp(6)) })
  }
  val shortcuts=LinearLayout(this);body.addView(shortcuts)
  shortcuts.addView(button("TV Guide"){epgPage()},LinearLayout.LayoutParams(0,dp(48),1f))
  shortcuts.addView(button("Favourites"){library(false)},LinearLayout.LayoutParams(0,dp(48),1f))
  val heading=LinearLayout(this);body.addView(heading)
  heading.addView(TextView(this).apply { text="Continue Watching";textSize=19f;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD) },LinearLayout.LayoutParams(0,-2,1f))
  heading.addView(button("View all"){library(true)})
  val strip=HorizontalScrollView(this);val cards=LinearLayout(this);strip.addView(cards);body.addView(strip)
  val saved=prefs.all.filter{(k,v)->k.startsWith("resume:"+p+"|movies|") && (v as? Long ?: 0)>0}.keys.take(12)
  worker.execute {
   val entries=saved.mapNotNull{store.find(p,"movies",it.removePrefix("resume:"+p+"|movies|"))}
   runOnUiThread { if(cards.isAttachedToWindow) for(item in entries) {
    val card=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(4),dp(4),dp(4),dp(4)) }
    cards.addView(card,LinearLayout.LayoutParams(dp(145),-2))
    val image=ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP }
    card.addView(image,LinearLayout.LayoutParams(-1,dp(82)));artwork(image,item.logo)
    card.addView(button(item.name){section="movies";if(locked(section,item.category)) authorize{play(item)} else play(item)})
   } }
  }
  installChrome("Home","Home")
 }
 private val terracotta = Color.rgb(185,79,45)
 private val teal = Color.rgb(9,45,54)
 private val gold = Color.rgb(211,144,52)
 private fun installChrome(title:String,active:String) {
  activePage=title
  // Wrap each functional page in the approved ViewLiv frame while retaining its
  // existing controls and data views inside the scrollable content area.
  val old=mutableListOf<View>()
  for(i in 0 until root.childCount) old.add(root.getChildAt(i))
  var content=old
  if(active=="Home" && old.firstOrNull() is LinearLayout) {
   val shell=old.first() as LinearLayout
   val bodyScroll=shell.getChildAt(1) as? ScrollView
   val body=bodyScroll?.getChildAt(0) as? LinearLayout
   if(body!=null) {
    if(body.childCount>0) body.removeViewAt(0) // old in-page logo header
    if(body.childCount>0 && body.getChildAt(0) is LinearLayout && !resources.configuration.orientation.equals(android.content.res.Configuration.ORIENTATION_LANDSCAPE)) body.removeViewAt(0)
    content= mutableListOf<View>(body)
   }
  }
  root.removeAllViews();root.setBackgroundColor(ivory)
  val windowInsets=window.decorView.rootWindowInsets
  root.setPadding(windowInsets?.systemWindowInsetLeft ?: 0,windowInsets?.systemWindowInsetTop ?: 0,windowInsets?.systemWindowInsetRight ?: 0,windowInsets?.systemWindowInsetBottom ?: 0)
  val wide=resources.configuration.screenWidthDp>resources.configuration.screenHeightDp
  val frame=LinearLayout(this).apply { orientation=if(wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL;setBackgroundColor(ivory) }
  root.addView(frame,LinearLayout.LayoutParams(-1,-1))
  val profileFlow=title=="Choose Your Profile" || title=="Add Profile" || title=="Edit Profile"
  val menu=if(profileFlow) listOf("Profiles","Add Profile","Manage Profiles","Settings") else listOf("Home","Live TV","Movies","Series","TV Guide (EPG)","Catch-up","Favourites","My List","Multi-Screen","Settings")
  val rail=LinearLayout(this).apply { orientation=if(wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL;setPadding(dp(10),dp(10),dp(10),dp(10));setBackgroundColor(teal) }
  val railScroll:ViewGroup=if(wide) ScrollView(this) else HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false }
  railScroll.addView(rail)
  val railWidth=dp((resources.configuration.screenWidthDp*0.19f).toInt().coerceIn(142,218))
  frame.addView(railScroll,if(wide) LinearLayout.LayoutParams(railWidth,-1) else LinearLayout.LayoutParams(-1,dp(62)))
  if(wide) {
   val logoRow=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL;orientation=LinearLayout.VERTICAL;setPadding(dp(8),dp(6),dp(8),dp(14)) }
   val logo=ImageView(this).apply { setImageResource(R.drawable.viewliv_logo);scaleType=ImageView.ScaleType.FIT_CENTER }
   logoRow.addView(logo,LinearLayout.LayoutParams(dp(54),dp(54)))
   logoRow.addView(TextView(this).apply { text="ViewLiv";textSize=24f;setTextColor(Color.WHITE);setTypeface(null,android.graphics.Typeface.BOLD) })
   logoRow.addView(TextView(this).apply { text="I P T V   P L A Y E R";textSize=10f;setTextColor(Color.rgb(222,231,226)) })
   rail.addView(logoRow)
   val divider=View(this).apply { setBackgroundColor(Color.rgb(117,149,148)) }
   rail.addView(divider,LinearLayout.LayoutParams(-1,dp(1)).apply { bottomMargin=dp(10) })
  }
  menu.forEach { item ->
   val selected=item==(if(title=="Choose Your Profile") "Profiles" else if(profileFlow) "Add Profile" else active)
   val entry=TextView(this).apply {
    text=when(item){"Profiles"->"♙   Profiles";"Add Profile"->"＋   Add Profile";"Manage Profiles"->"⚙   Manage Profiles";"Home"->"⌂   Home";"Live TV"->"▣   Live TV";"Movies"->"▰   Movies";"Series"->"▤   Series";"TV Guide (EPG)"->"▦   TV Guide (EPG)";"Catch-up"->"◷   Catch-up";"Favourites"->"♡   Favourites";"My List"->"▱   My List";"Multi-Screen"->"▣   Multi-Screen";else->"⚙   Settings"}
    textSize=if(wide) 15f else 13f;setTextColor(if(selected) teal else Color.WHITE);gravity=android.view.Gravity.CENTER_VERTICAL
    setPadding(dp(12),dp(9),dp(12),dp(9));isFocusable=true;isClickable=true
    background=shape(if(selected) ivory else teal,22)
    setOnClickListener { when(item){"Profiles"->profiles();"Add Profile"->login();"Manage Profiles"->profiles();"Home"->home();"Live TV"->{section="live";browse()};"Movies"->{section="movies";browse()};"Series"->{section="series";browse()};"TV Guide (EPG)"->epgPage();"Catch-up"->catchUp();"Favourites"->library(false);"My List"->library(false);"Multi-Screen"->multiscreen();else->settings()} }
   }
   rail.addView(entry,LinearLayout.LayoutParams(if(wide) -1 else -2,dp(46)).apply { bottomMargin=dp(4);if(!wide) setMargins(dp(4),0,dp(4),0) })
  }
  val main=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(if(wide) 18 else 12),dp(8),dp(if(wide) 18 else 12),dp(8));setBackgroundColor(ivory) }
  frame.addView(main,if(wide) LinearLayout.LayoutParams(0,-1,1f) else LinearLayout.LayoutParams(-1,0,1f))
  val top=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(dp(4),dp(3),dp(4),dp(8)) }
  main.addView(top,LinearLayout.LayoutParams(-1,dp(54)))
  val heading=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;gravity=android.view.Gravity.CENTER_VERTICAL }
  top.addView(heading,LinearLayout.LayoutParams(0,-1,1f))
  heading.addView(TextView(this).apply { text=if(active=="Home") "Where entertainment lives." else title;textSize=if(active=="Home") 18f else if(wide) 21f else 18f;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END })
  val subtitle=when(title){"Settings"->"Customize your viewing experience";"Live TV"->"Browse live channels";"Movies"->"Explore your movie library";"Series"->"Watch your series";"TV Guide (EPG)"->"Electronic Programme Guide";"Multi-Screen"->"Watch multiple channels at once";"Choose Your Profile"->"Select a profile to continue";"Add Profile"->"Connect Xtream Codes or an M3U playlist";"Catch-up TV"->"Replay available programmes";else->""}
  if(subtitle.isNotBlank()) heading.addView(TextView(this).apply { text=subtitle;textSize=11f;setTextColor(navy);alpha=.78f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END })
  for((txt,act) in listOf("⌕" to {section="movies";browse()},"⟳" to {refreshCurrent()},"⚙" to {settings()},"♙" to {profiles()})) {
   top.addView(TextView(this).apply { text=txt;textSize=20f;gravity=android.view.Gravity.CENTER;setTextColor(navy);background=shape(Color.rgb(238,218,194),28);isFocusable=true;setOnClickListener{act()} },LinearLayout.LayoutParams(dp(38),dp(38)).apply { marginStart=dp(2) })
  }
  val clock=TextView(this).apply { text=java.text.SimpleDateFormat("h:mm a",java.util.Locale.getDefault()).format(java.util.Date())+"\n"+java.text.SimpleDateFormat("EEE, d MMM",java.util.Locale.getDefault()).format(java.util.Date());textSize=10f;setTextColor(navy);gravity=android.view.Gravity.CENTER;setPadding(dp(4),0,0,0);minWidth=dp(64) }
  top.addView(clock)
  val body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(2),dp(3),dp(2),dp(14)) }
  if(active=="Home") {
   val scroller=ScrollView(this).apply { isFillViewport=false;isVerticalScrollBarEnabled=false }
   scroller.addView(body);main.addView(scroller,LinearLayout.LayoutParams(-1,0,1f))
  } else main.addView(body,LinearLayout.LayoutParams(-1,0,1f))
  for(v in content) {
   if(v is TextView && body.childCount==0) continue // legacy page heading is now in the toolbar
   if(v.parent is ViewGroup) (v.parent as ViewGroup).removeView(v)
   val lp=v.layoutParams as? LinearLayout.LayoutParams
   body.addView(v,lp ?: LinearLayout.LayoutParams(-1,-2))
  }
 }
 private fun refreshCurrent() {
  val p=profile;val address=serverUrl;val u=loginUser;val pw=loginPassword;val m3u=isM3u;val s=section
  Toast.makeText(this,"Refreshing "+s+"…",Toast.LENGTH_SHORT).show()
  worker.execute { val ok=runCatching { if(m3u) IptvSource().syncM3u(store,p,address) else IptvSource().syncXtream(store,p,address,u,pw,s) }.isSuccess;runOnUiThread { Toast.makeText(this,if(ok) "Refresh complete" else "Refresh failed; cached content retained",Toast.LENGTH_SHORT).show();if(ok && activePage in listOf("Live TV","Movies","Series")) browse() } }
 }
 private fun dp(n:Int) = (n*resources.displayMetrics.density).toInt()
 private fun shape(color:Int, radius:Int=14) = GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat() }
 private val darkTheme get()=prefs.getBoolean("dark_theme",false)
 private val ivory get()=if(darkTheme) Color.rgb(22,32,38) else Color.rgb(245,235,221)
 private val surface get()=if(darkTheme) Color.rgb(39,53,60) else Color.WHITE
 private val navy get()=if(darkTheme) Color.rgb(245,235,221) else Color.rgb(16,43,54)
 override fun onCreate(state: Bundle?) {
  setTheme(if(getSharedPreferences("viewliv_preferences",MODE_PRIVATE).getBoolean("dark_theme",false)) R.style.AppThemeDark else R.style.AppTheme)
  super.onCreate(state)
  applyOrientation()
  store = CatalogStore(this)
  root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16),dp(12),dp(16),dp(12)); setBackgroundColor(ivory) }
  setContentView(root)
  root.setOnApplyWindowInsetsListener { v, i -> v.setPadding(i.systemWindowInsetLeft,i.systemWindowInsetTop,i.systemWindowInsetRight,i.systemWindowInsetBottom); i }
  applySystemBars()
  root.requestApplyInsets()
  val last=prefs.getString("last_profile",null)
  if(last!=null && restoreProfile(last)) home() else profiles()
 }
 private fun button(label: String, action: () -> Unit) = Button(this).apply { text=label; isAllCaps=false; setTextColor(navy); background=android.graphics.drawable.StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused),shape(Color.rgb(238,218,194)).apply { setStroke(dp(2),terracotta) });addState(intArrayOf(android.R.attr.state_pressed),shape(Color.rgb(36,92,92)));addState(intArrayOf(),shape(Color.rgb(250,241,229))) }; isFocusable=true; minHeight=dp(40); layoutParams=LinearLayout.LayoutParams(-2,-2).apply { setMargins(dp(2),dp(2),dp(2),dp(2)) }; setOnClickListener { action() } }
 private fun field(hintText: String) = EditText(this).apply { hint=hintText; setSingleLine(true); setTextColor(navy); setHintTextColor(if(darkTheme) Color.LTGRAY else Color.DKGRAY); setPadding(dp(14),dp(12),dp(14),dp(12)); background=shape(surface); root.addView(this,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) }) }
 private fun label(value: String) = TextView(this).apply { text=value; textSize=24f; setTextColor(navy); setTypeface(null,android.graphics.Typeface.BOLD); setPadding(0,dp(8),0,dp(12)); root.addView(this) }
 private fun profileVault(): java.security.KeyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
 private fun profileKey(): javax.crypto.SecretKey {
  val vault=profileVault()
  (vault.getKey("viewliv_profiles",null) as? javax.crypto.SecretKey)?.let { return it }
  return javax.crypto.KeyGenerator.getInstance("AES","AndroidKeyStore").apply {
   init(android.security.keystore.KeyGenParameterSpec.Builder("viewliv_profiles",android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
  }.generateKey()
 }
 private fun saveProfile(p:String,address:String,u:String,pw:String,m3u:Boolean) {
  val cipher=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
  cipher.init(javax.crypto.Cipher.ENCRYPT_MODE,profileKey())
  val data=org.json.JSONArray().put(address).put(u).put(pw).put(m3u).toString().toByteArray(Charsets.UTF_8)
  val enc=android.util.Base64.encodeToString(cipher.iv+cipher.doFinal(data),android.util.Base64.NO_WRAP)
  prefs.edit().putString("profile:"+p,enc).putString("last_profile",p).apply()
 }
 private fun restoreProfile(p:String):Boolean = runCatching {
  val raw=android.util.Base64.decode(prefs.getString("profile:"+p,null) ?: return false,android.util.Base64.NO_WRAP)
  val cipher=javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
  cipher.init(javax.crypto.Cipher.DECRYPT_MODE,profileKey(),javax.crypto.spec.GCMParameterSpec(128,raw.copyOfRange(0,12)))
  val a=org.json.JSONArray(String(cipher.doFinal(raw.copyOfRange(12,raw.size)),Charsets.UTF_8))
  profile=p;serverUrl=a.getString(0);loginUser=a.getString(1);loginPassword=a.getString(2);isM3u=a.getBoolean(3)
  prefs.edit().putString("last_profile",p).apply()
  true
 }.getOrDefault(false)
 private fun profiles() {
  applySystemBars()
  savePosition();playingKey=null;player?.release();player=null;root.removeAllViews()
  label("Your profiles")
  val wide=resources.configuration.screenWidthDp>resources.configuration.screenHeightDp
  val scroll=ScrollView(this);val entries=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(4),dp(24),dp(4),dp(12)) }
  scroll.addView(entries);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  entries.addView(TextView(this).apply { text="Choose Your Profile";textSize=30f;gravity=android.view.Gravity.CENTER;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD);setPadding(0,dp(8),0,dp(4)) })
  entries.addView(TextView(this).apply { text="Select a profile to continue";textSize=16f;gravity=android.view.Gravity.CENTER;setTextColor(navy);alpha=.8f;setPadding(0,0,0,dp(24)) })
  val names=prefs.all.keys.filter{it.startsWith("profile:")}.map{it.removePrefix("profile:")}.sorted()
  if(names.isEmpty()) entries.addView(LinearLayout(this).apply {
   orientation=LinearLayout.VERTICAL;gravity=android.view.Gravity.CENTER;setPadding(dp(18),dp(18),dp(18),dp(18));background=shape(Color.rgb(250,241,229),22)
   addView(TextView(this@MainActivity).apply { text="＋";textSize=42f;gravity=android.view.Gravity.CENTER;setTextColor(terracotta) },LinearLayout.LayoutParams(-1,dp(62)))
   addView(TextView(this@MainActivity).apply { text="No profiles yet";textSize=20f;gravity=android.view.Gravity.CENTER;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD) })
   addView(TextView(this@MainActivity).apply { text="Add your IPTV connection to get started.";textSize=14f;gravity=android.view.Gravity.CENTER;setTextColor(navy);alpha=.8f;setPadding(0,dp(6),0,0) })
  },LinearLayout.LayoutParams(-1,dp(160)).apply { leftMargin=dp(18);rightMargin=dp(18) })
  val colors=listOf(terracotta,Color.rgb(20,105,103),gold,Color.rgb(18,54,73))
  val columns=if(wide) 4 else 2
  var row:LinearLayout?=null
  for((index,p) in names.withIndex()) {
   if(index%columns==0){row=LinearLayout(this);entries.addView(row,LinearLayout.LayoutParams(-1,dp(190)).apply { bottomMargin=dp(10) })}
   val card=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;gravity=android.view.Gravity.CENTER;background=shape(colors[index%colors.size],22);isFocusable=true;isClickable=true;setOnClickListener{if(restoreProfile(p))home() else Toast.makeText(this@MainActivity,"Unable to restore profile",Toast.LENGTH_SHORT).show()};setOnLongClickListener{android.app.AlertDialog.Builder(this@MainActivity).setTitle(p).setItems(arrayOf("Edit profile","Remove profile")){_,action->if(action==0){if(restoreProfile(p))login(true)}else android.app.AlertDialog.Builder(this@MainActivity).setMessage("Remove saved login for $p? Cached content is retained.").setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->prefs.edit().remove("profile:$p").apply();profiles()}.show()}.show();true} }
   card.addView(TextView(this).apply { text=if(index==0) "♙" else "♟";textSize=44f;setTextColor(Color.WHITE);gravity=android.view.Gravity.CENTER;background=shape(Color.argb(38,255,255,255),40) },LinearLayout.LayoutParams(dp(74),dp(74)))
   card.addView(TextView(this).apply { text=p;textSize=19f;setTextColor(Color.WHITE);setTypeface(null,android.graphics.Typeface.BOLD);setPadding(0,dp(8),0,0) })
   row!!.addView(card,LinearLayout.LayoutParams(0,-1,1f).apply { setMargins(dp(6),dp(4),dp(6),dp(4)) })
  }
  if(names.size%columns!=0){for(i in names.size%columns until columns) row?.addView(View(this),LinearLayout.LayoutParams(0,1,1f))}
  val actions=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER }
  entries.addView(actions,LinearLayout.LayoutParams(-1,dp(62)).apply { topMargin=dp(12) })
  actions.addView(button("＋  Add Profile"){login()})
  actions.addView(button("✎  Manage Profiles"){Toast.makeText(this,"Long press a profile to edit or remove it",Toast.LENGTH_SHORT).show()})
  installChrome("Choose Your Profile","Home")
 }
 private fun login(edit:Boolean=false) {
  applySystemBars()
  player?.release(); player=null; root.removeAllViews()
  label("Welcome to your entertainment")
  val name=field("Profile name")
  val server=field("Server URL or M3U URL")
  val user=field("Username")
  val pass=field("Password").apply { inputType=129 }
  if(edit) { name.setText(profile);server.setText(serverUrl);user.setText(loginUser);pass.setText(loginPassword) }
  val status=TextView(this).apply { textSize=14f;setTextColor(navy);setPadding(dp(4),dp(4),dp(4),dp(4)) }
  root.addView(status)
  fun connect(m3u:Boolean) {
   val p=name.text.toString().trim(); val address=server.text.toString().trim(); val u=user.text.toString(); val pw=pass.text.toString()
   if(p.isEmpty() || address.isEmpty()) { status.text="Enter profile and URL"; return }
   profile=p; serverUrl=address; loginUser=u; loginPassword=pw; isM3u=m3u; status.text="Loading…"
   worker.execute {
    try {
     if(m3u) IptvSource().syncM3u(store,p,address)
     else IptvSource().syncXtream(store,p,address,u,pw,"live")
     runCatching { saveProfile(p,address,u,pw,m3u) }
     runOnUiThread { section="live"; offset=0; home() }
     var complete=true
     if(!m3u) for(s in listOf("movies","series")) try { IptvSource().syncXtream(store,p,address,u,pw,s) } catch(_:Exception) { complete=false }
     if(complete) prefs.edit().putLong("last_refresh:"+p,System.currentTimeMillis()).apply()
     runOnUiThread { if(profile==p && activePage=="Home") home() }
    } catch(_:Exception) { runOnUiThread { status.text="Connection failed. Check server and credentials." } }
   }
  }
  val actions=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
  root.addView(actions)
  actions.addView(button("Connect Xtream"){connect(false)},LinearLayout.LayoutParams(0,dp(46),1f))
  actions.addView(button("Import M3U"){connect(true)},LinearLayout.LayoutParams(0,dp(46),1f))
  val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
  while(root.childCount>0) { val child=root.getChildAt(0);root.removeViewAt(0);form.addView(child) }
  val scroll=ScrollView(this);scroll.addView(form);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  installChrome(if(edit) "Edit Profile" else "Add Profile","Home")
 }
 private fun supportsPreview()=section=="live" && resources.configuration.screenWidthDp>resources.configuration.screenHeightDp
 private fun browse() {
  applySystemBars()
  savePosition();playingKey=null;player?.release();player=null;root.removeAllViews()
  label("ViewLiv • "+profile)
  val category=Spinner(this)
  val categoryRail=ListView(this).apply { dividerHeight=dp(3);choiceMode=ListView.CHOICE_MODE_SINGLE }
  val categoryTabs=LinearLayout(this)
  if(!supportsPreview()) { val strip=HorizontalScrollView(this);strip.addView(categoryTabs);root.addView(strip) }
  var categoryIds=listOf<String?>(null)
  var selectedCategory:String?=null
  category.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("All categories"))
  val search=field("Search by name")
  val list:AbsListView=if(section=="live") ListView(this) else GridView(this).apply { numColumns=GridView.AUTO_FIT;columnWidth=dp(112); horizontalSpacing=dp(8);verticalSpacing=dp(8);stretchMode=GridView.STRETCH_COLUMN_WIDTH }
  val wideLive=supportsPreview()
  val wideCatalog=section!="live" && resources.configuration.screenWidthDp>resources.configuration.screenHeightDp
  val preview=PlayerView(this).apply { useController=false;keepScreenOn=true }
  val previewTitle=TextView(this).apply { text="Select a channel";textSize=18f;setTextColor(navy) }
  val programme=TextView(this).apply { text="Programme information";textSize=12f;setTextColor(navy);maxLines=3;setPadding(dp(8),dp(4),dp(8),dp(4));background=shape(surface) }
  val detailArt=ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP;background=shape(teal,16);setImageResource(R.drawable.viewliv_logo);setPadding(dp(20),dp(20),dp(20),dp(20)) }
  val detailName=TextView(this).apply { text="Select a title";textSize=20f;maxLines=2;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD) }
  val detailMeta=TextView(this).apply { text="Movie or series information will appear here.";textSize=13f;setTextColor(navy);alpha=.8f }
  val selectedCatalog= arrayOfNulls<CatalogItem>(1)
  fun showCatalogDetails(item:CatalogItem) {
   selectedCatalog[0]=item;detailName.text=item.name;detailMeta.text=item.category.ifBlank{if(section=="series") "TV Series" else "Movie"};artwork(detailArt,item.logo)
  }
  val catalogPane=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(4),dp(4),dp(4)) }
  if(wideCatalog) {
   val split=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
   root.addView(split,LinearLayout.LayoutParams(-1,0,1f))
   split.addView(list,LinearLayout.LayoutParams(0,-1,3f))
   split.addView(catalogPane,LinearLayout.LayoutParams(0,-1,2f))
   catalogPane.addView(detailArt,LinearLayout.LayoutParams(-1,0,1f))
   catalogPane.addView(detailName,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(8) })
   catalogPane.addView(detailMeta,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4) })
   val infoActions=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER }
   catalogPane.addView(infoActions,LinearLayout.LayoutParams(-1,dp(52)))
   infoActions.addView(button("▶  Play"){selectedCatalog[0]?.let{item->if(locked(section,item.category))authorize{play(item)}else play(item)}},LinearLayout.LayoutParams(0,dp(44),1f))
   infoActions.addView(button("More info"){selectedCatalog[0]?.let{item->if(locked(section,item.category))authorize{details(item)}else details(item)}},LinearLayout.LayoutParams(0,dp(44),1f))
  }
  val epgWorker=guideExecutor
  var selected:CatalogItem?=null
  val guideGeneration=java.util.concurrent.atomic.AtomicInteger(0)
  fun updateProgramme(item:CatalogItem) {
   val token=guideGeneration.incrementAndGet()
   programme.text=if(isM3u) "Programme guide unavailable for this playlist" else "Loading programme information…"
   if(isM3u) return
   val address=serverUrl;val u=loginUser;val pw=loginPassword
   epgWorker.execute {
    if(token!=guideGeneration.get()) return@execute
    val result=runCatching { IptvSource().shortEpg(address,u,pw,item.id) }.getOrNull()
    runOnUiThread { if(programme.isAttachedToWindow && token==guideGeneration.get()) programme.text=result?.firstOrNull()?.takeIf{it.isNotBlank()} ?: "No programme information available" }
   }
  }
  if(wideLive) {
   val split=LinearLayout(this);root.addView(split,LinearLayout.LayoutParams(-1,0,1f))
   split.addView(categoryRail,LinearLayout.LayoutParams(dp((resources.configuration.screenWidthDp*0.16f).toInt().coerceIn(112,160)),-1))
   split.addView(list,LinearLayout.LayoutParams(0,-1,1f))
   val pane=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(8),0,0,0) }
   split.addView(pane,LinearLayout.LayoutParams(0,-1,2f))
   pane.addView(preview,LinearLayout.LayoutParams(-1,0,1f));pane.addView(previewTitle);pane.addView(programme)
   val controls=LinearLayout(this);pane.addView(controls)
   controls.addView(button("Fullscreen"){selected?.let{play(it)}})
   controls.addView(button("TV guide"){selected?.let{if(!isM3u) guide(it)}})
  } else if(!wideCatalog) root.addView(list,LinearLayout.LayoutParams(-1,0,1f))
  val p=profile;val s=section
  val items=ArrayList<CatalogItem>()
  val names=ArrayList<String>()
  val adapter=object:BaseAdapter() {
   override fun getCount()=items.size
   override fun getItem(position:Int)=items[position]
   override fun getItemId(position:Int)=position.toLong()
   override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
    val item=items[position]
    val card=(convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
     orientation=if(s=="live") LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
     setPadding(dp(8),dp(8),dp(8),dp(8));background=shape(surface)
     addView(ImageView(this@MainActivity).apply { scaleType=if(s=="live") ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP;setBackgroundColor(Color.rgb(16,43,54)) },if(s=="live") LinearLayout.LayoutParams(dp(56),dp(48)) else LinearLayout.LayoutParams(-1,dp(180)))
     addView(TextView(this@MainActivity).apply { textSize=15f;maxLines=2;setPadding(dp(8),dp(8),dp(4),dp(8));ellipsize=android.text.TextUtils.TruncateAt.END })
    }
    val art=card.getChildAt(0) as ImageView
    if(art.tag!=item.logo) artwork(art,item.logo)
    (card.getChildAt(1) as TextView).apply { text=item.name;setTextColor(navy) }
    return card
   }
  }
  list.adapter=adapter
  var loading=false; var ended=false; var generation=0
  fun load(reset:Boolean=false) {
   if(reset) { generation++; items.clear(); names.clear(); adapter.notifyDataSetChanged(); loading=false; ended=false }
   if(loading || ended) return
   loading=true
   val token=generation; val q=search.text.toString(); val start=items.size; val cat=selectedCategory
   worker.execute {
    val batch=store.page(p,s,cat,q,start)
    runOnUiThread {
     if(token==generation && list.isAttachedToWindow) {
      val wasEmpty=items.isEmpty();items.addAll(batch); names.addAll(batch.map{it.name}); adapter.notifyDataSetChanged()
      if(wideCatalog && wasEmpty && items.isNotEmpty()) showCatalogDetails(items.first())
      loading=false; ended=batch.size<60
     }
    }
   }
  }
  fun renderTabs(labels:List<String>) {
   categoryTabs.removeAllViews()
   labels.forEachIndexed { i,title -> val tab=button(title){selectedCategory=categoryIds.getOrNull(i);load(true)};categoryTabs.addView(tab);tab.setOnLongClickListener { val cat=categoryIds.getOrNull(i);if(cat!=null && prefs.getString("pin:"+p,null)!=null) authorize { val key="locked:"+p+"|"+s+"|"+cat;prefs.edit().putBoolean(key,!prefs.getBoolean(key,false)).apply() };true } }
  }
  renderTabs(listOf("All categories"))
  categoryRail.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_activated_1,listOf("All categories"))
  categoryRail.setOnItemClickListener { _,_,i,_->selectedCategory=categoryIds.getOrNull(i);load(true) }
  categoryRail.setOnItemLongClickListener { _,_,i,_->val cat=categoryIds.getOrNull(i);if(cat!=null && prefs.getString("pin:"+p,null)!=null) authorize { val key="locked:"+p+"|"+s+"|"+cat;prefs.edit().putBoolean(key,!prefs.getBoolean(key,false)).apply() };true }
  list.setOnItemClickListener { _,_,position,_ -> val item=items[position];if(wideCatalog) showCatalogDetails(item) else { val open={if(wideLive) { selected=item;previewTitle.text=item.name;updateProgramme(item);player?.release();player=ExoPlayer.Builder(this).build().also { preview.player=it;it.setMediaItem(MediaItem.fromUri(item.url));it.prepare();it.playWhenReady=true } } else if(s=="live") play(item) else details(item)};if(locked(s,item.category)) authorize(open) else open()} }
  list.setOnItemLongClickListener { _,_,position,_ -> toggleFavorite(items[position]);true }
  list.setOnScrollListener(object:AbsListView.OnScrollListener {
   override fun onScrollStateChanged(v:AbsListView?, state:Int) {}
   override fun onScroll(v:AbsListView?, first:Int, visible:Int, total:Int) { if(total>0 && first+visible>=total-8) load() }
  })
  val handler=android.os.Handler(mainLooper)
  val searchTask=Runnable { load(true) }
  search.addTextChangedListener(object:TextWatcher {
   override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
   override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { handler.removeCallbacks(searchTask); handler.postDelayed(searchTask,250) }
   override fun afterTextChanged(s:Editable?) {}
  })
  category.setOnLongClickListener {
   val cat=selectedCategory
   if(cat==null || prefs.getString("pin:"+profile,null)==null) Toast.makeText(this,"Set a PIN and select a specific category first",Toast.LENGTH_SHORT).show()
   else authorize { val key="locked:"+p+"|"+s+"|"+cat;val value=!prefs.getBoolean(key,false);prefs.edit().putBoolean(key,value).apply();Toast.makeText(this,if(value) "Category locked" else "Category unlocked",Toast.LENGTH_SHORT).show() };true
  }
  category.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener {
   override fun onNothingSelected(parent:android.widget.AdapterView<*>?) {}
   override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long) { selectedCategory=categoryIds.getOrNull(position); load(true) }
  }
  if(!isM3u && serverUrl.isNotBlank()) worker.execute {
   val cats=runCatching { IptvSource().categories(serverUrl,loginUser,loginPassword,s) }.getOrDefault(emptyMap())
   runOnUiThread { if(category.isAttachedToWindow || categoryRail.isAttachedToWindow) { categoryIds=listOf<String?>(null)+cats.keys; category.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("All categories")+cats.values);categoryRail.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_activated_1,listOf("All categories")+cats.values);renderTabs(listOf("All categories")+cats.values) } }
  }
  // The shared top bar supplies refresh and the side rail supplies navigation.
  load()
  installChrome(if(s=="live") "Live TV" else if(s=="series") "Series" else "Movies",if(s=="series") "Series" else if(s=="movies") "Movies" else "Live TV")
 }
 private fun openEpisodes(item:CatalogItem) {
  applySystemBars()
  if(serverUrl.isBlank()) { Toast.makeText(this,"Reconnect profile to load episodes",Toast.LENGTH_SHORT).show();return }
  root.removeAllViews();label(item.name)
  val status=label("Loading episodes…")
  root.addView(button("Back"){browse()})
  val list=ListView(this)
  root.addView(list,LinearLayout.LayoutParams(-1,0,1f))
  worker.execute {
   val result=runCatching { IptvSource().episodes(serverUrl,loginUser,loginPassword,item.id) }
   runOnUiThread { if(list.isAttachedToWindow) {
    val episodes=result.getOrNull().orEmpty()
    status.text=if(result.isFailure) "Unable to load episodes" else if(episodes.isEmpty()) "No episodes available" else "Seasons and episodes"
    list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,episodes.map{it.name})
    list.setOnItemClickListener { _,_,position,_ -> play(episodes[position]) }
   } }
  }
  installChrome("Episodes","Series")
 }
 private val extraPlayers=mutableListOf<ExoPlayer>()
 private fun closeMulti(){extraPlayers.forEach{it.release()};extraPlayers.clear()}
 private fun multiscreen() {
  applySystemBars()
  savePosition();playingKey=null;player?.release();player=null;closeMulti()
  root.removeAllViews();label("Multiscreen • select up to four channels")
  val grid=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
  root.addView(grid,LinearLayout.LayoutParams(-1,0,1f))
  val p=profile
  val slots=mutableListOf<PlayerView>()
  val cells=mutableListOf<LinearLayout>()
  val rows=mutableListOf<LinearLayout>()
  val selectors=mutableListOf<Button>()
  val prompts=mutableListOf<TextView>()
  for(rowIndex in 0..1) {
   val row=LinearLayout(this);rows.add(row);grid.addView(row,LinearLayout.LayoutParams(-1,0,1f))
   for(col in 0..1) {
    val cell=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    cells.add(cell)
    row.addView(cell,LinearLayout.LayoutParams(0,-1,1f))
    val view=PlayerView(this).apply { useController=false;keepScreenOn=true }
    val slotIndex=slots.size
    val video=FrameLayout(this).apply { setBackgroundColor(teal) }
    video.addView(view,FrameLayout.LayoutParams(-1,-1))
    val prompt=TextView(this).apply { text="Select a channel";textSize=14f;setTextColor(Color.WHITE);gravity=android.view.Gravity.CENTER;background=shape(teal,12) }
    video.addView(prompt,FrameLayout.LayoutParams(-1,-1));prompts.add(prompt)
    cell.addView(video,LinearLayout.LayoutParams(-1,0,1f));slots.add(view)
    val selector=button("Select channel"){
     val input=EditText(this).apply { hint="Search channel name";setSingleLine(true) }
     android.app.AlertDialog.Builder(this).setTitle("Find channel").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Search"){_,_->
      val query=input.text.toString()
      worker.execute {
       val channels=store.page(p,"live",null,query,0,100).filterNot{locked("live",it.category)}
       runOnUiThread { if(view.isAttachedToWindow) {
        android.app.AlertDialog.Builder(this).setTitle("Choose channel").setItems(channels.map{it.name}.toTypedArray()){_,i->
         val old=view.player as? ExoPlayer
         if(old!=null){extraPlayers.remove(old);old.release()}
         val ep=ExoPlayer.Builder(this).build()
         extraPlayers.add(ep);view.player=ep;ep.volume=if(extraPlayers.size==1) 1f else 0f
         ep.setMediaItem(MediaItem.fromUri(channels[i].url));ep.prepare();ep.play();prompts[slotIndex].visibility=View.GONE
        }.setNegativeButton("Cancel",null).show()
       } }
      }
     }.show()
    }
    selectors.add(selector)
    val tileControls=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL;background=shape(Color.rgb(32,45,49),10);setPadding(dp(4),0,dp(4),0) }
    selector.minHeight=dp(30);selector.textSize=12f
    tileControls.addView(selector,LinearLayout.LayoutParams(0,dp(34),1f))
    val focusButton=button("Audio"){extraPlayers.forEach{it.volume=if(it===view.player) 1f else 0f}}
    focusButton.minHeight=dp(30);focusButton.textSize=11f
    tileControls.addView(focusButton,LinearLayout.LayoutParams(dp(62),dp(34)))
    cell.addView(tileControls,LinearLayout.LayoutParams(-1,dp(36)))
   }
  }
  val controls=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(8),dp(4),dp(8),dp(4));background=shape(Color.rgb(250,241,229),16) }
  val focus=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL }
  focus.addView(TextView(this).apply { text="Audio Focus";textSize=14f;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD);setPadding(dp(4),0,dp(8),0) })
  slots.forEachIndexed { index,view -> val b=button("Screen ${index+1}"){extraPlayers.forEach{it.volume=if(it===view.player)1f else 0f}};b.minHeight=dp(28);b.textSize=11f;focus.addView(b,LinearLayout.LayoutParams(0,dp(30),1f)) }
  controls.addView(focus)
  val layout=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL }
  layout.addView(TextView(this).apply { text="Layout";textSize=14f;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD);setPadding(dp(4),0,dp(8),0) })
  fun setLayout(count:Int) {
   cells.forEachIndexed { i,cell->cell.visibility=if(i<count) View.VISIBLE else View.GONE }
   rows.forEachIndexed { i,row->row.visibility=if(i*2<count) View.VISIBLE else View.GONE }
  }
  for((count,title) in listOf(1 to "1",2 to "2",4 to "4")) { val b=button(title){setLayout(count)};b.minHeight=dp(28);b.textSize=12f;layout.addView(b,LinearLayout.LayoutParams(0,dp(30),1f)) }
  val addScreen=button("＋ Add Screen"){
   val empty=slots.indexOfFirst{it.player==null}
   if(empty<0) Toast.makeText(this,"All four screens are in use",Toast.LENGTH_SHORT).show()
   else {setLayout((empty+1).coerceAtLeast(2));selectors[empty].performClick()}
  }
  addScreen.minHeight=dp(28);addScreen.textSize=11f;layout.addView(addScreen,LinearLayout.LayoutParams(0,dp(30),2f))
  controls.addView(layout)
  root.addView(controls,LinearLayout.LayoutParams(-1,dp(72)))
  installChrome("Multi-Screen","Multi-Screen")
 }
 private fun pinHash(pin:String):String {
  val salt=prefs.getString("pin_salt:"+profile,"") ?: ""
  return android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest((salt+pin).toByteArray()),android.util.Base64.NO_WRAP)
 }
 private fun authorize(action:()->Unit) {
  val hash=prefs.getString("pin:"+profile,null)
  if(hash==null){action();return}
  val input=EditText(this).apply { inputType=18;hint="Enter PIN" }
  android.app.AlertDialog.Builder(this).setTitle("Parental controls").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Unlock"){_,_->
   if(pinHash(input.text.toString())==hash) action() else Toast.makeText(this,"Incorrect PIN",Toast.LENGTH_SHORT).show()
  }.show()
 }
 private fun locked(s:String,category:String)=prefs.getBoolean("locked:"+profile+"|"+s+"|"+category,false)
 private fun parentalSettings() {
  authorize {
   val input=EditText(this).apply { inputType=18;hint="New PIN (4–8 digits)" }
   android.app.AlertDialog.Builder(this).setTitle("Set or change parental PIN").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->
    val pin=input.text.toString()
    if(pin.length in 4..8 && pin.all{it.isDigit()}) {
     val salt=ByteArray(16);java.security.SecureRandom().nextBytes(salt)
     prefs.edit().putString("pin_salt:"+profile,android.util.Base64.encodeToString(salt,android.util.Base64.NO_WRAP)).apply()
     prefs.edit().putString("pin:"+profile,pinHash(pin)).apply()
     Toast.makeText(this,"PIN saved. Long press a category selector to lock or unlock it.",Toast.LENGTH_LONG).show()
    } else Toast.makeText(this,"Use 4–8 digits",Toast.LENGTH_SHORT).show()
   }.show()
  }
 }
 private fun epgPage() {
  applySystemBars();section="live";root.removeAllViews();label("TV Guide (EPG)")
  val dateBar=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(dp(8),dp(8),dp(8),dp(8));background=shape(Color.rgb(250,241,229),18) }
  dateBar.addView(TextView(this).apply { text="▦  Electronic Programme Guide";textSize=18f;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD) },LinearLayout.LayoutParams(0,-2,1f))
  dateBar.addView(button("Today"){Toast.makeText(this,"Showing today's guide",Toast.LENGTH_SHORT).show()})
  root.addView(dateBar)
  val wide=resources.configuration.screenWidthDp>resources.configuration.screenHeightDp
  val columns=LinearLayout(this).apply { orientation=if(wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
  root.addView(columns,LinearLayout.LayoutParams(-1,0,1f))
  val channels=ListView(this).apply { dividerHeight=dp(1);background=shape(Color.rgb(250,241,229),14) }
  val programmes=ListView(this).apply { dividerHeight=dp(1);background=shape(Color.rgb(250,241,229),14) }
  val selected=TextView(this).apply { text="Select a channel";textSize=18f;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD);setPadding(dp(12),dp(10),dp(12),dp(10)) }
  if(wide) {
   columns.addView(channels,LinearLayout.LayoutParams(dp((resources.configuration.screenWidthDp*0.23f).toInt().coerceIn(170,250)),-1).apply { marginEnd=dp(8) })
   val right=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
   columns.addView(right,LinearLayout.LayoutParams(0,-1,1f));right.addView(selected);right.addView(programmes,LinearLayout.LayoutParams(-1,0,1f))
  } else {
   columns.addView(channels,LinearLayout.LayoutParams(-1,dp((resources.configuration.screenHeightDp*0.24f).toInt().coerceIn(110,180))).apply { bottomMargin=dp(8) })
   columns.addView(selected);columns.addView(programmes,LinearLayout.LayoutParams(-1,0,1f))
  }
  programmes.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,listOf(if(isM3u) "This playlist does not include programme guide data." else "Choose a channel to view its schedule."))
  val address=serverUrl;val u=loginUser;val pw=loginPassword;val p=profile
  worker.execute {
   val items=runCatching { store.page(p,"live",null,"",0,180) }.getOrDefault(emptyList())
   runOnUiThread { if(channels.isAttachedToWindow) {
    channels.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,items.map{it.name})
    channels.setOnItemClickListener { _,_,index,_ ->
     val item=items[index];selected.text=item.name+"   •   Programme Schedule"
     if(isM3u) { programmes.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,listOf("Guide data is unavailable for this M3U playlist."));return@setOnItemClickListener }
     programmes.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,listOf("Loading schedule…"))
     guideExecutor.execute {
      val rows=runCatching { IptvSource().fullGuide(address,u,pw,item.id) }.getOrDefault(emptyList())
      runOnUiThread { if(programmes.isAttachedToWindow) {
       val titles=rows.map { it.start+" – "+it.end+"\n"+it.title+(if(it.archive && it.minutes in 1..1440) "   • Replay available" else "") }
       programmes.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,titles.ifEmpty{listOf("No programme information available from this provider.")})
       programmes.setOnItemClickListener { _,_,programIndex,_ -> if(programIndex in rows.indices) {
        val itemProgram=rows[programIndex]
        val detail=android.app.AlertDialog.Builder(this).setTitle(itemProgram.title).setMessage(itemProgram.start+" – "+itemProgram.end+"\n\n"+itemProgram.description).setNegativeButton("Close",null)
        if(itemProgram.archive && itemProgram.minutes in 1..1440) detail.setPositiveButton("Replay"){_,_->
         val archive=runCatching { IptvSource().archiveUrl(address,u,pw,item.id,itemProgram) }.getOrNull()
         if(archive==null) Toast.makeText(this,"Replay unavailable",Toast.LENGTH_SHORT).show() else { val action={play(item.copy(id=item.id+"@"+itemProgram.start,name=itemProgram.title,url=archive));Unit};if(locked("live",item.category))authorize(action)else action() }
        }
        detail.show()
       } }
      } }
     }
    }
    if(items.isNotEmpty()) channels.post { if(channels.isAttachedToWindow) channels.performItemClick(channels.getChildAt(0),0,channels.adapter.getItemId(0)) }
   } }
  }
  installChrome("TV Guide (EPG)","TV Guide (EPG)")
 }
 private fun guide(item:CatalogItem) {
  applySystemBars()
  if(isM3u) { android.app.AlertDialog.Builder(this).setTitle("TV guide").setMessage("This playlist does not provide an Xtream programme archive.").setPositiveButton("Close",null).show();return }
  val dialog=android.app.AlertDialog.Builder(this).setTitle(item.name+" • TV guide").setMessage("Loading programme information…").setPositiveButton("Close",null).create()
  dialog.show()
  val address=serverUrl;val u=loginUser;val pw=loginPassword;val p=profile
  guideExecutor.execute {
   val source=IptvSource()
   val programmes=runCatching { source.fullGuide(address,u,pw,item.id) }.getOrDefault(emptyList())
   val fallback=if(programmes.isEmpty()) runCatching { source.shortEpg(address,u,pw,item.id) }.getOrDefault(emptyList()) else emptyList()
   runOnUiThread {
    if(dialog.isShowing && profile==p) {
     if(programmes.isEmpty()) dialog.setMessage(fallback.takeIf{it.isNotEmpty()}?.joinToString("\n\n") ?: "Programme information unavailable from this provider.")
     else {
      dialog.dismiss()
      val labels=programmes.map { it.start+" – "+it.end+"\n"+it.title+if(it.archive && it.minutes in 1..1440) "  • Replay available" else "" }.toTypedArray()
      android.app.AlertDialog.Builder(this).setTitle(item.name+" • TV guide").setItems(labels){_,index->
       val programme=programmes[index]
       val detail=android.app.AlertDialog.Builder(this).setTitle(programme.title).setMessage(programme.start+" – "+programme.end+"\n\n"+programme.description).setNegativeButton("Close",null)
       if(programme.archive && programme.minutes in 1..1440) detail.setPositiveButton("Replay"){_,_->
        val url=runCatching { source.archiveUrl(address,u,pw,item.id,programme) }.getOrNull()
        if(url==null) Toast.makeText(this,"Replay unavailable",Toast.LENGTH_SHORT).show()
        else { val open={play(item.copy(id=item.id+"@"+programme.start,name=programme.title,url=url));Unit};if(locked("live",item.category)) authorize(open) else open() }
       }
       detail.show()
      }.setNegativeButton("Close",null).show()
     }
    }
   }
  }
 }
 private fun settings() {
  applySystemBars()
  root.removeAllViews();label("Settings")
  val scroll=ScrollView(this);val entries=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(4),dp(4),dp(4),dp(12)) }
  scroll.addView(entries);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  val wide=resources.configuration.screenWidthDp>resources.configuration.screenHeightDp
  var row:LinearLayout?=null;var inRow=0
  fun card(title:String,subtitle:String,control:View,action:(()->Unit)?=null) {
   if(row==null || inRow>=(if(wide)2 else 1)){row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL };entries.addView(row,LinearLayout.LayoutParams(-1,dp(122)).apply { bottomMargin=dp(8) });inRow=0}
   val panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(10),dp(12),dp(8));background=shape(Color.rgb(250,241,229),16) }
   panel.addView(TextView(this).apply { text=title;textSize=17f;setTextColor(navy);setTypeface(null,android.graphics.Typeface.BOLD);maxLines=1 })
   panel.addView(TextView(this).apply { text=subtitle;textSize=12f;setTextColor(navy);alpha=.8f;maxLines=2;setPadding(0,dp(2),0,dp(2)) },LinearLayout.LayoutParams(-1,0,1f))
   if(control.parent is ViewGroup) (control.parent as ViewGroup).removeView(control)
   if(action!=null) control.setOnClickListener{action()}
   panel.addView(control,LinearLayout.LayoutParams(-1,dp(42)))
   row!!.addView(panel,LinearLayout.LayoutParams(0,-1,1f).apply { setMargins(dp(4),dp(2),dp(4),dp(2)) });inRow++
  }
  fun orientationDialog(){
   val options=arrayOf("Landscape","Portrait","Automatic")
   android.app.AlertDialog.Builder(this).setTitle("Screen orientation (phones and tablets)").setSingleChoiceItems(options,options.indexOf(prefs.getString("orientation","Landscape"))){d,i->prefs.edit().putString("orientation",options[i]).apply();d.dismiss();applyOrientation();settings()}.setNegativeButton("Cancel",null).show()
  }
  val orientationButton=button("Change"){orientationDialog()}
  card("Display","Orientation: "+prefs.getString("orientation","Landscape"),orientationButton)
  val themeSwitch=Switch(this).apply { text=if(darkTheme) "Dark theme on" else "Light theme on";setTextColor(navy);isChecked=darkTheme;setOnCheckedChangeListener{_,enabled->prefs.edit().putBoolean("dark_theme",enabled).apply();recreate()} }
  card("Appearance","Choose the app colour theme",themeSwitch)
  val autoSwitch=Switch(this).apply { text="Refresh every 24h";setTextColor(navy);isChecked=prefs.getBoolean("auto_refresh",true);setOnCheckedChangeListener{_,enabled->prefs.edit().putBoolean("auto_refresh",enabled).apply();if(enabled)autoRefresh()} }
  card("Auto Update","Keep playlist data current",autoSwitch)
  card("Parental Control","Set a PIN and lock categories",button("Set PIN"){parentalSettings()})
  card("Profiles","Add, edit, or switch profiles",button("Manage"){profiles()})
  card("Channel Options","Update this profile's content",button("Refresh now"){
   val p=profile;val address=serverUrl;val u=loginUser;val pw=loginPassword;val m3u=isM3u
   worker.execute {
    val ok=runCatching { if(m3u) IptvSource().syncM3u(store,p,address) else for(s in listOf("live","movies","series")) IptvSource().syncXtream(store,p,address,u,pw,s) }.isSuccess
    runOnUiThread { Toast.makeText(this,if(ok) "Refresh complete" else "Refresh incomplete; failed sections retain cache",Toast.LENGTH_LONG).show() }
   }
   Toast.makeText(this,"Refreshing in background",Toast.LENGTH_SHORT).show()
  })
  card("About","App version and privacy",button("View info"){android.app.AlertDialog.Builder(this).setTitle("ViewLiv IPTV Player").setMessage("ViewLiv plays user-provided playlists. Saved profile logins are encrypted on this device.").setPositiveButton("Close",null).show()})
  card("Artwork Cache","Clear locally stored posters",button("Clear cache"){artCache.evictAll();artDiskDir.listFiles()?.forEach{it.delete()};Toast.makeText(this,"Artwork cache cleared",Toast.LENGTH_SHORT).show()})
  installChrome("Settings","Settings")
 }
 private fun chooseTrack(type:Int) {
  val ep=player ?: return
  val choices=mutableListOf<Pair<androidx.media3.common.Tracks.Group,Int>>()
  val labels=mutableListOf("Automatic","Off")
  for(group in ep.currentTracks.groups) if(group.type==type) for(i in 0 until group.length) {
   if(!group.isTrackSupported(i)) continue
   val format=group.getTrackFormat(i)
   choices.add(group to i)
   labels.add(listOfNotNull(format.label,format.language,format.sampleMimeType).joinToString(" • ").ifBlank{"Track "+choices.size})
  }
  android.app.AlertDialog.Builder(this).setTitle(if(type==androidx.media3.common.C.TRACK_TYPE_AUDIO) "Audio tracks" else "Subtitles").setItems(labels.toTypedArray()){_,index->
   val builder=ep.trackSelectionParameters.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type,index==1)
   if(index>=2) { val (group,track)=choices[index-2];builder.setOverrideForType(androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup,track)) }
   ep.trackSelectionParameters=builder.build()
  }.setNegativeButton("Cancel",null).show()
 }
 private fun play(item:CatalogItem) {
  applySystemBars()
  root.removeAllViews();root.setPadding(0,0,0,0);window.decorView.systemUiVisibility=5894
  val stage=FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
  root.addView(stage,LinearLayout.LayoutParams(-1,-1))
  val view=PlayerView(this).apply { useController=false;keepScreenOn=true;resizeMode=0 }
  stage.addView(view,FrameLayout.LayoutParams(-1,-1))
  val controls=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
  val top=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(dp(10),dp(6),dp(10),dp(6));background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(Color.argb(220,4,24,29),Color.argb(0,4,24,29))) }
  val back=button("‹"){savePosition();browse()}.apply { textSize=28f;minHeight=dp(42) }
  top.addView(back,LinearLayout.LayoutParams(dp(48),dp(44)))
  val logo=ImageView(this).apply { setImageResource(R.drawable.viewliv_logo);scaleType=ImageView.ScaleType.FIT_CENTER }
  top.addView(logo,LinearLayout.LayoutParams(dp(42),dp(42)).apply { marginStart=dp(4);marginEnd=dp(8) })
  top.addView(TextView(this).apply { text=item.name;textSize=18f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;setTextColor(Color.WHITE);setTypeface(null,android.graphics.Typeface.BOLD) },LinearLayout.LayoutParams(0,-2,1f))
  val star=button(if(favorite(item)) "★" else "☆"){toggleFavorite(item)}.apply { textSize=22f;minHeight=dp(42) }
  top.addView(star,LinearLayout.LayoutParams(dp(48),dp(44)))
  controls.addView(top,LinearLayout.LayoutParams(-1,dp(58)))
  val spacer=View(this);controls.addView(spacer,LinearLayout.LayoutParams(-1,0,1f))
  if(section!="live") controls.addView(TextView(this).apply { text=item.name;textSize=22f;setTextColor(Color.WHITE);setTypeface(null,android.graphics.Typeface.BOLD);setPadding(dp(18),dp(4),dp(18),dp(4)) })
  val timeRow=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(dp(16),0,dp(16),0) }
  val elapsed=TextView(this).apply { text="00:00";textSize=12f;setTextColor(Color.WHITE) }
  val duration=TextView(this).apply { text="00:00";textSize=12f;setTextColor(Color.WHITE);gravity=android.view.Gravity.RIGHT }
  val seek=SeekBar(this).apply { max=1000;progressTintList=android.content.res.ColorStateList.valueOf(terracotta);thumbTintList=android.content.res.ColorStateList.valueOf(Color.WHITE) }
  timeRow.addView(elapsed);timeRow.addView(seek,LinearLayout.LayoutParams(0,dp(32),1f).apply { marginStart=dp(8);marginEnd=dp(8) });timeRow.addView(duration)
  val footer=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(0,dp(8),0,dp(8));background=GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,intArrayOf(Color.argb(228,4,24,29),Color.argb(0,4,24,29))) }
  footer.addView(timeRow)
  val actions=LinearLayout(this).apply { gravity=android.view.Gravity.CENTER_VERTICAL }
  fun playerAction(text:String,weight:Float=1f,action:()->Unit):TextView = TextView(this).apply {
   this.text=text;textSize=14f;setTextColor(Color.WHITE);gravity=android.view.Gravity.CENTER;isFocusable=true;isClickable=true
   setPadding(dp(4),dp(8),dp(4),dp(8));background=shape(Color.argb(54,255,255,255),20);setOnClickListener{action()}
   actions.addView(this,LinearLayout.LayoutParams(0,dp(44),weight).apply { setMargins(dp(3),dp(2),dp(3),dp(2)) })
  }
  if(section=="live" && !isM3u) playerAction("EPG",1f){guide(item)}
  playerAction("−10",1f){player?.let{it.seekTo((it.currentPosition-10000).coerceAtLeast(0))}}
  val toggle=playerAction("⏸",1.2f){player?.let{if(it.isPlaying){it.pause()}else it.play()}}
  playerAction("+10",1f){player?.let{it.seekTo((it.currentPosition+10000).coerceAtMost(it.duration.coerceAtLeast(0)))} }
  playerAction("Audio",1.1f){chooseTrack(androidx.media3.common.C.TRACK_TYPE_AUDIO)}
  playerAction("Subtitles",1.3f){chooseTrack(androidx.media3.common.C.TRACK_TYPE_TEXT)}
  playerAction("▣",1f){view.resizeMode=(view.resizeMode+1)%5;Toast.makeText(this,"Aspect ratio changed",Toast.LENGTH_SHORT).show()}
  playerAction("⛶",1f){window.decorView.systemUiVisibility=5894;controls.visibility=View.GONE}
  footer.addView(actions,LinearLayout.LayoutParams(-1,dp(48)).apply { leftMargin=dp(8);rightMargin=dp(8) })
  controls.addView(footer,LinearLayout.LayoutParams(-1,-2))
  stage.addView(controls,FrameLayout.LayoutParams(-1,-1))
  val controlsHandler=android.os.Handler(mainLooper)
  val hideControls=Runnable { if(player?.isPlaying==true) controls.visibility=View.GONE }
  fun revealControls() { controls.visibility=View.VISIBLE;window.decorView.systemUiVisibility=5894;controlsHandler.removeCallbacks(hideControls);controlsHandler.postDelayed(hideControls,3000) }
  stage.setOnClickListener { if(controls.visibility==View.VISIBLE){controls.visibility=View.GONE;window.decorView.systemUiVisibility=5894}else revealControls() }
  player?.release()
  playingKey=if(section=="live") null else itemKey(item)
  player=ExoPlayer.Builder(this).build().also { ep ->
   view.player=ep;ep.setMediaItem(MediaItem.fromUri(item.url));playingKey?.let { key -> ep.seekTo(prefs.getLong("resume:"+key,0)) };ep.prepare();ep.playWhenReady=true
   ep.addListener(object:androidx.media3.common.Player.Listener {
    override fun onIsPlayingChanged(isPlaying:Boolean) { toggle.text=if(isPlaying) "⏸" else "▶";if(isPlaying) revealControls() }
   })
  }
  seek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
   override fun onProgressChanged(bar:SeekBar?,progress:Int,fromUser:Boolean) { if(fromUser) player?.let{val d=it.duration;if(d>0)it.seekTo(d*progress/1000)} }
   override fun onStartTrackingTouch(bar:SeekBar?) { controlsHandler.removeCallbacks(hideControls) }
   override fun onStopTrackingTouch(bar:SeekBar?) { revealControls() }
  })
  fun formatDuration(ms:Long):String {
   val totalSeconds=ms.coerceAtLeast(0)/1000
   return "%02d:%02d".format(java.util.Locale.US,totalSeconds/60,totalSeconds%60)
  }
  val update=object:Runnable {
   override fun run() {
    val ep=player
    if(ep!=null && view.isAttachedToWindow) {
     val durationMs=ep.duration.coerceAtLeast(0)
     val positionMs=ep.currentPosition.coerceAtLeast(0)
     seek.progress=if(durationMs>0) ((positionMs*1000/durationMs).toInt()) else 0
     elapsed.text=formatDuration(positionMs)
     duration.text=formatDuration(durationMs)
     controlsHandler.postDelayed(this,1000)
    }
   }
  }
  controlsHandler.post(update);revealControls()
 }
 override fun onStop(){extraPlayers.forEach{it.pause()};refreshHandler.removeCallbacks(refreshTick);savePosition();super.onStop();player?.pause()}
 override fun onDestroy(){closeMulti();savePosition();player?.release();worker.shutdown();refreshWorker.shutdown();images.shutdownNow();super.onDestroy()}
}
