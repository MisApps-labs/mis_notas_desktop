// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 ferlagod
// Mis Notas — https://github.com/MisApps-labs/mis_notas_desktop

package com.ferlagod.misnotas.data.local.pref

/** Limpieza de la dirección del servidor que escribe el usuario (igual que en la app Android). */
object ServerUrl {

    /** Espacios y caracteres invisibles que se cuelan al copiar una dirección. */
    private val INVISIBLE = Regex("[\\s\\u00A0\\u200B-\\u200F\\u2060\\uFEFF]+")
    private val SCHEME = Regex("https?://", RegexOption.IGNORE_CASE)

    /**
     * Añade `https://` si el usuario escribió solo el nombre del servidor. Si hay dos direcciones
     * seguidas (se pegó una detrás de otra) se queda con la última: `https://https://nube.es`
     * se leería como un servidor llamado «https».
     */
    fun withScheme(raw: String): String {
        val url = lastAddress(raw.replace(INVISIBLE, ""))
        if (url.isEmpty()) return url
        return if (SCHEME.matchesAt(url, 0)) url else "https://$url"
    }

    /**
     * Texto del campo de dirección tras un cambio. Al pegar una dirección junto a la que ya había
     * (el `https://` inicial o el servidor de la cuenta anterior), la nueva la sustituye.
     */
    fun replacePasted(previous: String, typed: String): String {
        if (SCHEME.findAll(typed.substringBefore('?')).count() < 2) return typed
        // Pegada delante de la anterior.
        if (SCHEME.matchesAt(previous, 0) && typed.endsWith(previous)) return typed.removeSuffix(previous)
        return lastAddress(typed)
    }

    /** Lo que hay desde el último `http(s)://`, sin mirar en los parámetros (`?redirect=https://…`). */
    private fun lastAddress(url: String): String {
        val start = SCHEME.findAll(url.substringBefore('?')).lastOrNull()?.range?.first ?: return url
        return url.substring(start)
    }
}
