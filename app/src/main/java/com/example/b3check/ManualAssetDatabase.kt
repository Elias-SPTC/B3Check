package com.example.b3check

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

class ManualAssetDatabase(context: Context) : SQLiteOpenHelper(context, "assets.db", null, 7), AssetDataSource {
    private val gson = Gson()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE assets (
                ticker TEXT PRIMARY KEY,
                type TEXT,
                json TEXT
            )
        """.trimIndent())
        db.execSQL("CREATE TABLE settings (s_key TEXT PRIMARY KEY, s_value TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        // Preserva os dados do usuário durante a migração: nunca usa DROP TABLE.
        // Novas tabelas/colunas devem ser adicionadas de forma incremental (ALTER TABLE / CREATE IF NOT EXISTS).
        db.execSQL("CREATE TABLE IF NOT EXISTS assets (ticker TEXT PRIMARY KEY, type TEXT, json TEXT)")
        if (old < 7) {
            db.execSQL("CREATE TABLE IF NOT EXISTS settings (s_key TEXT PRIMARY KEY, s_value TEXT)")
        }
    }

    override fun getSettings(key: String): String {
        readableDatabase.query("settings", arrayOf("s_value"), "s_key=?", arrayOf(key), null, null, null).use {
            return if (it.moveToFirst()) it.getString(0) ?: "" else ""
        }
    }

    override fun saveSettings(key: String, value: String) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("s_key", key)
            put("s_value", value)
        }
        db.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun safeAsset(it: AssetData): AssetData {
        // Garantindo que as listas e mapas não sejam nulos após a desserialização do Gson
        if (it.pros == null) it.pros = emptyList()
        if (it.cons == null) it.cons = emptyList()
        if (it.neutros == null) it.neutros = emptyList()
        if (it.fieldSources == null) it.fieldSources = emptyMap()
        if (it.qualitativeInsights == null) it.qualitativeInsights = emptyMap()
        return it
    }

    override fun saveAsset(asset: AssetData) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("ticker", asset.ticker)
            put("type", when(asset) {
                is AssetData.Stock -> "STOCK"
                is AssetData.Fii -> "FII"
                is AssetData.Etf -> "ETF"
                is AssetData.Bdr -> "BDR"
            })
            put("json", gson.toJson(asset))
        }
        db.insertWithOnConflict("assets", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun getAsset(ticker: String): AssetData? {
        val db = readableDatabase
        val cursor = db.query("assets", null, "ticker=?", arrayOf(ticker), null, null, null)
        return cursor.use {
            if (it.moveToFirst()) {
                val type = it.getString(it.getColumnIndexOrThrow("type"))
                val json = it.getString(it.getColumnIndexOrThrow("json"))
                val raw = when(type) {
                    "STOCK" -> gson.fromJson(json, AssetData.Stock::class.java)
                    "FII" -> gson.fromJson(json, AssetData.Fii::class.java)
                    "ETF" -> gson.fromJson(json, AssetData.Etf::class.java)
                    "BDR" -> gson.fromJson(json, AssetData.Bdr::class.java)
                    else -> null
                }
                raw?.let { safeAsset(it) }
            } else null
        }
    }

    override fun deleteAsset(ticker: String) {
        writableDatabase.delete("assets", "ticker=?", arrayOf(ticker))
    }

    override fun getAllAssets(): List<AssetData> {
        val list = mutableListOf<AssetData>()
        val db = readableDatabase
        val cursor = db.query("assets", null, null, null, null, null, "ticker ASC")
        cursor.use {
            while (it.moveToNext()) {
                val type = it.getString(it.getColumnIndexOrThrow("type"))
                val json = it.getString(it.getColumnIndexOrThrow("json"))
                val raw = when(type) {
                    "STOCK" -> gson.fromJson(json, AssetData.Stock::class.java)
                    "FII" -> gson.fromJson(json, AssetData.Fii::class.java)
                    "ETF" -> gson.fromJson(json, AssetData.Etf::class.java)
                    "BDR" -> gson.fromJson(json, AssetData.Bdr::class.java)
                    else -> null
                }
                raw?.let { list.add(safeAsset(it)) }
            }
        }
        return list
    }

    override fun exportBackup(): String {
        val all = getAllAssets()
        val backupList = all.map { asset ->
            val type = when (asset) {
                is AssetData.Stock -> "STOCK"
                is AssetData.Fii -> "FII"
                is AssetData.Etf -> "ETF"
                is AssetData.Bdr -> "BDR"
            }
            mapOf("type" to type, "json" to gson.toJson(asset))
        }
        val root = mapOf(
            "version" to 2,
            "assets" to backupList,
            "settings" to readAllSettings()
        )
        return gson.toJson(root)
    }

    private fun readAllSettings(): Map<String, String> {
        val map = mutableMapOf<String, String>()
        readableDatabase.query("settings", arrayOf("s_key", "s_value"), null, null, null, null, null).use {
            while (it.moveToNext()) {
                map[it.getString(0)] = it.getString(1) ?: ""
            }
        }
        return map
    }

    override fun importBackup(json: String, force: Boolean): Boolean {
        return try {
            val trimmed = json.trim()
            val element = gson.fromJson(trimmed, JsonElement::class.java)
            val assetsArray: JsonArray
            val settingsObj: JsonObject?
            when (element) {
                is JsonObject -> {
                    assetsArray = element.get("assets") as? JsonArray ?: JsonArray()
                    settingsObj = element.get("settings") as? JsonObject
                }
                is JsonArray -> {
                    assetsArray = element
                    settingsObj = null
                }
                else -> {
                    assetsArray = JsonArray()
                    settingsObj = null
                }
            }

            val items = mutableListOf<Map<String, String>>()
            assetsArray.forEach { element ->
                val obj = element.asJsonObject
                val item = mutableMapOf<String, String>()
                obj.entrySet().forEach { (k, v) -> item[k] = v.asString }
                items.add(item)
            }

            val db = writableDatabase
            db.beginTransaction()
            try {
                if (force) {
                    db.delete("assets", null, null)
                    db.delete("settings", null, null)
                }
                items.forEach { item ->
                    val type = item["type"]
                    val jsonData = item["json"]
                    val imported = when (type) {
                        "STOCK" -> gson.fromJson(jsonData, AssetData.Stock::class.java)
                        "FII" -> gson.fromJson(jsonData, AssetData.Fii::class.java)
                        "ETF" -> gson.fromJson(jsonData, AssetData.Etf::class.java)
                        "BDR" -> gson.fromJson(jsonData, AssetData.Bdr::class.java)
                        else -> null
                    }
                    if (imported != null) {
                        if (force) {
                            saveAsset(imported)
                        } else {
                            val local = getAsset(imported.ticker)
                            if (local == null || imported.lastUpdated >= local.lastUpdated) {
                                saveAsset(imported)
                            }
                        }
                    }
                }
                settingsObj?.entrySet()?.forEach { (key, value) ->
                    if (force || getSettings(key).isEmpty()) {
                        val cv = ContentValues().apply {
                            put("s_key", key)
                            put("s_value", value.asString)
                        }
                        db.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                    }
                }
                db.setTransactionSuccessful()
                true
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            false
        }
    }
}
