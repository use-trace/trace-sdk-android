package io.usetrace.sdk

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

class OrderConfirmedActivity : Activity()

class OtherScreenActivity : Activity()

/**
 * App opens and screen views, driven by real activity lifecycles under Robolectric. What the tests read is what the
 * transport would be handed, in order, so "once" and "in order" are asserted rather than assumed.
 *
 * Install ids and journey references here are placeholders.
 */
@RunWith(RobolectricTestRunner::class)
class LifecycleTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private class Recorder : EventSender {
        val calls = CopyOnWriteArrayList<String>()
        val events = CopyOnWriteArrayList<Event>()

        override fun send(event: Event): Delivery {
            calls.add("event ${event.type}")
            events.add(event)
            return Delivery.DELIVERED
        }

        override fun sendConsent(key: String, analytics: Boolean, marketing: Boolean, firstAnswer: Boolean): Boolean {
            calls.add("consent analytics=$analytics")
            return true
        }

        override fun sendFirstRefusal(marketing: Boolean): Boolean = true

        override fun consentGated(): Boolean? = null

        /** The event types, in the order they were sent, without the consent call. */
        fun types(): List<String> = events.map { it.type.name }

        /** The open and screen events as one readable line each: `APP_OPEN` or `SCREEN_VIEW Name`. */
        fun lines(): List<String> = events
            .filter { it.type == EventType.APP_OPEN || it.type == EventType.SCREEN_VIEW }
            .map { if (it.type == EventType.SCREEN_VIEW) "SCREEN_VIEW ${it.screenName}" else "APP_OPEN" }
    }

    private lateinit var sender: Recorder

    @Before
    fun setUp() {
        Trace.resetForTest()
        Trace.graceMillis = null
        TraceLog.redirect { }
    }

    @After
    fun tearDown() {
        Trace.resetForTest()
        TraceLog.debugLogging = false
        TraceLog.redirect(null)
    }

    /** Initialised, with the answer already given, so that events are sent rather than held. */
    private fun start(automaticScreens: Boolean = true, granted: Boolean = true) {
        sender = Recorder()
        Trace.initialise(
            context,
            TraceConfig(apiKey = "trc_test_key", apiUrl = "http://127.0.0.1:9", automaticScreens = automaticScreens),
            sender,
            { _, onResult -> onResult(null) },
        )
        if (granted) Trace.setConsent(analytics = true)
        Trace.awaitIdle()
    }

    private fun <T : Activity> resume(type: Class<T>, link: String? = null): ActivityController<T> {
        val intent = Intent(context, type).apply { if (link != null) data = Uri.parse(link) }
        return Robolectric.buildActivity(type, intent).setup()
    }

    private fun away(controller: ActivityController<*>, minutes: Long) {
        controller.pause()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(minutes))
        controller.resume()
    }

    @Test
    fun `the first activity on screen is a launch, an app open and then its screen`() {
        start()

        resume(OrderConfirmedActivity::class.java)
        Trace.awaitIdle()

        assertEquals(listOf("APP_OPEN", "SCREEN_VIEW Order confirmed"), sender.lines())
    }

    @Test
    fun `an open with no link sends none of the link fields`() {
        start()

        resume(OrderConfirmedActivity::class.java)
        Trace.awaitIdle()

        val open = sender.events.first { it.type == EventType.APP_OPEN }
        assertNull(open.urlFull)
        assertNull(open.utmSource)
        assertNull(open.utmMedium)
        assertNull(open.utmCampaign)
        assertNull(open.utmTerm)
        assertNull(open.utmContent)
        assertNull(open.journeyRef)
    }

    @Test
    fun `a launch by a link is one open that carries the link, the campaign and the reference`() {
        start()

        resume(
            OrderConfirmedActivity::class.java,
            "myapp://shop/42?utm_source=newsletter&utm_medium=email&utm_campaign=spring&gclid=gclid_placeholder_1" +
                "&tref=ref_placeholder_1&token=not_a_real_token&email=person%40example.test#frag",
        )
        Trace.awaitIdle()

        assertEquals(listOf("APP_OPEN", "SCREEN_VIEW Order confirmed"), sender.lines())
        val open = sender.events.first { it.type == EventType.APP_OPEN }
        assertEquals(
            "myapp://shop/42?utm_source=newsletter&utm_medium=email&utm_campaign=spring&gclid=gclid_placeholder_1",
            open.urlFull,
        )
        assertEquals("newsletter", open.utmSource)
        assertEquals("email", open.utmMedium)
        assertEquals("spring", open.utmCampaign)
        assertEquals("ref_placeholder_1", open.journeyRef)
    }

    @Test
    fun `turning the screen over or moving between screens inside the app is not another open`() {
        start()

        val first = resume(OrderConfirmedActivity::class.java, "myapp://x?utm_source=a")
        first.recreate()
        first.pause()
        resume(OtherScreenActivity::class.java)
        first.resume()
        Trace.awaitIdle()

        assertEquals(listOf("APP_OPEN"), sender.lines().filter { it == "APP_OPEN" })
    }

    @Test
    fun `coming back after thirty minutes is an open, and sooner than that is not`() {
        start()
        val activity = resume(OrderConfirmedActivity::class.java)

        away(activity, minutes = 29)
        Trace.awaitIdle()
        assertEquals(listOf("APP_OPEN"), sender.lines().filter { it == "APP_OPEN" })

        away(activity, minutes = 30)
        Trace.awaitIdle()
        assertEquals(listOf("APP_OPEN", "APP_OPEN"), sender.lines().filter { it == "APP_OPEN" })
    }

    @Test
    fun `an open after thirty minutes does not repeat the link the app was first opened with`() {
        start()
        val activity = resume(OrderConfirmedActivity::class.java, "myapp://x?utm_source=a")

        away(activity, minutes = 45)
        Trace.awaitIdle()

        val opens = sender.events.filter { it.type == EventType.APP_OPEN }
        assertEquals(listOf("a", null), opens.map { it.utmSource })
    }

    @Test
    fun `a new link into a running app is an open with its link, once`() {
        start()
        val activity = resume(OrderConfirmedActivity::class.java)

        activity.get().intent = Intent(context, OrderConfirmedActivity::class.java).apply {
            data = Uri.parse("myapp://deep?utm_campaign=push&tref=ref_placeholder_2")
        }
        activity.pause().resume()
        activity.pause().resume()
        Trace.awaitIdle()

        val opens = sender.events.filter { it.type == EventType.APP_OPEN }
        assertEquals(2, opens.size)
        assertEquals("push", opens[1].utmCampaign)
        assertEquals("ref_placeholder_2", opens[1].journeyRef)
        assertEquals("myapp://deep?utm_campaign=push", opens[1].urlFull)
    }

    @Test
    fun `a screen is sent on resume, the same screen twice in a row once, another after it`() {
        start()
        val first = resume(OrderConfirmedActivity::class.java)

        first.pause().resume()
        resume(OtherScreenActivity::class.java)
        first.resume()
        Trace.awaitIdle()

        assertEquals(
            listOf("APP_OPEN", "SCREEN_VIEW Order confirmed", "SCREEN_VIEW Other screen", "SCREEN_VIEW Order confirmed"),
            sender.lines(),
        )
    }

    @Test
    fun `a new open starts the screens again, so the session shows where it began`() {
        start()
        val activity = resume(OrderConfirmedActivity::class.java)

        away(activity, minutes = 31)
        Trace.awaitIdle()

        assertEquals(
            listOf("APP_OPEN", "SCREEN_VIEW Order confirmed", "APP_OPEN", "SCREEN_VIEW Order confirmed"),
            sender.lines(),
        )
    }

    @Test
    fun `automatic screens can be switched off, and opens still count`() {
        start(automaticScreens = false)

        resume(OrderConfirmedActivity::class.java)
        Trace.awaitIdle()

        assertEquals(listOf("APP_OPEN"), sender.lines())
    }

    @Test
    fun `a manual screen is sent, with or without automatic screens, and the same name twice sends once`() {
        start(automaticScreens = false)

        Trace.screen("Checkout")
        Trace.screen("Checkout")
        Trace.screen("Receipt")
        Trace.awaitIdle()

        assertEquals(listOf("SCREEN_VIEW Checkout", "SCREEN_VIEW Receipt"), sender.lines())
    }

    @Test
    fun `a blank screen name sends nothing`() {
        start()

        Trace.screen("")
        Trace.screen("   ")
        Trace.awaitIdle()

        assertEquals(emptyList<String>(), sender.lines())
    }

    @Test
    fun `a manual screen renames the current automatic one, so coming back does not send the class name again`() {
        start()
        val first = resume(OrderConfirmedActivity::class.java)

        Trace.screen("Checkout")
        first.pause().resume()
        resume(OtherScreenActivity::class.java)
        first.resume()
        Trace.awaitIdle()

        assertEquals(
            listOf(
                "APP_OPEN",
                "SCREEN_VIEW Order confirmed",
                "SCREEN_VIEW Checkout",
                "SCREEN_VIEW Other screen",
                "SCREEN_VIEW Checkout",
            ),
            sender.lines(),
        )
    }

    @Test
    fun `opens and screens are held until consent is known, and go after the consent call, in order`() {
        start(granted = false)

        resume(OrderConfirmedActivity::class.java)
        Trace.screen("Checkout")
        Trace.awaitIdle()
        assertEquals("nothing is sent before an answer", emptyList<String>(), sender.calls.toList())

        Trace.setConsent(analytics = true)
        Trace.awaitIdle()

        assertEquals(
            listOf("consent analytics=true", "event FIRST_OPEN", "event APP_OPEN", "event SCREEN_VIEW", "event SCREEN_VIEW"),
            sender.calls.toList(),
        )
    }

    @Test
    fun `a refusal discards the held opens and screens`() {
        start(granted = false)

        resume(OrderConfirmedActivity::class.java)
        Trace.setConsent(analytics = false)
        Trace.awaitIdle()

        assertFalse(sender.calls.any { it.startsWith("event") })
    }

    @Test
    fun `screen before initialise does nothing and does not throw`() {
        Trace.screen("Checkout")
    }

    @Test
    fun `every open and screen is an app event and says which screen, and nothing else about it`() {
        start()

        resume(OrderConfirmedActivity::class.java)
        Trace.awaitIdle()

        val screen = sender.events.first { it.type == EventType.SCREEN_VIEW }
        val json = org.json.JSONObject(screen.copy(anonUserKey = "install_placeholder_1").toJson())
        assertEquals("SCREEN_VIEW", json.getString("event_type"))
        assertEquals("app", json.getString("source_type"))
        assertEquals("Order confirmed", json.getString("screen_name"))
        assertFalse(json.has("url_full"))
        assertFalse(json.has("journey_ref"))
    }
}
