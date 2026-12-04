# Sent media must not become the next picker selection (0.2.266)

The shared gallery delegate now captures a sending batch before dismissal for
normal, uncompressed/file and separate-media sends. After creating the native
SendingMediaInfo payloads, it clears only the selection/order/camera collections.
It does not reset those payloads or delete files needed by queued preparation.

A sending draft waits behind the native media-preparation queue, its posted UI
send calls, native storage writes and the draft writer before recovery. The
picker itself remains usable; no network response is required for this fence.
This closes the gap where reopening queried storage before preparation had even
posted the outgoing messages.

Draft acknowledgement uses the captured private owner/batch/item tuple and a
committed outgoing native row joined to its account/dialog/random-ID association.
It handles server ID remapping and completed rows, whose serialization omits
local draft parameters. A missing commit leaves the draft recoverable. Gallery
fallbacks to the document sender retain the same tuple through its existing
metadata-only overload. Upload request, transfer, retry and encryption code are
unchanged.

Desktop constructs a fresh GtkFileDialog in choose_files_in; it does not restore
Android's static selection or this sending-draft manifest. No Rust change is
needed for this Android-specific state leak.

Verification: build and artifact identity/signature checks only. Added unrun
regressions for delayed preparation, completed native rows without serialized
parameters, and preserving an uncommitted selection. No automated/GUI tests,
emulator or device actions were performed, following the user's instructions.
The phone's repeated open/send cycle remains unverified at runtime.
