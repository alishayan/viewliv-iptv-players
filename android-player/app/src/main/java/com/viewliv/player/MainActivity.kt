package com.viewliv.player
import android.app.Activity
import android.os.Bundle
import android.widget.*
import android.graphics.Color
import android.view.ViewGroup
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
 private var offset = 0
 private val ivory = Color.rgb(245,235,221)
 private val navy = Color.rgb(16,43,54)
 override fun onCreate(state: Bundle?) {
  super.onCreate(state)
  store = CatalogStore(this)
  root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20,20,20,20); setBackgroundColor(ivory) }
  setContentView(root)
  login()
 }
 private fun button(label: String, action: () -> Unit) = Button(this).apply { text=label; setOnClickListener { action() } }
 private fun field(hintText: String) = EditText(this).apply { hint=hintText; setSingleLine(true); root.addView(this) }
 private fun label(value: String) = TextView(this).apply { text=value; textSize=20f; setTextColor(navy); root.addView(this) }
 private fun login() {
  player?.release(); player=null; root.removeAllViews()
  label("ViewLiv • IPTV Player")
  val name=field("Profile name")
  val server=field("Server URL or M3U URL")
  val user=field("Username")
  val pass=field("Password").apply { inputType=129 }
  val status=label("")
  fun connect(m3u:Boolean) {
   val p=name.text.toString().trim(); val address=server.text.toString().trim(); val u=user.text.toString(); val pw=pass.text.toString()
   if(p.isEmpty() || address.isEmpty()) { status.text="Enter profile and URL"; return }
   profile=p; status.text="Loading…"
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
  val search=field("Search by name")
  val list=ListView(this)
  root.addView(list,LinearLayout.LayoutParams(-1,0,1f))
  val p=profile;val s=section;val start=offset
  fun load() {
   val q=search.text.toString()
   worker.execute {
    val items=store.page(p,s,null,q,start)
    runOnUiThread {
     list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,items.map{it.name})
     list.setOnItemClickListener { _,_,position,_ -> val item=items[position];if(item.url.isNotEmpty()) play(item) else Toast.makeText(this,"Episodes not implemented yet",Toast.LENGTH_SHORT).show() }
    }
   }
  }
  root.addView(button("Search / Refresh"){load()})
  val paging=LinearLayout(this)
  paging.addView(button("Previous"){offset=(offset-60).coerceAtLeast(0);browse()})
  paging.addView(button("Next"){offset+=60;browse()})
  paging.addView(button("Profiles"){login()})
  root.addView(paging);load()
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
