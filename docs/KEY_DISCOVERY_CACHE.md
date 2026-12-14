# Encryption discovery cache (0.2.265)

## Device list compatibility in 0.2.271

The Android Classic OMEMO 2 store accepts both device-list slots. Slot 0
contains the raw list and slot 1 stores a versioned snapshot, including an
explicitly empty list. Rejecting slot 1 prevented Classic startup before the
device could process incoming messages. A raw list without a snapshot remains
readable. A missing list and an intentionally empty list remain distinct.
The change preserves existing identities, sessions and keys.

Android and Desktop publish Legacy, OMEMO 2 (PQ) and Classic OMEMO 2 on
login. A failed publication retries independently after 30 seconds with
exponential backoff up to one hour. Resuming a stream retries pending work.
Incoming messages use their envelope's protocol and local keys even if
publication is pending. Blind trust applies independently of the outgoing
version and respects explicit fingerprint rejections.

Both clients check the published Legacy or PQ list before replying when an
authenticated live sender is missing from the cached list. A server-assigned PEP
item ID is a hint to fetch the current list. It cannot grant trust, resurrect
a removed device or replace a list with an old publication. Archive replay
does not trigger this check. See the [sender diagnostics proposal](PROPOSED_XEP_SENDER_CLIENT.md)
for how to identify a sending build even when the recipient lacks a key.

## Trusted-device retention (0.2.268)

Android disables Smack's automatic 28-day own-device expiry and its 400-unanswered-send
recipient cutoff. A quiet device remains eligible while it is published and trusted;
presence is not an authenticated OMEMO activity signal. Successful active-device
decryption updates its last-received timestamp in the same durable transaction.
Explicitly blocked or removed devices remain excluded, and no identities or ratchets
are replaced. Already-expired devices must republish their existing ID using their
normal encryption setup; the update does not blindly resurrect inactive entries.
Desktop Legacy/Classic/PQ do not expire devices by age or unanswered-send count.
Its existing setup merges and republishes its current device ID while retaining keys.

This changes recipient retention, not the hourly metadata-discovery cache below.

Reliability is the first requirement, followed by ease of use and clear UI feedback.

Routine public-key/device discovery uses an hour-long freshness window. This is
on-demand caching, not a timer that polls every contact. Established, trusted
ratchets and authoritative active-device lists remain the fast path for direct
and group sends. Cache expiration never deletes identity keys, private prekeys,
trusted pins, ratchets or historical ciphertext. A failed refresh retains the
last usable records and previously displayed fingerprints.

An undecryptable live incoming message can request fresh public metadata before
the hour expires. Requests coalesce or are throttled to one attempt per peer and
protocol per minute. Archive replay does not cause a refresh storm. Fetching
metadata does not reset a session or make an unverifiable message readable.
Explicit refresh and authenticated PEP changes can also bypass freshness;
blocked and removed devices must not be reintroduced by cached data.

One-time prekeys are different from identity discovery: creating a genuinely new
session still fetches a fresh bundle. A warm session never needs that request.
PQ discovery now reuses each working device independently, even when another
device on the same account has no usable session.

Legacy MUC sending also remembers unavailable devices while the existing blind
trust/Send Anyway policy permits skipping them. A single missing device no
longer forces another timeout on every message. Android post-send recovery
attempts wait an hour between failed lookups instead of running after every
send. Explicit retry or successful failure-triggered discovery reopens that
peer's recovery. Normal strict trust behavior is unchanged.

Room membership is separate from key freshness: complete membership verification
and the final membership check remain required. A slow room server can still
slow an encrypted group send, even with warm keys. There is no claim of zero
network latency for MUC sends.

Desktop Legacy/Classic metadata timestamps and PQ discovery freshness persist in
the existing account-scoped encrypted records. Android retains Legacy/Classic
fingerprint snapshots for the XmppSession lifetime (including reconnects of that
session); PQ freshness and active IDs persist in its existing records. All three
protocols already retain their native keys and ratchets across app restarts.

Validation: signed afatDebug Android build and Rust/Nix package build. Regression
sources cover retained snapshots and expiry preserving keys, ratchets and device
lists. Per user instruction, no tests, VM/emulator runs, UI automation or live
account messages were executed. Runtime latency and delivery improvement remain
unmeasured; the reduction in repeat lookup paths is established by code review.
