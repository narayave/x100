package com.vedanth.film24a

import org.junit.Assert.assertEquals
import org.junit.Test

class CubeLutTest {
    private val identity = """
        # comment
        TITLE "identity"
        DOMAIN_MIN 0 0 0
        DOMAIN_MAX 1 1 1
        LUT_3D_SIZE 2
        0 0 0
        1 0 0
        0 1 0
        1 1 0
        0 0 1
        1 0 1
        0 1 1
        1 1 1
    """.trimIndent()

    @Test fun identityMapsEachEntryToItself() {
        val lut = CubeLut.parse("id", identity.lineSequence())
        assertEquals(2, lut.size)
        for (b in 0..1) for (g in 0..1) for (r in 0..1) {
            val k = (r + g * 2 + b * 4) * 3 // red fastest
            assertEquals(listOf(r, g, b).map { it.toFloat() }, lut.data.slice(k..k + 2))
        }
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsTruncated() {
        CubeLut.parse("x", "LUT_3D_SIZE 2\n0 0 0".lineSequence())
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsNonUnitDomain() {
        CubeLut.parse("x", identity.replace("DOMAIN_MAX 1 1 1", "DOMAIN_MAX 4 4 4").lineSequence())
    }
}
