package com.wds.storage.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteGeometryTest {
    private val eps = 1e-4f

    @Test
    fun centerOfFittedImageMapsToHalf() {
        // Khung 1000x1000, ảnh 500x1000 → ảnh rộng 500, nằm giữa (lề trái 250).
        val p = RemoteGeometry.toNormalized(500f, 500f, 1000f, 1000f, 500, 1000, clamp = false)
        assertNotNull(p)
        assertEquals(0.5f, p!!.first, eps)
        assertEquals(0.5f, p.second, eps)
    }

    @Test
    fun cornersOfImageMapToZeroAndOne() {
        val tl = RemoteGeometry.toNormalized(250f, 0f, 1000f, 1000f, 500, 1000, clamp = false)!!
        assertEquals(0f, tl.first, eps)
        assertEquals(0f, tl.second, eps)
        val br = RemoteGeometry.toNormalized(750f, 1000f, 1000f, 1000f, 500, 1000, clamp = false)!!
        assertEquals(1f, br.first, eps)
        assertEquals(1f, br.second, eps)
    }

    @Test
    fun letterboxIsOutsideUnlessClamped() {
        assertNull(RemoteGeometry.toNormalized(100f, 500f, 1000f, 1000f, 500, 1000, clamp = false))
        val c = RemoteGeometry.toNormalized(100f, 500f, 1000f, 1000f, 500, 1000, clamp = true)!!
        assertEquals(0f, c.first, eps)
        assertEquals(0.5f, c.second, eps)
    }

    @Test
    fun landscapeInPortraitViewIsCenteredVertically() {
        // Khung 1000x2000, ảnh 1600x800 → ảnh 1000x500, lề trên 750.
        val p = RemoteGeometry.toNormalized(500f, 1000f, 1000f, 2000f, 1600, 800, clamp = false)!!
        assertEquals(0.5f, p.first, eps)
        assertEquals(0.5f, p.second, eps)
        assertNull(RemoteGeometry.toNormalized(500f, 700f, 1000f, 2000f, 1600, 800, clamp = false))
    }

    @Test
    fun invalidSizesReturnNull() {
        assertNull(RemoteGeometry.toNormalized(1f, 1f, 0f, 10f, 10, 10, clamp = true))
        assertNull(RemoteGeometry.toNormalized(1f, 1f, 10f, 10f, 0, 10, clamp = true))
    }

    @Test
    fun packetLimitFitsOneFrame() {
        assertTrue(Rc.MAX_PACKET < com.wds.storage.network.Frames.SIZE)
    }
}
