package com.viewliv.player

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class CatalogItem(val id: String, val name: String, val category: String, val url: String, val logo: String)

class CatalogStore(context: Context) : SQLiteOpenHelper(context, "catalog.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE catalog (profile TEXT NOT NULL, section TEXT NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL, category TEXT NOT NULL, url TEXT NOT NULL, logo TEXT NOT NULL, PRIMARY KEY(profile,section,id))")
        db.execSQL("CREATE INDEX catalog_category ON catalog(profile,section,category,name COLLATE NOCASE,id)")
        db.execSQL("CREATE INDEX catalog_name ON catalog(profile,section,name COLLATE NOCASE,id)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    init { setWriteAheadLoggingEnabled(true) }

    // Invoke from a background worker. A failed import rolls back to the previous catalog.
    fun replace(profile: String, section: String, items: Sequence<CatalogItem>) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("catalog", "profile=? AND section=?", arrayOf(profile,section))
            db.compileStatement("INSERT OR REPLACE INTO catalog VALUES (?,?,?,?,?,?,?)").use { stmt ->
                for (item in items) {
                    listOf(profile,section,item.id,item.name,item.category,item.url,item.logo).forEachIndexed { index,value -> stmt.bindString(index+1,value) }
                    stmt.executeInsert()
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun find(profile:String,section:String,id:String): CatalogItem? {
        readableDatabase.query("catalog",arrayOf("id","name","category","url","logo"),"profile=? AND section=? AND id=?",arrayOf(profile,section,id),null,null,null,"1").use { c ->
            return if(c.moveToFirst()) CatalogItem(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4)) else null
        }
    }
    fun page(profile: String, section: String, category: String?, prefix: String, offset: Int, limit: Int = 60): List<CatalogItem> {
        val args = mutableListOf(profile,section)
        var where = "profile=? AND section=?"
        if (category != null) { where += " AND category=?"; args.add(category) }
        if (prefix.isNotEmpty()) { where += " AND name LIKE ? ESCAPE '!'"; args.add(prefix.replace("!","!!").replace("%","!%").replace("_","!_")+"%") }
        val result = ArrayList<CatalogItem>()
        readableDatabase.query("catalog",arrayOf("id","name","category","url","logo"),where,args.toTypedArray(),null,null,"name COLLATE NOCASE,id","${limit.coerceIn(1,200)} OFFSET ${offset.coerceAtLeast(0)}").use { c ->
            while(c.moveToNext()) result.add(CatalogItem(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4)))
        }
        return result
    }
}
