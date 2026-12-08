# Performance investigation ledger

## 0.2.193: media-count ANRs and profile contention (2026-11-09)

Primary regression: the media-count handler introduced in 0.2.192 reused full
message search once per requested filter. Opening a contact requests multiple
counts; each pass reconstructed messages, embedded replies, reactions and media,
including file-header checks, while holding the store monitor. Phone ANR dumps
showed the UI blocked in `chatOpened → chatState → MonogramStore.jid` or avatar
rendering while the cache worker ran `mediaCounters → search → getMessage`.
The input dispatcher timed out after five seconds.

The replacement makes one metadata pass in batches of at most 100 rows. It
releases the store monitor before XML/type classification, never reconstructs
full messages or replies, and never opens media files to count them. Cached
media types survive caption edits; deleted/control messages remain excluded.
A regression guard forbids full-message projection and pauses classification
while a separate chat lookup completes in 0 ms. A 251-row, three-filter fixture
completed in 65–86 ms on the test host. These are controlled host numbers, not a
claimed phone-wide speedup ratio.

A separate measured contention issue was also fixed. Symptom: pauses throughout scrolling and typing on Android API 37, rather than
steadily low rendering FPS. An ART sample located UI waits in
`MonogramStore.avatar` while background profile work held the same store monitor.
The profile writer encoded PNGs, wrote image files and serialized vCard XML
before releasing that monitor. The initial trace observed 2.12 seconds in avatar
lookups over approximately seven seconds, with a 507 ms maximum call.

| Experiment | Before → after | Decision |
| --- | --- | --- |
| Prepare profile images/files/XML outside the store monitor; retain a separate serialized writer lock and atomic DB commit | Controlled avatar read hit its 500 ms timeout while preparation was paused → 0–1 ms while preparation remained paused | Kept; regression also checks that a later queued profile update wins |
| Use the existing streaming XML flattener in `XmppProfile.xml()` | 168,114-character cold profile, median of five runs: 4.76 ms → 0.29 ms | Kept; old/new XML byte equality checked; existing profile field and XML namespace tests pass |
| Initial repeated serialization benchmark of one already-serialized card | Native cached `toString()` appeared faster than fresh flattening | Discarded as evidence for cold profile processing; replaced with fresh equivalent cards per iteration |

The image preparation test holds the expensive step behind a latch and reads
avatars on another thread, reproducing the actual shared-monitor dependency.
It fails on the original writer and passes with the fix. Profile writers remain
serialized, and profile/remote-avatar/cache metadata still commit together.

The initial phone trace requested 10 µs sampling; a supplementary post-fix trace
used 10 ms sampling. Different sampling overhead and user activity mean these
traces are **not** a quantitative before/after phone speedup comparison. The
controlled contention test supplies that comparison. The later short phone
sample did not reproduce the long avatar wait, but user testing then produced
the media-count ANR above. The profile fix alone was insufficient. Final phone
acceptance of the media-count correction remains a separate user check. Raw phone traces remain private ignored artifacts.
No screenshots or account test messages were used.

Verification: `MonogramMediaCounterTest` (three cases),
`MonogramProfileContentionTest`, `XmppProfileTest`, `XmppXmlTest`,
a fresh signed ARM64 APK, and the existing native/class/license/alignment audit.
The tests guard the lock dependency and preserved profile fields; no permanent
telemetry or user-data collection was added. Further reported pauses require
new samples rather than speculative caches or disabled features.

## 0.2.194: bounded media search and viewer window (2026-11-10)

The count fix did not change actual filtered media search. That still called
`getMessage` for every matching history row while holding the store monitor,
including after the requested page was full. The viewer also searched from the
newest page towards an older selected item and retained every intervening page.

Empty-query media search now classifies the existing bounded metadata batches
outside the monitor and projects only the requested page. The chat media viewer
uses an anchored window of at most eleven items in `(time_ms, archive_order, id)`
order: five on either side, borrowing unused places at either edge. It projects
only those eleven messages and preserves the active image receiver/player when
rebasing the window. Superseded window requests stop between metadata batches;
late callbacks cannot replace another selected item or reopened viewer.

Regression: 31 media inserted in reverse chronological order plus 250 text
messages and another chat. First/middle/last positions must retain eleven items,
preserve global indices, and never call full-message projection more than eleven
times per request. Older-page search has the same projection budget. A one-item
chat stays a one-item window. The existing paused-classification concurrency
check continues to let the chat lookup finish in 0 ms. Final 281-row fixture window timings were 10–66 ms on the host, not a
phone frame-rate claim.

Metadata classification still scans the chat on the background worker; it does
not decode or download all media. The viewer retains three native image
receivers, while at most eleven message descriptors make up its swipe window.
Phone swipe/freeze acceptance remains a user check; no screenshots or account
test messages were used.


## Android long-session lifecycle corrections (0.2.267)

Reported: general slowdown over time that improves after force restart, and
occasional missing send transitions. Passive measurements of Android 17/API 37,
arm64 afatDebug 0.2.266 (74839), showed 654–655 MiB total PSS, 8,133 views,
195–198 live threads and one Activity. The process had been alive about 17.5 hours;
it was not a fresh-start baseline. Memory and view counts stayed stable in the
short idle sample. Historical frame counters showed 2.86% jank (p99 26 ms), and
all Android animation scales were 1.0. These readings do not establish which
objects caused the intermittent slow state or prove a speedup.

Corrected concrete lifecycle defects without changing cache sizes, encryption
state, media features or animation deadlines:

- Wallpaper detach removes the actual view from its attachment list, allowing
  its image receiver to detach when the last view leaves. The previous inverted
  condition retained attached views and never reached the final detach.
- Image decode tasks clear their worker-thread reference on every exit. A late
  cancellation can no longer interrupt a subsequent task on that reused worker.
- Lottie cache queue creation is synchronized and safely published, preventing
  concurrent callers from creating extra permanent cache-worker threads.
- Animated media cache failures still release the pending-task state/counter;
  recycled drawables invalidate their parent on the UI thread.
- Chat message replacement transfers pending send-animation references and
  source geometry before rebinding. It replaces the retained old object rather
  than losing the transition's identity. Only already-pending sends qualify;
  history messages do not gain send animations.

The first four corrections follow the corresponding upstream lifecycle fixes:
[wallpaper detach](https://github.com/TelegramMessenger/Telegram-Android/commit/4e287145021409ae154004d216675d9cf80b1772)
and [13.4.4 media source](https://github.com/TelegramMessenger/Telegram-Android/tree/7606ec2c479e52973bb7f6bee76ce30dfa925370/TMessagesProj/src/main/java/org/telegram).
Only the isolated Java corrections are backported; the existing working native
libraries are retained, and no new native decoding or networking changes apply.

Desktop counterpart: GTK media uses bounded image/video caches and weak widget
references/cancellation on detach, rather than these Android drawable and view
classes. These corrections add no platform feature or wire-format difference;
remaining general media/cache lifecycle acceptance gaps stay in the desktop
feature-parity ledger. No desktop code changed for this Android report.

Validation: signed afatDebug build and APK identity/update checks. No automated,
emulator or interactive tests were run, following the user's standing instruction.
Long-session improvement, send animation continuity and the under-400-ms feedback
budget remain unverified on the affected normal-use flows. Do not describe the
reported intermittent degradation as fully resolved until those are observed.
