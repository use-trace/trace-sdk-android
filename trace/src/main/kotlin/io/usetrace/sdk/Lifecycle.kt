package io.usetrace.sdk

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import java.lang.ref.WeakReference
import java.net.URLDecoder
import java.util.Collections
import java.util.WeakHashMap

/**
 * What an `APP_OPEN` takes from the link that opened the app.
 *
 * [urlFull] is the link's scheme, host and path with only the campaign parameters of its query
 * ([CAMPAIGN_PARAMETERS]: the five utm tags and the ad click ids). Every other parameter, `tref` among them, and the
 * fragment are dropped here on the device, before anything is held or sent, because a link that opens an app can
 * carry a token or an email. `tref` goes in [journeyRef] instead. The five utm values are also read out into fields
 * of their own, which is where the server looks for them. A `user:password@` in the link's authority is dropped too.
 */
internal data class OpeningLink(
    val urlFull: String,
    val utmSource: String? = null,
    val utmMedium: String? = null,
    val utmCampaign: String? = null,
    val utmTerm: String? = null,
    val utmContent: String? = null,
    val journeyRef: String? = null,
) {

    // Not a data class's own toString: the link can carry a campaign and a click id, and a reference.
    override fun toString(): String = "OpeningLink"

    internal companion object {

        /** The only query parameters of an opening link that leave the device, in `url_full`. */
        internal val CAMPAIGN_PARAMETERS: Set<String> = setOf(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
            "gclid", "gbraid", "wbraid", "fbclid", "msclkid", "ttclid", "li_fat_id",
        )

        internal fun parse(uri: String): OpeningLink {
            val withoutFragment = uri.substringBefore('#')
            val queryAt = withoutFragment.indexOf('?')
            if (queryAt < 0) return OpeningLink(withoutUserInfo(withoutFragment))

            val base = withoutUserInfo(withoutFragment.substring(0, queryAt))
            val pairs = withoutFragment.substring(queryAt + 1).split('&').filter { it.isNotEmpty() }
            val kept = pairs.filter { it.substringBefore('=') in CAMPAIGN_PARAMETERS }
            return OpeningLink(
                urlFull = if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}",
                utmSource = valueOf(pairs, "utm_source"),
                utmMedium = valueOf(pairs, "utm_medium"),
                utmCampaign = valueOf(pairs, "utm_campaign"),
                utmTerm = valueOf(pairs, "utm_term"),
                utmContent = valueOf(pairs, "utm_content"),
                journeyRef = valueOf(pairs, "tref"),
            )
        }

        /** `https://user:pw@host:8080/p` is `https://host:8080/p`: a name and password in a link are never sent. */
        private fun withoutUserInfo(base: String): String {
            val authorityAt = base.indexOf("://").takeIf { it >= 0 }?.plus(3) ?: return base
            val authorityEnd = base.indexOf('/', authorityAt).takeIf { it >= 0 } ?: base.length
            val at = base.substring(authorityAt, authorityEnd).lastIndexOf('@')
            return if (at < 0) base else base.removeRange(authorityAt, authorityAt + at + 1)
        }

        /** The decoded value of the first parameter called [name] in a query string, or null when it has none. */
        internal fun queryParam(query: String, name: String): String? =
            valueOf(query.split('&').filter { it.isNotEmpty() }, name)

        private fun valueOf(pairs: List<String>, name: String): String? {
            val pair = pairs.firstOrNull { it.substringBefore('=') == name } ?: return null
            val raw = pair.substringAfter('=', "")
            // A bad escape is left as it came rather than losing the whole value.
            val value = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            return value.ifBlank { null }
        }
    }
}

/** The automatic screen name. The server drops a name with an email or a long number in it, so none is made here. */
internal object ScreenName {

    private val words = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")

    /**
     * `OrderConfirmedActivity` is `Order confirmed`: a trailing `Activity` or `Fragment` is removed (one of them, and
     * not when that would leave nothing), camel case becomes words, the first is capitalised and the rest are lower
     * case unless they are an acronym. Null when the class has no name, which sends no screen.
     */
    internal fun fromClass(simpleName: String): String? {
        val name = simpleName.trim()
        if (name.isEmpty()) return null
        val stem = listOf("Activity", "Fragment").firstOrNull { name.endsWith(it) && name.length > it.length }
            ?.let { name.removeSuffix(it) } ?: name
        return stem.split(words).mapIndexed { index, word ->
            when {
                index == 0 -> word.replaceFirstChar { it.uppercase() }
                word.length > 1 && word.all { it.isUpperCase() || it.isDigit() } -> word
                else -> word.lowercase()
            }
        }.joinToString(" ")
    }
}

