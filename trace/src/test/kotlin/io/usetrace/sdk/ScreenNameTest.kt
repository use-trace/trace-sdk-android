package io.usetrace.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The automatic screen name: the class name with a trailing Activity or Fragment removed, in words. */
class ScreenNameTest {

    @Test
    fun `a trailing Activity or Fragment is removed and camel case becomes words`() {
        assertEquals("Order confirmed", ScreenName.fromClass("OrderConfirmedActivity"))
        assertEquals("Checkout", ScreenName.fromClass("CheckoutActivity"))
        assertEquals("Profile photo", ScreenName.fromClass("ProfilePhotoFragment"))
    }

    @Test
    fun `a name with neither suffix is only split into words`() {
        assertEquals("Main", ScreenName.fromClass("Main"))
        assertEquals("Order summary", ScreenName.fromClass("OrderSummary"))
    }

    @Test
    fun `an acronym stays whole and digits stay with their word`() {
        assertEquals("HTTP settings", ScreenName.fromClass("HTTPSettingsActivity"))
        assertEquals("Step2 intro", ScreenName.fromClass("Step2IntroActivity"))
    }

    @Test
    fun `only one suffix is removed, and a class that is only the suffix keeps its name`() {
        assertEquals("Fragment host", ScreenName.fromClass("FragmentHostActivity"))
        assertEquals("Activity", ScreenName.fromClass("Activity"))
    }

    @Test
    fun `a class with no name gives no screen`() {
        assertNull(ScreenName.fromClass(""))
        assertNull(ScreenName.fromClass("   "))
    }
}
