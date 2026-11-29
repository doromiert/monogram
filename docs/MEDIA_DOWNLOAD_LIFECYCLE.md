# Media download lifecycle

Attachment downloads belong to the account controller rather than the open chat.
Closing and reopening a conversation keeps its active transfer and native progress
registry. Incoming response headers may upgrade a generic file to a photo or video;
both the original native filename and the replacement filename then refer to the
same transfer until it finishes.

Cancelling a download releases its filename so a retry can start immediately. The
cancelled worker can finish later, after the retry has registered that same name.
Cleanup must remove the old job by identity and clear progress only when that
identity still owns the filename. Otherwise the old worker erases the retry's
progress even though its bytes are still downloading. Upload cleanup already
enforced this rule; download cleanup now does too.

`MonogramUploadProgressTest.lateDownloadCompletionPreservesRetryAndMetadataAliasProgress`
covers an old cancelled worker finishing after a retry, preserving the retry's
loading state, byte progress and throttling timestamp, while still removing the
old worker's remaining alias. It also checks that the retry's eventual completion
cleans up both original and metadata-upgraded names. This is an isolated registry
test; it sends no messages or network requests.

Transfers interrupted by a process exit or explicit cancellation still restart
from the beginning. HTTP range resume is not implemented, and an encrypted file
is committed to the cache only after complete authenticated decryption and any
advertised file hashes have been verified.

A manual picture-button tap explicitly enters the XMPP FileLoader route before
updating ImageReceiver. This prevents an unchanged failed image key from
suppressing the retry. A tap during an automatic job promotes that same job to
manual rather than cancelling its existing bytes. If an automatic size policy
already declined it, the promoted request retries without that automatic limit;
the hard byte bound and authenticated decryption remain mandatory. Transfer
errors remain available in Message diagnostics without private URL text.


## Stalled response recovery (0.2.202)

A fresh HTTPS request can stall before any response headers even though TLS has
completed. Android already uses HTTP/1.1; changing protocols does not solve this
case. A download allows two fresh GET connections after transport failures or a
three-second header wait, then keeps the ordinary 15-second connect and
30-second read timeouts on its final attempt. The five-redirect budget is shared
across attempts. The header timer is cancelled as soon as headers arrive, so it
never limits a healthy response body. Progress returns to the native active
zero-byte state while reconnecting, without requiring another tap.

Uploads prepare the exact wire bytes once in an owner-only temporary file, open
a read-only descriptor and unlink the name before sending. This includes the
GCM tag for encrypted uploads. One transport/acknowledgement failure may replay
the same descriptor to the same slot with the same headers. The first attempt's
three-second acknowledgement timer starts only after all wire bytes are written
and flushed; the final attempt retains normal timeouts. Changed plaintext can
never be re-encrypted with the original nonce for replay.

HTTP refusals, TLS errors, cancellation, size violations and authentication or
hash failures are not recovery triggers. No body is committed before existing
integrity checks pass. Recovery is bounded; a service that stalls every attempt
still reports an error. `FileTransferRecoveryTest` covers these boundaries and
byte-identical encrypted replay after source mutation.

## Desktop transfer progress

Desktop now uses the same SFS/OOB metadata and AES-GCM URL profile for direct
plaintext/OMEMO 2 reception and explicit HTTPS downloads. Its native file cards
provide Download/Cancel/Retry/Save As, preserve jobs when leaving a chat, and cancel
on account changes/removal. Authentication, size and advertised supported hashes
are checked before cache commit; file keys never enter the HTTP request fragment
or error output. Cache/export verification and account-separated paths preserve
the same integrity boundary.

The test-only `GenerateFileVectors` exports 32 actual received-wire/model cases and
four actual `FileTransfer` cipher cases (12/16-byte nonce, empty/binary data and
SHA-256/SHA3-256/BLAKE2b-256). They are consumed by desktop's Rust and private
HTTPS/GTK/XMPP checks. Desktop now also implements XEP-0363 direct uploads using
private immutable inputs, provider size checks, four streaming workers, fresh
AES-GCM keys, opaque encrypted slot metadata and explicit Cancel/Retry. Pending
attachments persist across restart without automatic retransmission, and account,
session, encryption and fingerprint checks fence final sends. Native media remains
generic file cards: thumbnail/type upgrades, native media viewer/playback, auto-download settings,
caption edits/forwarding and complete cache management remain open. See
[desktop transfer details](../../desktop/docs/FILE_TRANSFERS.md). No physical
mobile/desktop UI exchange is established by these fixture comparisons.

## Inactive first attempts (0.2.220)

An Android 37 upload sample was inside the HTTPS socket body writer during the
reported stall, then completed through the existing retry. Standalone fresh GETs
to three recent attachment hosts completed in 282–615 ms; the exact remote/network
reason for intermittent stalled connections is not established.