/**
 * Sends `APP_OPEN` and `SCREEN_VIEW` from the host app's activities. Registered once by [Trace.initialise]; it reads
 * an activity's class name, and the data of the intent that started it, and nothing on the screen.
 *
 * **An open** is sent on the first activity to come on screen in a process (the launch), when an activity comes back
 * after [AWAY_MILLIS] away (the website's session gap), and when an activity shows a link it has not shown before.
 * One resume sends at most one open, with the link if there was one.
 *
 * **A link** is an intent's data that came from outside the app: `Activity.getReferrer` (Android 5.1 and later) names
 * something other than the app's own package, or the activity is the root of its task and was started with
 * `ACTION_VIEW`. The app's own `startActivity` with data is not a link, so internal routing sends no second open, and
 * a `content` or `file` URI never is one: it names a document, and its path can be a person's file name. An intent is
 * counted once, by identity, so turning the screen over, or going from one activity to another and back, is not a new
 * link. A link that arrives through `onNewIntent` is seen when the app calls `setIntent` with it, which is what
 * `getIntent` returns: an app that does not cannot be seen.
 *
 * **A screen** is sent on resume, named from the class, unless it is the one sent last. A new open forgets the last
 * one, so each session begins with its screen. [screen] sends a name given by the app, and renames the activity on
 * screen now to it: when that activity comes back, it is that name, not the class name, and so not a repeat.
 *
 * It runs on the main thread, and [screen] on any, so its state is guarded. It never touches the network: it hands
 * what happened to [onOpen] and [onScreen], which queue it behind the consent gate.
 */
internal class Lifecycle(
    private val automaticScreens: Boolean,
    private val onOpen: (OpeningLink?) -> Unit,
    private val onScreen: (String) -> Unit,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : Application.ActivityLifecycleCallbacks {

    private var launched = false
    private var pausedAt: Long? = null
    private var lastScreen: String? = null
    private var resumed: WeakReference<Activity> = WeakReference(null)
    private val renames = WeakHashMap<Activity, String>()

    // Intent has no equals, so this is a set by identity. Weak, so an intent is not kept after its activity is gone.
    private val linksSeen: MutableSet<Intent> = Collections.newSetFromMap(WeakHashMap())

    @Synchronized
    override fun onActivityResumed(activity: Activity) {
        resumed = WeakReference(activity)
        val intent = activity.intent
        val data = intent?.data?.toString()
        val newLink = data != null && isOpeningLink(activity, intent) && linksSeen.add(intent)
        val awayFor = pausedAt?.let { now() - it } ?: 0L
        pausedAt = null

        if (!launched || awayFor >= AWAY_MILLIS || newLink) {
            launched = true
            lastScreen = null
            onOpen(if (newLink && data != null) OpeningLink.parse(data) else null)
        }
        if (automaticScreens) {
            (renames[activity] ?: ScreenName.fromClass(activity.javaClass.simpleName))?.let(::send)
        }
    }

    @Synchronized
    override fun onActivityPaused(activity: Activity) {
        pausedAt = now()
    }

    private fun isOpeningLink(activity: Activity, intent: Intent): Boolean {
        val scheme = intent.data?.scheme?.lowercase() ?: return false
        if (scheme == "content" || scheme == "file") return false
        // Android 5.1 and later say who started the activity. Before it, only the task root rule below can tell.
        val referrer = if (Build.VERSION.SDK_INT >= 22) runCatching { activity.referrer }.getOrNull() else null
        val fromOutside = referrer != null &&
            !(referrer.scheme == "android-app" && referrer.host == activity.packageName)
        return fromOutside || (activity.isTaskRoot && intent.action == Intent.ACTION_VIEW)
    }

    /** A screen named by the app. It also becomes the name of the activity on screen now, if there is one. */
    @Synchronized
    internal fun screen(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        resumed.get()?.let { renames[it] = trimmed }
        send(trimmed)
    }

    private fun send(name: String) {
        if (name == lastScreen) return
        lastScreen = name
        onScreen(name)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    internal companion object {

        /** The website's session gap: away this long or more, and coming back is a new open. */
        internal const val AWAY_MILLIS: Long = 30 * 60 * 1000L
    }
}
