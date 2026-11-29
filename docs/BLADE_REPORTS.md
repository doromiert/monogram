# Blade/Bob mobile reports — 0.2.248

The report did not identify an installed version. These changes retain the beta
application ID, signer and exact updater asset naming contract.

| Report | Result |
| --- | --- |
| Attachments always say File in notifications | Native rich-caption text no longer preempts real attachment classification or notification-preview privacy. Photo/document/video lookups prefer the actual attachment over article media. Sticker notification labels also inspect the authenticated document marker. Download completion silently refreshes an existing notification; it does not recreate dismissed notifications or add unread messages. |
| Disconnect after quickly closing/reopening | Every foreground resume checks the authenticated socket instead of assuming its authenticated flag proves liveness. Scheduled retries use the same health/reconnect path. Ping/network work stays off the UI thread. |
| Missing typing and per-user presence | Existing XEP-0085 native header projection and roster-authorized presence remain enabled. Four typing and three presence tests pass on the current source; live behavior on the reporter’s device still needs acceptance after updating. Presence is independent of server connection status. |
| No reaction notification | New live reactions to our own messages enter the existing native notification pipeline, honoring notification/mute/preview settings. Archive replay, own/carbon reactions, unchanged replacement sets, removals and duplicates stay silent. They remain separate from chat messages. Desktop uses its existing system notifications with the same restrictions. |
| Remove Contacts page | Chat behavior → Show Contacts tab removes the page from both the tab bar and swipe pager. It is account-local and defaults on. Calls/settings/profile positions remain valid. Desktop has no fixed Contacts page. |
| Search only last 50 downloaded messages | Conversation search reads older MAM archive pages as needed until it fills the requested result page or reaches the available archive end. Cancelling a query stops continuation. Desktop continues its local search through older server pages while retaining displayed results; it keeps its existing 100-result view bound. Missing/disabled server archives cannot be recovered by the client. |
| Telegram notification glyph | A transparent monochrome Monogram drawable overrides notification icons for every density; existing notification services use the same resource. |
| Reaction choices ignore frequency | Durable account-local mobile frequency follows favorites and precedes defaults. Only newly added, successfully sent reactions increment it. Desktop has separate durable reaction frequency ahead of defaults; composed-emoji history stays separate. |
| Empty/minimal embeds | Both clients require a title plus a distinct description, image or video. Title-only and duplicated-title cards are suppressed, including cached cards without useful content. Fetch safety/privacy limits stay in place. |
| Watch app | Separate exploration delegated to Blade/Bob by the user; no watch hardware or companion app is claimed here. |

## Verification

35 focused Android checks cover notification privacy, reaction deltas/frequency,
Contacts page mapping, quick foreground resume, native typing/presence, previews,
archive search beyond the initial 50 records and cancellation. Seventeen article
and media-counter regressions also pass. Two real local Prosody tests cover an
authenticated TCP blackhole and encrypted messaging after interruption while
retaining identity. The synthetic trust setup tolerates bounded initial PEP
snapshot changes without weakening production trust checks.

The exact final APK survived 62.83 seconds in an API35 emulator with a stable PID
and no crash. Packaged discovery/roster/PubSub/MAM parsing and libsignal JNI checks
pass. Same com.negzero.monogram.beta package and established signer; versionCode
increases to74659. No physical-phone screen control or real-peer test messages.

Desktop frequency, preview and reaction-delta checks pass. A private GTK/D-Bus
fixture confirms visible search feedback under400ms, fetching an older page,
retaining its match and stopping archive continuation after cancellation. Live
peer notification delivery and the reporter’s particular device remain acceptance
checks rather than inferred results from startup tests.
