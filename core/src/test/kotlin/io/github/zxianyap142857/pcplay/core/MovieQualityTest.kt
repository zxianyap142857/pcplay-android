package io.github.zxianyap142857.pcplay.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MovieQualityTest {
    @Test
    fun knownIds() {
        assertEquals(MovieQuality.FAST, MovieQuality.fromId("fast"))
        assertEquals(MovieQuality.FULL, MovieQuality.fromId("full"))
    }

    @Test
    fun unknownIdsFallBack() {
        assertNull(MovieQuality.fromId(null))
        assertNull(MovieQuality.fromId("FULL"))
        assertNull(MovieQuality.fromId("full; rm"))
        assertEquals(MovieQuality.FAST, MovieQuality.DEFAULT)
    }
}
