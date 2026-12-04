// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 ferlagod
// Mis Notas — https://github.com/MisApps-labs/mis_notas_desktop

package com.ferlagod.misnotas.data.local

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Una base de datos creada con el esquema v2 se abre con la versión actual sin perder notas. */
class MigrationTest {

    @Test
    fun migratesFromV2() {
        val dir = Files.createTempDirectory("misnotas-migration").toFile()
        try {
            val file = dir.resolve("v2.db")
            val schema = JSONObject(File("schemas/com.ferlagod.misnotas.data.local.AppDatabase/2.json").readText())
                .getJSONObject("database")
            BundledSQLiteDriver().open(file.absolutePath).use { conn ->
                val entities = schema.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    val table = entity.getString("tableName")
                    conn.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                    val indices = entity.optJSONArray("indices") ?: continue
                    for (j in 0 until indices.length()) {
                        conn.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) conn.execSQL(setup.getString(i))
                conn.execSQL(
                    "INSERT INTO notes (id, folderId, title, content, isPinned, color, updatedAt, isDeleted, syncStatus, remoteEtag) " +
                        "VALUES ('n1', NULL, 'Compra', '- [ ] pan', 1, 'DEFAULT', 1, 0, 'SYNCED', NULL)"
                )
                conn.execSQL("PRAGMA user_version = 2")
            }

            val db = AppDatabase.build(file)
            try {
                val note = runBlocking { db.noteDao().getNoteById("n1") }!!
                assertEquals("Compra", note.title)
                assertFalse(note.isArchived)
                assertFalse(note.isLocked)
            } finally {
                db.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
