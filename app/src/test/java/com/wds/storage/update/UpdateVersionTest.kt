package com.wds.storage.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVersionTest {
    @Test
    fun buildTag_comparesWithVersionCode() {
        assertTrue(UpdateVersion.isNewer("build-58", "1.3", 57))
        assertFalse(UpdateVersion.isNewer("build-57", "1.3", 57))
        assertFalse(UpdateVersion.isNewer("build-3", "1.3", 57))
    }

    @Test
    fun dottedTag_comparesWithVersionName() {
        assertTrue(UpdateVersion.isNewer("v1.4", "1.3", 99))
        assertTrue(UpdateVersion.isNewer("1.3.1", "1.3", 99))
        assertFalse(UpdateVersion.isNewer("v1.3", "1.3.0", 99))
        assertFalse(UpdateVersion.isNewer("v1.2.9", "1.3", 99))
        assertTrue(UpdateVersion.isNewer("v1.10", "1.9", 1)) // so theo số, không theo chữ
    }

    @Test
    fun unknownTag_neverReportsUpdate() {
        assertFalse(UpdateVersion.isNewer("latest", "1.3", 1))
        assertFalse(UpdateVersion.isNewer("nightly", "1.3", 1))
        assertFalse(UpdateVersion.isNewer("build-abc", "1.3", 1))
    }

    @Test
    fun parseDotted_handlesPrefixAndGarbage() {
        assertEquals(listOf(1, 4, 2), UpdateVersion.parseDotted("v1.4.2"))
        assertEquals(listOf(2), UpdateVersion.parseDotted("2"))
        assertNull(UpdateVersion.parseDotted("release"))
        assertNull(UpdateVersion.parseDotted("v99999999999.1"))
    }
}
