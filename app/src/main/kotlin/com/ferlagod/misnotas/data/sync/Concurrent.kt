// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 ferlagod
// Mis Notas — https://github.com/MisApps-labs/mis_notas_desktop

package com.ferlagod.misnotas.data.sync

import com.ferlagod.misnotas.data.remote.webdav.WebDavException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference

/** Transferencias simultáneas de ficheros pequeños (notas y carpetas). */
internal const val PARALLEL_DOWNLOADS = 6
internal const val PARALLEL_UPLOADS = 4

/** Los adjuntos se cargan enteros en memoria: menos a la vez. */
internal const val PARALLEL_ATTACHMENTS = 3

/** Respuestas típicas de un servidor que no admite tantas peticiones a la vez. */
private val OVERLOAD_CODES = setOf(423, 429, 500, 502, 503, 504)

/**
 * Ejecuta [block] para cada elemento, con [workers] a la vez como máximo.
 *
 * - Si uno falla no se empiezan más, pero los que están en marcha terminan antes de lanzar el
 *   error: así una subida ya aceptada por el servidor siempre queda anotada en local.
 * - Si el servidor da señales de saturación, lo que falta (incluido lo que falló) se hace de uno
 *   en uno; solo entonces un error detiene la ronda.
 */
internal suspend fun <T> forEachParallel(items: Collection<T>, workers: Int, block: suspend (T) -> Unit) {
    val queue = ConcurrentLinkedQueue(items.map { Item(it) })
    val overloaded = ConcurrentLinkedQueue<Item<T>>()
    val failure = AtomicReference<Exception?>()
    coroutineScope {
        repeat(minOf(workers, items.size)) {
            launch {
                while (failure.get() == null && overloaded.isEmpty()) {
                    ensureActive()
                    val item = queue.poll() ?: break
                    try {
                        block(item.value)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is WebDavException && e.code in OVERLOAD_CODES) overloaded += item
                        else failure.compareAndSet(null, e)
                    }
                }
            }
        }
    }
    failure.get()?.let { throw it }
    for (item in overloaded + queue) block(item.value)
}

private class Item<T>(val value: T)
