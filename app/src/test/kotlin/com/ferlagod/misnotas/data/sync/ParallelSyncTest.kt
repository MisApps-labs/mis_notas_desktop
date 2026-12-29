// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 ferlagod
// Mis Notas — https://github.com/MisApps-labs/mis_notas_desktop

package com.ferlagod.misnotas.data.sync

import com.ferlagod.misnotas.data.attachment.AttachmentStore
import com.ferlagod.misnotas.data.local.AppDatabase
import com.ferlagod.misnotas.data.local.entity.AttachmentEntity
import com.ferlagod.misnotas.data.local.entity.NoteEntity
import com.ferlagod.misnotas.data.local.model.SyncStatus
import com.ferlagod.misnotas.data.local.pref.AuthPreferences
import com.ferlagod.misnotas.platform.SecureStore
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sincronización real contra un servidor WebDAV falso, con muchas notas en los dos sentidos: las
 * transferencias en paralelo no pierden ni duplican nada.
 */
class ParallelSyncTest {

    private lateinit var dir: File
    private lateinit var dav: FakeWebDav
    private lateinit var db: AppDatabase
    private lateinit var store: AttachmentStore
    private lateinit var repo: SyncRepository

    @Before
    fun setUp() = runBlocking {
        dir = Files.createTempDirectory("misnotas-sync").toFile()
        // Con `secure.key` ya creado no se toca el llavero del sistema.
        File(dir, "secure.key").writeText(Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() }))
        dav = FakeWebDav("/remote.php/dav/files/ana/MisNotas/")
        db = AppDatabase.build(File(dir, "test.db"))
        store = AttachmentStore(dir)
        val prefs = AuthPreferences(SecureStore(dir))
        repo = SyncRepository(db, prefs, store)
        prefs.saveCredentials(dav.url, "ana", "x")
        val client = repo.createClient(prefs.getCredentials()!!)
        client.ensureRootFolder()
        prefs.saveKeyring(repo.vault.unlockRemote(client, "contraseña maestra").first)
    }

    @After
    fun tearDown() {
        dav.close()
        db.close()
        dir.deleteRecursively()
    }

    private suspend fun sync() {
        val result = repo.synchronize()
        assertTrue("sync: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(0, (repo.syncState.value as SyncState.Success).warnings)
    }

    private suspend fun roundTrip() {
        val ring = repo.authPreferences.getKeyring()!!
        repeat(40) {
            db.noteDao().upsertNote(NoteEntity(id = "l$it", title = "Local $it", content = "texto $it", syncStatus = SyncStatus.PENDING_UPLOAD))
            dav.put("note_r$it.json", RemoteCodec.encodeNote(NoteEntity(id = "r$it", title = "Remota $it", content = "remoto $it"), ring, 1).toByteArray())
        }
        sync()

        val notes = db.noteDao().getAll()
        assertEquals("ni pérdidas ni duplicados", 80, notes.size)
        assertTrue(notes.all { it.syncStatus == SyncStatus.SYNCED })
        for (note in notes) {
            val file = dav.files.getValue("note_${note.id}.json")
            assertEquals(file.etag, note.remoteEtag)
            val remote = RemoteCodec.decodeNote(String(file.bytes), note.id, ring) as RemoteRecord.Live
            assertEquals(note.content, remote.entity.content)
        }
    }

    @Test
    fun manyNotesBothWaysInParallel() = runBlocking {
        dav.latencyMs = 20
        roundTrip()
        assertTrue("va en paralelo", dav.peak.get() > 1)
        assertTrue("sin pasar del límite: ${dav.peak.get()}", dav.peak.get() <= PARALLEL_DOWNLOADS)

        // Sin cambios basta con el listado y la clave.
        dav.requests.set(0)
        sync()
        assertEquals(2, dav.requests.get())
    }

    @Test
    fun saturatedServerFallsBackToOneByOne() = runBlocking {
        dav.latencyMs = 10
        // El listado y la clave van a la vez, así que se admiten dos.
        dav.maxConcurrent = 2
        roundTrip()
        assertTrue("el servidor llegó a rechazar peticiones", dav.rejected.get() > 0)
    }

    @Test
    fun manifestKeepsEveryRevisionInV3() = runBlocking {
        val prefs = repo.authPreferences
        repo.vault.upgradeToV3(repo.createClient(prefs.getCredentials()!!), prefs.getKeyring()!!, "contraseña maestra", withRecovery = false)
        dav.latencyMs = 5
        roundTrip()
        val manifest = Manifest.decode(String(dav.files.getValue(Manifest.FILE_NAME).bytes), prefs.getKeyring()!!)
        assertEquals(80, manifest.revs.count { it.key.startsWith("note_") && it.value == 1L })
    }

    @Test
    fun attachmentsAndPurgesBothWays() = runBlocking {
        val ring = repo.authPreferences.getKeyring()!!
        val data = { i: Int -> ByteArray(5_000) { (it + i).toByte() } }
        repeat(8) {
            store.write("up$it", data(it))
            db.attachmentDao().upsert(AttachmentEntity(id = "up$it", mimeType = "image/png", size = 5_000))
            db.noteDao().upsertNote(NoteEntity(id = "a$it", title = "A$it", content = "![x](attachment://up$it)", syncStatus = SyncStatus.PENDING_UPLOAD))
            dav.put("att_down$it.bin", RemoteCodec.encryptAttachment(data(it + 50), "down$it", ring))
            dav.put("note_b$it.json", RemoteCodec.encodeNote(NoteEntity(id = "b$it", title = "B$it", content = "![x](attachment://down$it)"), ring).toByteArray())
        }
        sync()
        repeat(8) {
            assertArrayEquals(data(it), RemoteCodec.decryptAttachment(dav.files.getValue("att_up$it.bin").bytes, "up$it", ring))
            assertArrayEquals(data(it + 50), store.read("down$it"))
        }

        // Borrado definitivo aquí: sube lápidas y las notas no vuelven.
        repeat(4) { db.noteDao().markForPurge("a$it") }
        sync()
        sync()
        assertEquals(12, db.noteDao().getAll().size)
        repeat(4) {
            assertTrue(RemoteCodec.decodeNote(String(dav.files.getValue("note_a$it.json").bytes), "a$it", ring) is RemoteRecord.Tombstone)
        }
    }
}

