package io.usetrace.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What an opening link becomes in an `APP_OPEN`: the link's scheme, host and path with only its campaign parameters (the
 * fragment and every other parameter, `tref` included, are dropped on the device), the five utm values in fields of their own, and `tref` as the journey reference. Plain JVM tests: no Android
 * class is involved in the parsing.
 */
class OpeningLinkTest {

    @Test
    fun `a reset token and an email in the query are not sent`() {
        val link = OpeningLink.parse(
            "myapp://reset?token=not_a_real_token&email=person%40example.test&utm_source=newsletter#key=not_a_real_key",
        )

        assertEquals("myapp://reset?utm_source=newsletter", link.urlFull)
    }

    @Test
    fun `a user name and password in the link are not sent, and the port stays`() {
        assertEquals(
            "https://example.com/path?gclid=x",
            OpeningLink.parse("https://user:pw@example.com/path?gclid=x").urlFull,
        )
        assertEquals("https://example.com:8443/path", OpeningLink.parse("https://user:pw@example.com:8443/path#f").urlFull)
        assertEquals("https://example.com", OpeningLink.parse("https://user@example.com").urlFull)
        assertEquals("https://example.com/a@b", OpeningLink.parse("https://example.com/a@b?token=t").urlFull)
    }

    @Test
    fun `a link with no campaign parameter has no query left`() {
        assertEquals("myapp://reset", OpeningLink.parse("myapp://reset?token=not_a_real_token&email=a%40b.test").urlFull)
    }

    @Test
    fun `a gclid and a utm tag both stay, and every named click id is kept`() {
        assertEquals(
            "myapp://x?utm_source=google&gclid=gclid_placeholder_1",
            OpeningLink.parse("myapp://x?other=1&utm_source=google&gclid=gclid_placeholder_1&gclid_extra=2").urlFull,
        )
        for (id in listOf("gbraid", "wbraid", "fbclid", "msclkid", "ttclid", "li_fat_id")) {
            assertEquals("myapp://x?$id=v1", OpeningLink.parse("myapp://x?junk=1&$id=v1").urlFull)
        }
    }

    @Test
    fun `campaign parameters and click ids stay in the link, and the campaign is read out of it`() {
        val link = OpeningLink.parse(
            "myapp://shop/42?utm_source=newsletter&utm_medium=email&utm_campaign=spring%20sale&utm_term=boots" +
                "&utm_content=hero&gclid=gclid_placeholder_1&fbclid=fbclid_placeholder_1",
        )

        assertEquals(
            "myapp://shop/42?utm_source=newsletter&utm_medium=email&utm_campaign=spring%20sale&utm_term=boots" +
                "&utm_content=hero&gclid=gclid_placeholder_1&fbclid=fbclid_placeholder_1",
            link.urlFull,
        )
        assertEquals("newsletter", link.utmSource)
        assertEquals("email", link.utmMedium)
        assertEquals("spring sale", link.utmCampaign)
        assertEquals("boots", link.utmTerm)
        assertEquals("hero", link.utmContent)
        assertNull(link.journeyRef)
    }

    @Test
    fun `tref is removed from the link and sent as the journey reference`() {
        val link = OpeningLink.parse("https://example.test/open?utm_source=site&tref=ref_placeholder_1&gclid=g1")

        assertEquals("https://example.test/open?utm_source=site&gclid=g1", link.urlFull)
        assertEquals("ref_placeholder_1", link.journeyRef)
        assertEquals("site", link.utmSource)
    }

    @Test
    fun `a link whose only parameter is tref has no question mark left`() {
        val link = OpeningLink.parse("https://example.test/open?tref=ref_placeholder_1")

        assertEquals("https://example.test/open", link.urlFull)
        assertEquals("ref_placeholder_1", link.journeyRef)
    }

    @Test
    fun `the fragment is dropped, with whatever it held`() {
        val link = OpeningLink.parse("https://example.test/open?utm_source=a#access_token=not_a_real_token")

        assertEquals("https://example.test/open?utm_source=a", link.urlFull)
    }

    @Test
    fun `a link with no query has no campaign and no reference`() {
        val link = OpeningLink.parse("myapp://settings")

        assertEquals("myapp://settings", link.urlFull)
        assertNull(link.utmSource)
        assertNull(link.utmMedium)
        assertNull(link.utmCampaign)
        assertNull(link.utmTerm)
        assertNull(link.utmContent)
        assertNull(link.journeyRef)
    }

    @Test
    fun `an empty or missing value is no value`() {
        val link = OpeningLink.parse("myapp://x?utm_source=&utm_medium&tref=")

        assertNull(link.utmSource)
        assertNull(link.utmMedium)
        assertNull(link.journeyRef)
        assertEquals("myapp://x?utm_source=&utm_medium", link.urlFull)
    }

    @Test
    fun `a plus is a space in a campaign value and a bad escape is left as it came`() {
        val link = OpeningLink.parse("myapp://x?utm_campaign=spring+sale&utm_term=100%")

        assertEquals("spring sale", link.utmCampaign)
        assertEquals("100%", link.utmTerm)
    }

    @Test
    fun `the first of a repeated parameter wins`() {
        assertEquals("one", OpeningLink.parse("myapp://x?utm_source=one&utm_source=two").utmSource)
    }

    @Test
    fun `a play referrer's tref is read from it, decoded, and absent when there is none`() {
        assertEquals(
            "ref_placeholder_1",
            OpeningLink.queryParam("utm_source=website&utm_medium=link&tref=ref_placeholder_1", "tref"),
        )
        assertEquals("a b", OpeningLink.queryParam("tref=a%20b", "tref"))
        assertNull(OpeningLink.queryParam("utm_source=google-play&utm_medium=cpc", "tref"))
        assertNull(OpeningLink.queryParam("", "tref"))
        assertNull(OpeningLink.queryParam("xtref=nope&tref2=nope", "tref"))
    }
}
