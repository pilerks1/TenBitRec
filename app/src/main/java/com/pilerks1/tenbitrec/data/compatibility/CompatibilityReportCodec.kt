package com.pilerks1.tenbitrec.data.compatibility

import com.pilerks1.tenbitrec.camera.model.ChromaLocation
import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import com.pilerks1.tenbitrec.camera.model.StabilizationMode
import com.pilerks1.tenbitrec.camera.model.fromStorageId
import com.pilerks1.tenbitrec.data.storage.nullable
import com.pilerks1.tenbitrec.data.storage.objects
import com.pilerks1.tenbitrec.data.storage.putNullable
import com.pilerks1.tenbitrec.data.storage.strings
import org.json.JSONArray
import org.json.JSONObject

/** The feature owns the document format; storage only owns atomic file operations. */
internal object CompatibilityReportCodec {
    private const val SCHEMA_VERSION = 1

    fun encode(report: CompatibilityReport): String = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("environment", report.environment)
        put("cameraId", report.cameraId)
        put("startedAt", report.startedAt)
        putNullable("completedAt", report.completedAt)
        put("total", report.total)
        put("videoCodecs", JSONArray(report.videoCodecs))
        put("colors", JSONArray(report.colors.map { color -> JSONObject().apply {
            put("encoding", color.encoding); put("depth", color.depth); put("label", color.label)
        } }))
        put("cameraX", tables(report.cameraX))
        put("camera2", tables(report.camera2))
        put("raw", tables(report.raw))
        put("gpu", tables(report.gpu))
        put("isRawSupported", report.isRawSupported)
        put("photoChecks", JSONArray(report.photoChecks.map { check -> JSONObject().apply {
            put("encoding", check.encoding.storageId)
            putNullable("chromaLocation", check.chromaLocation?.code)
            putNullable("failure", check.failure)
        } }))
        put("combinations", JSONArray(report.combinations.map { result -> JSONObject().apply {
            val config = result.configuration
            put("configuration", JSONObject().apply {
                put("aspectRatio", config.aspectRatio); putNullable("codec", config.codec)
                put("stabilization", config.stabilization); put("resolution", config.resolution)
                put("encoding", config.encoding); put("depth", config.depth); put("fps", config.fps)
            })
            put("status", result.status.name); put("boostStatus", result.boostStatus.name)
            put("stabilizationMode", result.stabilizationMode.storageId)
        } }))
    }.toString()

    fun decode(json: String): CompatibilityReport {
        val root = JSONObject(json)
        require(root.getInt("schemaVersion") == SCHEMA_VERSION)
        return CompatibilityReport(
            environment = root.getString("environment"), cameraId = root.getString("cameraId"),
            startedAt = root.getLong("startedAt"),
            completedAt = root.nullable("completedAt", JSONObject::getLong),
            total = root.getInt("total"), videoCodecs = root.getJSONArray("videoCodecs").strings(),
            colors = root.getJSONArray("colors").objects().map {
                CompatibilityColor(it.getString("encoding"), it.getInt("depth"), it.getString("label"))
            },
            cameraX = readTables(root.getJSONArray("cameraX")),
            camera2 = readTables(root.getJSONArray("camera2")),
            raw = readTables(root.getJSONArray("raw")),
            photoChecks = root.getJSONArray("photoChecks").objects().mapNotNull(::readPhotoCheck),
            gpu = readTables(root.getJSONArray("gpu")),
            isRawSupported = root.getBoolean("isRawSupported"),
            combinations = root.getJSONArray("combinations").objects().map { item ->
                val config = item.getJSONObject("configuration")
                CompatibilityCombination(
                    CompatibilityConfiguration(
                        config.getString("aspectRatio"),
                        config.nullable("codec", JSONObject::getString),
                        config.getBoolean("stabilization"), config.getString("resolution"),
                        config.getString("encoding"), config.getInt("depth"), config.getInt("fps")
                    ),
                    CompatibilityStatus.valueOf(item.getString("status")),
                    CompatibilityStatus.valueOf(item.getString("boostStatus")),
                    // Absent only in reports from older scan rules, which the environment key marks outdated.
                    fromStorageId<StabilizationMode>(item.optString("stabilizationMode")) ?: StabilizationMode.OFF
                )
            }
        )
    }

    private fun readPhotoCheck(item: JSONObject): PhotoOutputCheck? {
        val encoding = fromStorageId<PhotoEncoding>(item.getString("encoding")) ?: return null
        val location = item.nullable("chromaLocation", JSONObject::getInt)
        return PhotoOutputCheck(encoding, ChromaLocation.entries.firstOrNull { it.code == location },
            item.nullable("failure", JSONObject::getString))
    }

    private fun tables(tables: List<CompatibilityTable>) = JSONArray(tables.map { table -> JSONObject().apply {
        put("title", table.title); put("columns", JSONArray(table.columns))
        put("rows", JSONArray(table.rows.map { JSONArray(it) }))
    } })

    private fun readTables(array: JSONArray) = array.objects().map { table ->
        val rows = table.getJSONArray("rows")
        CompatibilityTable(table.getString("title"), table.getJSONArray("columns").strings(),
            (0 until rows.length()).map { rows.getJSONArray(it).strings() }).also { result ->
            require(result.columns.isNotEmpty() && result.rows.all { it.size == result.columns.size })
        }
    }

}
