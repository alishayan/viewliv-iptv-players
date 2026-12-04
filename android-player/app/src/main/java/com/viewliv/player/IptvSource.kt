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
