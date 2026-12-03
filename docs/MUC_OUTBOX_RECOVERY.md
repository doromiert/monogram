## Android 0.2.264: recover queued sends after a failed room rejoin

Based on the shipped 0.2.258 source snapshot. When an authenticated account has
a queued group message but its autojoin room is not joined, the outbox now
requests that room on the existing room worker instead of calling the already
connected account's restore path. Recovery is coalesced per room, fenced to the
account/session generation, prioritized between background room joins, and
limited to three attempts with 3s/6s backoff. Successful rejoin resumes the normal
send path; repeated failure marks deferred messages retryable with room-rejoin
diagnostics. Leaving the room or changing sessions cancels recovery. MIX refresh
never re-subscribes a channel. Encryption, trust and recipient checks are retained.

Desktop's existing room-preparation path emits a visible Failed/NotJoined result
rather than keeping Android's unscheduled pending entry. No shared wire-format
change or desktop runtime change is needed for this Android outbox bug.
Validation: signed afatDebug build and APK identity checks; no automated, emulator
or live-message tests at the user's direction. Phone installation is authorized.
