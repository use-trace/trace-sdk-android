# Changelog

Each release is also a GitHub release, with its pull request's description as the notes.

## 0.3.0, not yet released

- App opens and screen views, decided by Dom on 19 October 2026. `APP_OPEN` is sent for the first activity on screen
  after the process starts, when an activity comes back after 30 minutes or more away, and when an activity shows an
  link it has not shown before: an intent with data from outside the app (a `getReferrer()` that is not the app's own
  package, or the task root started with `ACTION_VIEW`; never a `content` or `file` address). It carries the opening link: `url_full` is its scheme, host and path with
  only the utm tags and click ids of its query (every other parameter, `tref` and the fragment are dropped on the device), the five `utm_` values as their own fields, and `tref` as `journey_ref`.
- `SCREEN_VIEW` is sent when an activity comes on screen, named from its class (`OrderConfirmedActivity` is `Order
  confirmed`). `Trace.screen(name)` sends one by name and renames the activity on screen now. The same screen twice
  in a row is sent once. `TraceConfig(automaticScreens = false)` turns the automatic part off.
- The Play referrer's `tref` is also sent as the first open's `journey_ref`.
- Both are held until consent is known, like every event. The store declarations in the README gain the screens
  viewed and the campaign on an opening link.
- Past 100 held events the oldest goes, as before, but never the first open, which screens viewed behind an unanswered
  banner would otherwise push out.
- Taps are still not recorded.

### Also in this release (0.2.1, never published on its own)

- On a US or Other site the referrer is now read at the end of a five second grace period after `initialise`, behind
  every call the app made in that time, instead of when the site's answer came back. In 0.2.0 whether a stored refusal
  passed straight after `initialise` came before the read depended on how fast that request returned. A refusal within
  the five seconds means the referrer is never read; a later one discards it with the first open, unsent. Consent
  gated sites are unchanged: in 0.2.0 and 0.2.1 the referrer is read only after a yes.

## 0.2.0, 8 October 2026

- On a consent gated site (UK and EU, or no region set) the Play Store install referrer is read only after the
  person says yes, just before the first open is sent. Before an answer the first open waits in memory without it.
  The Play Store keeps the referrer for 90 days, so a later yes still gets it.
- On a US or Other site it is still read at the first launch, unless the answer the app passes at launch is a no.
  A refusal never reads it, in either region.
- On the first launch that has not reported the install, the SDK asks Trace whether the site is consent gated
  (`GET /v1/snippet-config`), as the website tag and the iOS SDK do, and keeps the answer only when it is "not gated"
  (`site_not_consent_gated`, an empty file). No answer reads as gated.
- Decided by Dom on 8 October 2026 after legal advice (PECR regulation 6, ePrivacy article 5(3)).

## 0.1.0, 6 October 2026

- First release.
