package com.controldmanager.app.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DigestTextTest {
    private fun input(
        q: Long, b: Long, usual: Long? = 14_200, share: Double? = 0.17, ends: List<DigestEndpoint> = emptyList(), new: List<Pair<String, Long>> = emptyList(),
    ) = DigestInput(q, b, usual, share, ends, new, "ads.example.com" to 702)

    @Test
    fun `the two things that matter most, with their highlights`() {
        val d = writeDigest(input(18_420, 2_950, ends = listOf(DigestEndpoint("1", "Tablet", 4_200, 2_100), DigestEndpoint("2", "Phone", 3_100, 3_000)), new = listOf("new.example" to 212)))
        assertEquals("A busy day", d.mood)
        assertEquals(30, d.changePct)
        assertEquals("Tablet made about twice as many queries as usual.", d.lines[0])
        assertTrue("new.example" in d.lines[1])
        assertEquals(listOf("1", "new.example"), d.highlights.map { it.id })
    }

    @Test
    fun `says so when nothing stood out`() {
        val d = writeDigest(input(14_050, 2_380))
        assertEquals("A normal day", d.mood)
        assertEquals("Nothing stood out.", d.lines[0])
    }

    @Test
    fun `a silent endpoint and more blocking`() {
        val d = writeDigest(input(8_210, 1_970, ends = listOf(DigestEndpoint("1", "Router", 0, 2_600))))
        assertEquals("A quiet day", d.mood)
        assertEquals(listOf("Router was silent all day.", "Blocking went up to 24%, from the usual 17%."), d.lines)
    }

    @Test
    fun `without enough days it compares with nothing, and an empty day is fine`() {
        val d = writeDigest(input(100, 10, usual = null, share = null))
        assertNull(d.changePct)
        assertEquals("Yesterday", d.mood)
        assertEquals("No queries", writeDigest(input(0, 0)).mood)
    }

    @Test
    fun `small endpoints and ones without a usual stay out of it`() {
        val d = writeDigest(input(14_000, 2_380, ends = listOf(DigestEndpoint("1", "Watch", 40, 4), DigestEndpoint("2", "New phone", 5_000, 0))))
        assertEquals("Nothing stood out.", d.lines[0])
    }
}
