package com.sonora.qobuz

import android.content.Context
import android.os.SystemClock
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sonora.data.Track
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal class QobuzStreamUrl(val url: HttpUrl, val formatId: Int, val sampleRateHz: Int,
    val bitsPerSample: Int, val durationMs: Long)

internal val transport = OkHttpClient.Builder().readTimeout(15, TimeUnit.SECONDS)
    .followRedirects(false).retryOnConnectionFailure(false).build()

internal class QobuzApiClient private constructor(val account: AccountPreferences) {
    companion object {
        private var shared: QobuzApiClient? = null
        @Synchronized fun get(context: Context) = shared ?: QobuzApiClient(AccountPreferences(context.applicationContext)).also { shared = it }
        private fun md5(value: String) = MessageDigest.getInstance("MD5").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
        fun signature(format: Int, track: Long, seconds: Long, secret: String) =
            md5("trackgetFileUrlformat_id" + format + "intentstreamtrack_id" + track + seconds + secret)
    }
    private val urls = android.util.LruCache<Pair<Long, Int>, Pair<Long,QobuzStreamUrl>>(32)
    private fun request(path: String, args: Map<String,String>, login: FormBody? = null, appId: String = account.appId): JsonObject {
        val url = "https://www.qobuz.com/api.json/0.2/$path".toHttpUrl().newBuilder()
        args.forEach { (k,v) -> url.addQueryParameter(k,v) }
        val builder = Request.Builder().url(url.build()).header("X-App-Id",appId)
        val token = account.token
        if (login != null) builder.post(login) else {
            check(token.isNotBlank())
            builder.header("X-User-Auth-Token",token)
        }
        return transport.newCall(builder.build()).execute().use { response ->
            if (response.code == 401 && login == null && token == account.token) logout(true)
            if (!response.isSuccessful) throw IOException("Qobuz HTTP "+response.code)
            JsonParser.parseReader(response.body.charStream()).asJsonObject
        }
    }
    fun login(email: String, password: String, appId: String, key: String) {
        val form = FormBody.Builder().add("email",email.trim()).add("password",md5(password)).build()
        val json = request("user/login",emptyMap(),form,appId)
        val user = json.getAsJsonObject("user")
        val tier = user.get("credential")?.takeIf { it.isJsonObject }?.asJsonObject?.get("label")?.asString.orEmpty()
        synchronized(this) {
            urls.evictAll()
            account.save(appId,key,json["user_auth_token"].asString,user["id"].asString,user["display_name"]?.asString ?: "Qobuz",tier)
        }
    }
    @Synchronized fun logout(expired: Boolean = false) { account.clear(expired); urls.evictAll() }
    fun search(query: String, isrc: Boolean = false): List<Track> {
        val result = request("track/search",mapOf("query" to query.trim(), "limit" to "20"))
        return result.getAsJsonObject("tracks").getAsJsonArray("items").mapNotNull {
            val item = it.asJsonObject
            if (isrc && !query.equals(item["isrc"]?.asString,true)) return@mapNotNull null
            val id = item["id"].asLong
            Track("qobuz:$id","qobuz://track/$id",item["title"].asString,
                item.getAsJsonObject("performer")?.get("name")?.asString.orEmpty(),
                item.getAsJsonObject("album")?.get("title")?.asString.orEmpty(),
                item["duration"].asLong*1000,"audio/flac",null)
        }
    }
    fun resolve(id: Long, quality: QobuzQualityTier, refresh: Boolean): QobuzStreamUrl {
        val format = quality.formatId
        val token = account.token
        check(id>0 && token.isNotBlank())
        val cacheKey = id to format
        if (!refresh) urls.get(cacheKey)?.let { if (it.first > SystemClock.elapsedRealtime()) return it.second }
        val ts = System.currentTimeMillis()/1000
        val json = request("track/getFileUrl",mapOf("track_id" to id.toString(),"format_id" to format.toString(),
            "intent" to "stream", "request_ts" to ts.toString(), "request_sig" to signature(format,id,ts,account.secret)))
        val url = json["url"].asString.toHttpUrl()
        check(url.isHttps && json["format_id"].asInt == format && json["sample"]?.asBoolean != true)
        val rate = json["sampling_rate"].asDouble
        val stream = QobuzStreamUrl(url,format, (if(rate<1000) rate*1000 else rate).toInt(),json["bit_depth"].asInt,json["duration"].asLong*1000)
        synchronized(this) {
            check(account.token == token)
            urls.put(cacheKey, SystemClock.elapsedRealtime()+3_000_000L to stream)
        }
        return stream
    }
}
