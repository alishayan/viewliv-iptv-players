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
 private val terracotta = Color.rgb(185,79,45)
 private fun dp(n:Int) = (n*resources.displayMetrics.density).toInt()
 private fun shape(color:Int, radius:Int=14) = GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat() }
 private val ivory = Color.rgb(245,235,221)
 private val navy = Color.rgb(16,43,54)
 override fun onCreate(state: Bundle?) {
  super.onCreate(state)
  store = CatalogStore(this)
  root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20,20,20,20); setBackgroundColor(ivory) }
  setContentView(root)
  root.setOnApplyWindowInsetsListener { v, i -> v.setPadding(dp(16)+i.systemWindowInsetLeft,dp(12)+i.systemWindowInsetTop,dp(16)+i.systemWindowInsetRight,dp(12)+i.systemWindowInsetBottom); i }
  window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
  root.requestApplyInsets()
  login()
 }
 private fun button(label: String, action: () -> Unit) = Button(this).apply { text=label; isAllCaps=false; setTextColor(Color.WHITE); background=shape(terracotta); minHeight=dp(48); layoutParams=LinearLayout.LayoutParams(-2,-2).apply { setMargins(dp(3),dp(5),dp(3),dp(5)) }; setOnClickListener { action() } }
 private fun field(hintText: String) = EditText(this).apply { hint=hintText; setSingleLine(true); setTextColor(navy); setPadding(dp(14),dp(12),dp(14),dp(12)); background=shape(Color.WHITE); root.addView(this,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) }) }
 private fun label(value: String) = TextView(this).apply { text=value; textSize=24f; setTextColor(navy); setTypeface(null,android.graphics.Typeface.BOLD); setPadding(0,dp(8),0,dp(12)); root.addView(this) }
 private fun login() {
  player?.release(); player=null; root.removeAllViews()
  label("ViewLiv")
  label("Welcome to your entertainment")
  val name=field("Profile name")
  val server=field("Server URL or M3U URL")
  val user=field("Username")
  val pass=field("Password").apply { inputType=129 }
  val status=label("")
  fun connect(m3u:Boolean) {
   val p=name.text.toString().trim(); val address=server.text.toString().trim(); val u=user.text.toString(); val pw=pass.text.toString()
   if(p.isEmpty() || address.isEmpty()) { status.text="Enter profile and URL"; return }
   profile=p; serverUrl=address; loginUser=u; loginPassword=pw; isM3u=m3u; status.text="Loading…"
   worker.execute {
    try {
     if(m3u) IptvSource().syncM3u(store,p,address)
     else IptvSource().syncXtream(store,p,address,u,pw,"live")
     runOnUiThread { section="live"; offset=0; browse() }
     if(!m3u) for(s in listOf("movies","series")) try { IptvSource().syncXtream(store,p,address,u,pw,s) } catch(_:Exception) {}
    } catch(_:Exception) { runOnUiThread { status.text="Connection failed. Check server and credentials." } }
   }
  }
  root.addView(button("Connect Xtream Codes"){connect(false)})
  root.addView(button("Import M3U URL"){connect(true)})
  root.addView(button("Open cached profile"){profile=name.text.toString().trim();offset=0;browse()})
 }
 private fun browse() {
  player?.release();player=null;root.removeAllViews()
  label("ViewLiv • "+profile)
  val nav=LinearLayout(this)
  for(s in listOf("live","movies","series")) nav.addView(button(s.replaceFirstChar{it.uppercase()}){section=s;offset=0;browse()})
  root.addView(nav)
  val category=Spinner(this)
  root.addView(category)
  var categoryIds=listOf<String?>(null)
  var selectedCategory:String?=null
  category.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("All categories"))
  val search=field("Search by name")
  val list=ListView(this)
  root.addView(list,LinearLayout.LayoutParams(-1,0,1f))
  val p=profile;val s=section
  val items=ArrayList<CatalogItem>()
  val names=ArrayList<String>()
  val adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,names)
  list.adapter=adapter
  var loading=false; var ended=false; var generation=0
  fun load(reset:Boolean=false) {
   if(reset) { generation++; items.clear(); names.clear(); adapter.notifyDataSetChanged(); loading=false; ended=false }
   if(loading || ended) return
   loading=true
   val token=generation; val q=search.text.toString(); val start=items.size
   worker.execute {
    val batch=store.page(p,s,selectedCategory,q,start)
    runOnUiThread {
     if(token==generation && list.isAttachedToWindow) {
      items.addAll(batch); names.addAll(batch.map{it.name}); adapter.notifyDataSetChanged()
      loading=false; ended=batch.size<60
     }
    }
   }
  }
  list.setOnItemClickListener { _,_,position,_ -> val item=items[position]; if(item.url.isNotEmpty()) play(item) else openEpisodes(item) }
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
  category.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener {
   override fun onNothingSelected(parent:android.widget.AdapterView<*>?) {}
   override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long) { selectedCategory=categoryIds.getOrNull(position); load(true) }
  }
  if(!isM3u && serverUrl.isNotBlank()) worker.execute {
   val cats=runCatching { IptvSource().categories(serverUrl,loginUser,loginPassword,s) }.getOrDefault(emptyMap())
   runOnUiThread { if(category.isAttachedToWindow) { categoryIds=listOf<String?>(null)+cats.keys; category.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("All categories")+cats.values) } }
  }
  root.addView(button("Profiles"){login()})
  load()

 }
 private fun openEpisodes(item:CatalogItem) {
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
 }
 private fun play(item:CatalogItem) {
  root.removeAllViews();label(item.name)
  val view=PlayerView(this)
  root.addView(view,LinearLayout.LayoutParams(-1,0,1f))
  root.addView(button("Back"){browse()})
  player=ExoPlayer.Builder(this).build().also { view.player=it;it.setMediaItem(MediaItem.fromUri(item.url));it.prepare();it.playWhenReady=true }
 }
 override fun onStop(){super.onStop();player?.pause()}
 override fun onDestroy(){player?.release();worker.shutdown();super.onDestroy()}
}
