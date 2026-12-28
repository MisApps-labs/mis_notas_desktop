// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 ferlagod
// Mis Notas — https://github.com/MisApps-labs/mis_notas_desktop

package com.ferlagod.misnotas.data.local.pref

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerUrlTest {

    @Test
    fun pastedAddressReplacesThePreviousOne() {
        assertEquals("https://nueva.es", ServerUrl.replacePasted("https://", "https://https://nueva.es"))
        assertEquals("https://nueva.es", ServerUrl.replacePasted("https://", "https://nueva.eshttps://"))
        assertEquals("https://nueva.es", ServerUrl.replacePasted("https://vieja.es", "https://vieja.eshttps://nueva.es"))
        assertEquals("https://nueva.es", ServerUrl.replacePasted("https://vieja.es", "https://nueva.eshttps://vieja.es"))
        assertEquals("https://nueva.e", ServerUrl.replacePasted("https://nueva.", "https://nueva.e"))
        assertEquals("nueva.es", ServerUrl.replacePasted("", "nueva.es"))
    }

    @Test
    fun repeatedSchemeAndInvisibleCharactersAreCleaned() {
        assertEquals("https://nube.es", ServerUrl.withScheme("https://https://nube.es"))
        assertEquals("http://192.168.1.10", ServerUrl.withScheme("https://http://192.168.1.10"))
        assertEquals("https://nube.es", ServerUrl.withScheme("\u200Bhttps://nube.es\u00A0"))
        assertEquals("https://nube.es", ServerUrl.withScheme("https:// nube.es"))
        assertEquals("https://nube.es/login?u=https://otra.es", ServerUrl.withScheme("https://nube.es/login?u=https://otra.es"))
    }
}
