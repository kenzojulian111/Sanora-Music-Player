package com.sonora.ui.nowplaying

import android.content.res.AssetManager
import android.media.AudioDeviceInfo
import com.sonora.audio.HardwareProfile
import com.sonora.core.audio.Equalizer
import com.sonora.core.audio.Filter
import com.sonora.core.audio.Measurement
import com.sonora.core.audio.Shape
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class AutoEqModel(
    val id: Int, val brand: String, val name: String, val source: String, val bundled: Equalizer?,
) {
    fun resultUrl(revision: String, suffix: String): String {
        val parts = source.split('/') + name + (name + suffix)
        val path = parts.joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        return "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/$revision/results/$path"
    }
}

/** The index is local. Only a user selecting a non-bundled preset or raw curve uses the network. */
internal class AutoEqIndex private constructor(
    val revision: String, val models: List<AutoEqModel>, val brands: Map<String, Int>,
) {
    fun suggestion(profile: HardwareProfile?): AutoEqModel? {
        if (profile?.connected != true) return null
        when (profile.deviceType) {
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> Unit
            else -> return null
        }
        val descriptor = profile.productName.trim().ifEmpty { return null }
        // Reject ambiguous matches. No fuzzy substring, inferred brand or analog-port identification.
        return models.singleOrNull { model ->
            model.name.equals(descriptor, true) ||
                model.name.removePrefix(model.brand + " ").equals(descriptor, true)
        }
    }

    companion object {
        // Reuse the parsed index across tabs, without retaining the catalogue after memory pressure.
        private var cached = WeakReference<AutoEqIndex>(null)

        @Synchronized fun read(assets: AssetManager): AutoEqIndex = cached.get()
            ?: parse(assets.open("autoeq/index.json").bufferedReader().use { it.readText() })
                .also { cached = WeakReference(it) }

        fun parse(text: String): AutoEqIndex {
            val json = JSONObject(text)
            require(json.getInt("schema") == 1)
            val revision = json.getString("revision")
            require(Regex("[0-9a-f]{40}").matches(revision))
            val sources = json.getJSONArray("sources")
            val grouped = json.getJSONObject("brands")
            val brands = linkedMapOf<String, Int>()
            val models = ArrayList<AutoEqModel>()
            // Stable order across JSON implementations, also used by revision-scoped cache keys.
            for (brand in grouped.keys().asSequence().sortedWith(String.CASE_INSENSITIVE_ORDER.thenBy { it })) {
                val rows = grouped.getJSONArray(brand)
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONArray(i)
                    val name = row.getString(0)
                    val source = sources.getString(row.getInt(1))
                    val preset = if (row.length() == 3) bundled(row.getJSONArray(2)) else null
                    require(name.isNotBlank() && row.length() in 2..3)
                    models += AutoEqModel(models.size, brand, name, source, preset)
                }
                brands[brand] = rows.length()
            }
            require(models.isNotEmpty())
            return AutoEqIndex(revision, models, brands)
        }

        private fun bundled(data: JSONArray): Equalizer {
            require(data.length() in 2..16)
            return Equalizer((1 until data.length()).map { index ->
                val row = data.getJSONArray(index)
                require(row.length() == 4)
                val shape = when (row.getString(0)) {
                    "PK" -> Shape.PK
                    "LSC" -> Shape.LSC
                    "HSC" -> Shape.HSC
                    else -> error("Unknown AutoEq band type")
                }
                Filter(shape, row.getDouble(1), row.getDouble(2), row.getDouble(3))
            }, data.getDouble(0))
        }
    }
}

private fun downloadResult(url: String, limit: Int): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 5_000
        connection.readTimeout = 10_000
        connection.instanceFollowRedirects = false
        if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("AutoEq download failed")
        return connection.inputStream.bufferedReader().use { reader ->
            val buffer = CharArray(4096)
            buildString {
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    require(length + count <= limit)
                    append(buffer, 0, count)
                }
            }
        }
    } finally { connection.disconnect() }
}

/** Call from IO. Validate before an atomic write so incomplete downloads cannot poison the cache. */
internal class AutoEqFiles(
    filesDir: File, private val index: AutoEqIndex,
    private val fetch: (String, Int) -> String = ::downloadResult,
) {
    private val directory = File(filesDir, "autoeq/" + index.revision)

    fun preset(model: AutoEqModel): Equalizer = model.bundled
        ?: result(model, " ParametricEQ.txt", 8_192) { raw ->
            require(raw.startsWith("Preamp:"))
            Equalizer.parse(raw).also { require(it.filters.isNotEmpty()) }
        }

    fun measurement(model: AutoEqModel): Measurement = result(model, ".csv", 512 * 1024) { raw ->
        val rows = raw.lineSequence().iterator()
        val header = rows.next().split(',')
        val hz = header.indexOf("frequency")
        val db = header.indexOf("raw")
        require(hz >= 0 && db >= 0)
        val table = buildString {
            appendLine("Hz,dB")
            for (row in rows) if (row.isNotBlank()) {
                val fields = row.split(',')
                append(fields[hz]).append(',').appendLine(fields[db])
            }
        }
        Measurement.parse(model.name + ".csv", table).copy(metadata = mapOf(
            "brand" to model.brand, "model" to model.name, "source" to model.source,
        ))
    }

    private fun <T> result(model: AutoEqModel, suffix: String, limit: Int, parse: (String) -> T): T {
        require(index.models[model.id] === model)
        val file = File(directory, model.id.toString() + suffix)
        if (file.isFile && file.length() in 1L..limit.toLong()) {
            try { return parse(file.readText()) } catch (_: Exception) { /* Refresh corrupt cache. */ }
        }
        val text = fetch(model.resultUrl(index.revision, suffix), limit)
        require(text.length in 1..limit)
        val parsed = parse(text)
        try {
            directory.mkdirs()
            val temp = File.createTempFile("preset-", ".part", directory)
            try {
                temp.writeText(text)
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally { temp.delete() }
        } catch (_: IOException) { /* A full cache must not prevent preview. */ }
        return parsed
    }
}
