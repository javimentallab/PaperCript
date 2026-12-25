package com.javimetallab.shop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PetalCountriesTest {
    private val other = listOf("samsung", "samsung")

    @Test
    fun `no ads on other brands with a card or a language of the list`() {
        assertTrue(withoutPetalAds(other, listOf("es", "US")))
        assertTrue(withoutPetalAds(other, listOf("mx", "ES")))
        assertTrue(withoutPetalAds(other, listOf("", "DE")))
    }

    @Test
    fun `ads on other brands anywhere else`() {
        assertFalse(withoutPetalAds(other, listOf("mx", "MX")))
        assertFalse(withoutPetalAds(other, listOf(null, "")))
    }

    @Test
    fun `ads on Huawei's own phones everywhere`() {
        assertFalse(withoutPetalAds(listOf("HUAWEI", "HUAWEI"), listOf("es", "ES")))
        assertFalse(withoutPetalAds(listOf("Huawei", "other"), listOf("es", "ES")))
    }
}
