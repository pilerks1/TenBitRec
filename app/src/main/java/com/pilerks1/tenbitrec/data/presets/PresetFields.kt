package com.pilerks1.tenbitrec.data.presets

import android.util.Range
import com.pilerks1.tenbitrec.camera.model.StorageIdentified
import com.pilerks1.tenbitrec.camera.model.fromStorageId
import com.pilerks1.tenbitrec.data.storage.nullable
import com.pilerks1.tenbitrec.data.storage.putNullable
import org.json.JSONObject

/** One JSON object of a preset document; failed reads take defaults and record their dotted names. */
internal class PresetFields(private val json: JSONObject, private val path: String, val replaced: MutableList<String>) {

    /** A missing key, wrong type, unknown identifier, or failed check takes [default]. */
    fun <T> field(key: String, default: T, read: JSONObject.(String) -> T): T = group(key, default) { read(key) }

    /** Reads linked values together; any failure replaces them all with [default]. */
    fun <T> group(name: String, default: T, read: JSONObject.() -> T): T = try {
        json.read()
    } catch (_: Exception) {
        replaced += path + name
        default
    }

    /** A missing object is named once; its fields then take defaults without being named again. */
    fun section(key: String): PresetFields {
        val child = json.optJSONObject(key) ?: return PresetFields(JSONObject(), "", mutableListOf())
            .also { replaced += path + key }
        return PresetFields(child, "$path$key.", replaced)
    }
}

internal inline fun <reified T> JSONObject.storageId(key: String): T where T : Enum<T>, T : StorageIdentified =
    requireNotNull(fromStorageId<T>(getString(key)))

internal fun JSONObject.putRange(key: String, range: Range<Int>?) =
    putNullable(key, range?.let { JSONObject().put("lower", it.lower).put("upper", it.upper) })

/** A positive range, or null. */
internal fun JSONObject.range(key: String): Range<Int>? =
    nullable(key, JSONObject::getJSONObject)?.let { Range(it.getInt("lower"), it.getInt("upper")) }
        ?.also { require(it.lower > 0) }