/** Servidor WebDAV mínimo: una carpeta, ETags, `If-Match`, `If-None-Match: *` y latencia simulada. */
private class FakeWebDav(private val root: String) : AutoCloseable {

    class Entry(val bytes: ByteArray, val etag: String)

    val files = ConcurrentHashMap<String, Entry>()
    @Volatile var latencyMs = 0L
    /** Con más peticiones simultáneas que estas responde 423, como un servidor saturado. */
    @Volatile var maxConcurrent = Int.MAX_VALUE
    val requests = AtomicInteger()
    val peak = AtomicInteger()
    val rejected = AtomicInteger()

    @Volatile private var rootExists = false
    private val counter = AtomicInteger()
    private val active = AtomicInteger()
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = this@FakeWebDav.executor
        createContext("/") { it.use(::handle) }
        start()
    }

    val url: String get() = "http://${server.address.hostString}:${server.address.port}"

    fun put(name: String, bytes: ByteArray): Entry = Entry(bytes, "e${counter.incrementAndGet()}").also { files[name] = it }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    private fun handle(exchange: HttpExchange) {
        requests.incrementAndGet()
        val now = active.incrementAndGet()
        val body = exchange.requestBody.readBytes()
        val (code, response) = try {
            peak.accumulateAndGet(now, ::maxOf)
            if (latencyMs > 0) Thread.sleep(latencyMs)
            if (now > maxConcurrent) {
                rejected.incrementAndGet()
                423 to null
            } else {
                respond(exchange, body)
            }
        } finally {
            // Antes de responder: el cliente puede lanzar la siguiente petición en cuanto le llega.
            active.decrementAndGet()
        }
        exchange.sendResponseHeaders(code, response?.size?.toLong()?.takeIf { it > 0 } ?: -1)
        if (response != null && response.isNotEmpty()) exchange.responseBody.write(response)
    }

    private fun respond(exchange: HttpExchange, body: ByteArray): Pair<Int, ByteArray?> {
        val name = exchange.requestURI.path.removePrefix(root.trimEnd('/')).trim('/')
        return when (exchange.requestMethod) {
            "MKCOL" -> (if (rootExists) 405 else 201).also { rootExists = true } to null
            "PROPFIND" -> if (!rootExists) 404 to null else 207 to listing(name, exchange.requestHeaders.getFirst("Depth")).toByteArray()
            "GET" -> files[name]?.let { 200 to it.bytes } ?: (404 to null)
            "PUT" -> {
                val current = files[name]
                val ifMatch = exchange.requestHeaders.getFirst("If-Match")?.trim('"')
                val onlyNew = exchange.requestHeaders.getFirst("If-None-Match") == "*"
                if ((ifMatch != null && current?.etag != ifMatch) || (onlyNew && current != null)) 412 to null
                else {
                    exchange.responseHeaders.add("ETag", "\"${put(name, body).etag}\"")
                    (if (current == null) 201 else 204) to null
                }
            }
            else -> 405 to null
        }
    }

    private fun listing(name: String, depth: String?): String = buildString {
        append("""<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">""")
        append("<d:response><d:href>$root</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>")
        if (depth != "0" || name.isNotEmpty()) files.filterKeys { name.isEmpty() || it == name }.forEach { (file, entry) ->
            append("<d:response><d:href>$root$file</d:href><d:propstat><d:prop><d:getetag>\"${entry.etag}\"</d:getetag><d:resourcetype/></d:prop></d:propstat></d:response>")
        }
        append("</d:multistatus>")
    }
}
