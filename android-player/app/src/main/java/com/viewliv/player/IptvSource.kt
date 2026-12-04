package com.viewliv.player

import android.util.JsonReader
import android.net.Uri
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class IptvSource {
    private fun <T> request(address: String, consume: (InputStream) -> T): T {
        val url = URL(address)
        require(url.protocol == "https" || url.protocol == "http") { "HTTP or HTTPS required" }
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 45000
        connection.instanceFollowRedirects = false
        try {
            check(connection.responseCode in 200..299) { "Provider request failed" }
            return connection.inputStream.buffered().use(consume)
        } finally { connection.disconnect() }
    }

    private fun api(server:String, user:String, password:String, action:String, id:String?=null): String {
        val b=Uri.parse(server.trimEnd('/')+"/player_api.php").buildUpon().appendQueryParameter("username",user).appendQueryParameter("password",password).appendQueryParameter("action",action)
        if(id!=null) b.appendQueryParameter("series_id",id)
        return b.build().toString()
    }
    fun shortEpg(server:String,user:String,password:String,channel:String): List<String> {
        val endpoint=Uri.parse(api(server,user,password,"get_short_epg")).buildUpon().appendQueryParameter("stream_id",channel).appendQueryParameter("limit","12").build().toString()
        return request(endpoint) { input ->
            val a=org.json.JSONObject(input.reader().readText()).optJSONArray("epg_listings") ?: org.json.JSONArray()
            fun decode(s:String):String = runCatching { String(android.util.Base64.decode(s,android.util.Base64.DEFAULT),Charsets.UTF_8) }.getOrDefault(s)
            (0 until a.length()).map { i ->
                val o=a.getJSONObject(i)
                o.optString("start")+" – "+o.optString("end")+"\n"+decode(o.optString("title"))+"\n"+decode(o.optString("description"))
            }
        }
    }
    data class Programme(val title:String,val description:String,val start:String,val end:String,val archive:Boolean,val minutes:Int)
    fun fullGuide(server:String,user:String,password:String,channel:String):List<Programme> {
        val endpoint=Uri.parse(api(server,user,password,"get_simple_data_table")).buildUpon().appendQueryParameter("stream_id",channel).build().toString()
        return request(endpoint) { input ->
            val a=org.json.JSONObject(input.reader().readText()).optJSONArray("epg_listings") ?: org.json.JSONArray()
            fun decode(s:String):String = runCatching { val d=String(android.util.Base64.decode(s,android.util.Base64.DEFAULT),Charsets.UTF_8);if(d.contains('\uFFFD') || d.any{it.isISOControl() && it!='\n' && it!='\r' && it!='\t'}) s else d }.getOrDefault(s)
            (0 until a.length()).mapNotNull { i ->
                val o=a.optJSONObject(i) ?: return@mapNotNull null
                val start=o.optString("start");val end=o.optString("end")
                val startTimestamp=o.optLong("start_timestamp",0)
                val stopTimestamp=o.optLong("stop_timestamp",o.optLong("end_timestamp",0))
                val duration=if(startTimestamp>0 && stopTimestamp>startTimestamp) ((stopTimestamp-startTimestamp)/60).toInt() else durationMinutes(start,end)
                val archive=o.optString("has_archive").equals("1",true) || o.optString("has_archive").equals("true",true) || o.optBoolean("has_archive") || o.optString("tv_archive").equals("1",true)
                Programme(decode(o.optString("title")),decode(o.optString("description")),start,end,archive,duration)
            }
        }
    }
    private fun durationMinutes(start:String,end:String):Int {
        val formats=listOf("yyyy-MM-dd HH:mm:ss","yyyy-MM-dd HH:mm","yyyy-MM-dd'T'HH:mm:ss")
        for(pattern in formats) runCatching {
            val format=java.text.SimpleDateFormat(pattern,java.util.Locale.US).apply { isLenient=false }
            val from=format.parse(start)?.time ?: return@runCatching
            val to=format.parse(end)?.time ?: return@runCatching
            if(to>from) return ((to-from)/60000L).toInt()
        }
        return 0
    }
    fun archiveUrl(server:String,user:String,password:String,channel:String,programme:Programme):String {
        require(programme.archive && programme.minutes in 1..1440)
        val stamp=archiveTimestamp(programme.start) ?: error("Invalid archive start time")
        return server.trimEnd('/')+"/timeshift/"+Uri.encode(user)+"/"+Uri.encode(password)+"/"+programme.minutes+"/"+stamp+"/"+Uri.encode(channel)+".m3u8"
    }
    private fun archiveTimestamp(value:String):String? {
        val formats=listOf("yyyy-MM-dd HH:mm:ss","yyyy-MM-dd HH:mm","yyyy-MM-dd'T'HH:mm:ssXXX","yyyy-MM-dd'T'HH:mm:ssX")
        for(pattern in formats) {
            val date=runCatching { java.text.SimpleDateFormat(pattern,java.util.Locale.US).apply { isLenient=false }.parse(value) }.getOrNull()
            if(date!=null) return java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm",java.util.Locale.US).format(date)
        }
        return null
    }
    fun categories(server:String,user:String,password:String,section:String): Map<String,String> {
        val action=when(section) {"live"->"get_live_categories";"movies"->"get_vod_categories";else->"get_series_categories"}
        return request(api(server,user,password,action)) { input ->
            val a=org.json.JSONArray(input.reader().readText())
            (0 until a.length()).associate { i -> val o=a.getJSONObject(i); o.getString("category_id") to o.optString("category_name") }
        }
    }
    fun episodes(server:String,user:String,password:String,id:String): List<CatalogItem> {
        return request(api(server,user,password,"get_series_info",id)) { input ->
            val obj=org.json.JSONObject(input.reader().readText()).getJSONObject("episodes")
            val result=mutableListOf<CatalogItem>()
            for(season in obj.keys().asSequence().sortedBy { it.toIntOrNull() ?: 0 }) {
                val a=obj.getJSONArray(season)
                for(i in 0 until a.length()) {
                    val e=a.getJSONObject(i); val eid=e.getString("id"); val ext=e.optString("container_extension","mp4")
                    val url=server.trimEnd('/')+"/series/"+Uri.encode(user)+"/"+Uri.encode(password)+"/"+Uri.encode(eid)+"."+Uri.encode(ext)
                    result.add(CatalogItem(eid,"S"+season+" E"+e.optString("episode_num")+" • "+e.optString("title"),season,url,e.optJSONObject("info")?.optString("movie_image").orEmpty()))
                }
            }
            result
        }
    }

    fun syncXtream(store: CatalogStore, profile: String, server: String, username: String, password: String, section: String) {
        val action = when(section) { "live" -> "get_live_streams"; "movies" -> "get_vod_streams"; "series" -> "get_series"; else -> error("Unknown section") }
        val base = server.trimEnd('/')
        val endpoint = Uri.parse("$base/player_api.php").buildUpon().appendQueryParameter("username",username).appendQueryParameter("password",password).appendQueryParameter("action",action).build().toString()
        request(endpoint) { input ->
            JsonReader(input.reader(Charsets.UTF_8)).use { reader ->
                store.replace(profile,section,sequence {
                    reader.beginArray()
                    while(reader.hasNext()) {
                        var id = ""; var name = ""; var category = ""; var logo = ""; var extension = "mp4"
                        reader.beginObject()
                        while(reader.hasNext()) {
                            val key = reader.nextName()
                            if(reader.peek() == android.util.JsonToken.NULL) { reader.nextNull(); continue }
                            if(reader.peek() !in listOf(android.util.JsonToken.STRING,android.util.JsonToken.NUMBER)) { reader.skipValue(); continue }
                            val value = reader.nextString()
                            when(key) {
                                "stream_id","series_id" -> id = value
                                "name" -> name = value
                                "category_id" -> category = value
                                "stream_icon","cover" -> logo = value
                                "container_extension" -> extension = value
                            }
                        }
                        reader.endObject()
                        if(id.isNotBlank() && name.isNotBlank()) {
                            val path = when(section) { "live" -> "live"; "movies" -> "movie"; else -> "" }
                            val playback = if(path.isEmpty()) "" else "$base/$path/${Uri.encode(username)}/${Uri.encode(password)}/${Uri.encode(id)}.${if(section=="live") "m3u8" else Uri.encode(extension)}"
                            yield(CatalogItem(id,name,category,playback,logo))
                        }
                    }
                    reader.endArray()
                    check(reader.peek() == android.util.JsonToken.END_DOCUMENT)
                })
            }
        }
    }

    fun syncM3u(store: CatalogStore, profile: String, address: String) {
        request(address) { input ->
            input.bufferedReader().use { reader ->
                val first = reader.readLine()?.removePrefix("\uFEFF")?.trim().orEmpty()
                require(first.startsWith("#EXTM3U")) { "Invalid playlist" }
                store.replace(profile,"live",sequence {
                    var name = ""; var group = ""; var logo = ""
                    val attr = Regex("""([\w-]+)="([^"]*)"""")
                    for(line in reader.lineSequence()) {
                        val value = line.trim()
                        if(value.startsWith("#EXTINF:")) {
                            val fields = attr.findAll(value).associate { it.groupValues[1] to it.groupValues[2] }
                            name = value.substringAfterLast(',').trim()
                            group = fields["group-title"].orEmpty()
                            logo = fields["tvg-logo"].orEmpty()
                        } else if((value.startsWith("https://", true) || value.startsWith("http://", true)) && name.isNotBlank()) {
                            val id = java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
                            yield(CatalogItem(id,name,group,value,logo))
                            name = ""; group = ""; logo = ""
                        }
                    }
                })
            }
        }
    }
}