The first upload body now has a five-second inactivity deadline, refreshed only
after a body chunk advances. A timed-out write disconnects and retries once with
a fresh upload slot and the immutable encrypted snapshot. The deadline ends before
waiting for an accepted PUT response, preserving the normal response timeout.
Downloads can similarly recover twice from inactive body reads, with a clean partial
file and fresh cipher per attempt; the final attempt retains the normal timeout.
TLS, integrity, size and HTTP refusal failures remain errors; cancellation never
retries. Retry logs include only stage, inactivity flag and exception class.

Verified by 20 production-boundary transport tests, including actual deadline-driven
blocked read/write fixtures, encrypted snapshot reuse, bounded retries and a slow
accepted PUT. No contact messages are sent by the fixtures.

### Upload acknowledgement diagnosis (0.2.221)

The next physical-phone report logged `upload inactive=false cause=SocketTimeoutException`: the body deadline did not fire. Upload response handling now has its own five-second first-attempt deadline. After an interrupted acknowledgement, HEAD checks the validated slot download URL (without copying PUT credentials): HTTP 200 plus exact encrypted/plain wire length confirms the object is present. If confirmation fails, a bounded fresh-slot retry remains; it never reuses a potentially consumed slot. Connections request `Connection: close` so completed transfers do not leave idle upload connections for reuse. Tests retain a healthy 3.3-second accepted PUT and cover lost-response confirmation without a second upload. Remote/server or network root cause remains unproven until a real stalled response is confirmed.

Actual Android HTTPS validation: `TransferResponseDeviceTest` runs directly from
the released 0.2.221 APK classes in a private Android API36 emulator, using
`tests/https-transfer/server.py` and a temporary local TLS root with SAN10.0.2.2.
The fixture withholds an accepted PUT response and stalls the first encrypted GET
body. Results: accepted-object confirmation6020ms, GET recovery6303ms, healthy
slow PUT3309ms; exact plaintext, one PUT, two bounded GETs, no partial files. This
validates Android socket/disconnect behavior, not the real remote server's cause.
The physical phone was not accessed after the user departed.

### Inconclusive upload confirmation (0.2.231 candidate)

The Android 37 report on 0.2.230 failed in `upload-response` on the second
attempt, after the request body had been written. This precedes sending the
encrypted attachment link. The same video reportedly succeeds with another
Legacy OMEMO contact; the captured evidence does not establish the cause of
that recipient-specific difference or the remote HEAD response.

After both PUT acknowledgements fail, an inconclusive HEAD check now falls back
to a streamed GET of the validated download URL. Recovery requires the exact
wire length and SHA-256 of the immutable uploaded bytes. The digest is computed
during preparation, without another source-file pass. TLS validation, bounded
reads, cancellation and fresh-slot retries remain enforced. Diagnostics retain
response-deadline state, confirmation outcomes and numeric account/message IDs,
without URLs, file keys or contact addresses.

All 24 `FileTransferRecoveryTest` cases pass, including unsupported HEAD with
matching ciphertext and rejection of altered same-length ciphertext. This is a
candidate recovery improvement; the affected contact still needs a live retry.
Desktop uses a separate transport and does not yet implement this exact-byte
readback fallback.

### Durable failure details (0.2.232)

Native Message Details now includes a Failure details entry. It opens the
existing selectable diagnostic dialog with Copy; long-press copies the complete
record too. Metadata reads stay on the cache worker. The account-local store
retains the latest four bounded failure records for up to 512 messages, including
negative Telegram outbox IDs. A successful retry moves those records to the
committed XMPP message ID rather than discarding them.

Upload/download failures retain the fixed transport phase, attempt, recovery and
confirmation outcome, exception class and HTTP failure code. Encryption-preflight
and message-send errors retain their operation and fixed encryption reason or
XMPP condition/type. Received message-error stanzas are associated only with a
matching own wire ID and an expected recipient or server sender. Arbitrary
descriptive server text, raw stanzas, file URLs, credentials and encryption keys
are excluded. Historical failures that were never recorded cannot be recovered.


### Non-destructive upload confirmation (local 0.2.237)

The Android17/API37 0.2.236 motion-photo upload reached the network with12,825,031
ciphertext bytes. Both attempts failed in `upload-response` with the client
`response_deadline=true`; HEAD and GET then returned410. The1s/5s forced PUT
response deadlines were not a reliable indication that a server had failed.
Writing/flushing the body does not establish server-side commit.

A bounded response reader now handles stream close/response headers while the
file worker probes the validated download URL after1s and backs off between
probes. The original PUT remains alive under the normal30s response bound while
the server is still committing. Confirmation uses200 plus exact wire length,
or bounded exact-ciphertext SHA256 readback when HEAD cannot establish presence.
Cancellation closes both pending PUT and confirmation connections. An actual
HTTP refusal/TLS failure still fails closed; a real recoverable transport failure
or409 can obtain one fresh slot and replay the existing immutable ciphertext.
There is no second encryption/nonce reuse with changed source bytes.

Thirty host transport-test executions pass, including a12.8MB pending object
that returns410 until a6.2s commit, blocked stream close, lost ACK readback with
one PUT, cancellation, same-length wrong ciphertext, explicit refusals and TLS
failures. Eleven motion-photo regressions still pass. The remote server's actual
commit timing remains unmeasured; the phone reports prove our prior timers fired,
not why that server failed to acknowledge before them. User acceptance of the
new policy remains pending.

Final APK0.2.237 also passes actual API36 Android HTTPS using its packaged
transport classes and a private synthetic local TLS server: accepted object with
a missing PUT acknowledgement confirmed2021ms; inactive encrypted GET
recovered6303ms; already-stored slow acknowledgement completed1508ms;12.8MB
delayed server commit completed7441ms. Exact decrypted bytes, one PUT per object
and no partial files are asserted. The standalone fixture exits after all checks
so runtime background threads cannot keep the test process alive. The exact
signed afatDebug APK survives63.0s/61PID samples with no app crash or restart.
Identity/key/native baseline/16KiB checks pass. Artifact:
`.state/monogram-0.2.237-arm64.apk`, SHA256
`9f45b75596ae8519f1067f96a64507745dbaca829c92bbe2c5aee9698750bdad`.
Installed over236 preserving phone UID10467; actual server acceptance remains
the user's next check. No GitHub release or real contact-message test was made.

## Cached media and live-chat refresh (0.2.244)

Successfully folded Legacy caption companions retain both their native local ID
and committed server ID. A second native acknowledgement cannot restore the hidden
caption after its deletion notification. Attachment replacement retains freshly
computed local-file availability instead of restoring the old undownloaded state.
Round-video filenames already carried by the authenticated sharing description
select the native circular download placeholder before the bytes arrive.

A cached scroll/reply anchor loads its local chronological window immediately.
It does not wait for MAM before/after requests or restrict cached rows to those
returned by that remote window. Explicit calendar navigation retains archive
queries and cursor validation. The phone baseline waited22.424s for a restored
anchor; the regression refuses any archive-executor task on that cached path.

Received stickers with SHA-256 use an account-private content cache independent
of their download URL. Every hit is verified against the authenticated sharing
metadata; missing hashes retain the URL-specific path. Existing URL caches warm
the new content cache lazily. Ordinary attachments retain their current policy.
Sender upload references are bounded to256 and scoped to account, conversation
and encrypted/plain mode. A two-second HEAD probe must confirm HTTP200 and the
expected wire size (plaintext size plus the AES-GCM tag when encrypted). A miss,
unsupported HEAD, timeout or size mismatch takes the normal fresh-upload path.
No plaintext hash, encryption key fragment, pack manifest or account address is
sent in that probe. Recipients still authenticate/decrypt and verify the bytes;
HEAD establishes availability, not file integrity. Reusing ciphertext is limited
to the same conversation. These caches are local and do not sync remote URLs.

Android's mutable user records are serialized once before allocating a native
buffer: a presence/status change between an earlier size calculation and a second
serialization cannot overflow or leave a truncated profile in the native cache.


### 0.2.245: immediate reopen of an unchanged mobile chat

The 0.2.244 archive fix removed the 22.424-second remote archive wait and restored
complete local history. A later phone trace still showed a 1.969-second initial
page queued behind an older-page load. The Android adapter now retains native
MessageObject snapshots when a chat pauses: up to four chats, each with at most
50 latest rows and 100 rows around the visible anchor. No views or image buffers
are retained by this cache. A matching initial/anchor page is delivered on the
next UI turn, without waiting for disk, message reconstruction, or MAM. Other
pages continue through the normal history path; gaps between the two retained
windows are never combined into a fake contiguous page.

Fresh incoming rows and send acknowledgements invalidate the peer. Download/edit
replacements update retained rows; deletions remove them. Account reset revokes
old fragments as snapshot producers. Presence, theme and wallpaper changes do not
evict these messages. The cache is bounded and process-local; cold process starts,
eviction, new content, and explicit date searches still use the normal loader.
Tests cover retained media/reply state, account isolation, window boundaries,
updates/deletions, and delivery while the history executor rejects all work.
The user confirmed that the same background-change/reopen flow now opens immediately on Android37. This is a qualitative acceptance result, not an instrumented paint-latency measurement.
