# Large local music libraries (0.2.270)

The mobile attachment audio picker previously scanned/transliterated the complete
library in its UI-thread adapter fill, highlighted every matching MessageObject,
and ran a synchronous animated DiffUtil comparison even when an entire library was
replaced. The reported phone exposes 3,224 music rows through MediaStore.
The separate story/profile song picker had the same scan/diff pattern; it now
uses the same background matching and bind-time highlighting for local/profile
sections, with cancellation on dismissal and loading feedback while searching.

Local filtering now runs on searchQueue with a 150 ms debounce and generation
cancellation. A pending query shows the existing loading row immediately. Only the
latest query/library snapshot can publish results, and hiding the picker cancels
pending work. Native search matching and transliteration remain supported with
locale-independent case normalization.

Local search highlighting runs at visible-row bind time. Large libraries (more
than 200 rows) use an ordinary adapter refresh instead of a synchronous animated
diff, including profile-music update notifications. Scroll anchoring, selection,
playback, metadata, native draft restoration and URI-based uploads are retained.
File querying remains on its existing worker and covers remain visible-row-only.

Debug diagnostics report numeric row counts and worker/UI update durations, never
search text or track names. The initial passive phone read found 3,224 tracks;
aggregate frame statistics are not a picker-specific baseline. No before/after
latency improvement is claimed until normal-use diagnostics are available.
Regression sources cover a 10,000-entry filter, cancellation, identity retention
and locale-independent matching; no automated/emulator or interactive test was run
under the user's standing no-test instruction.

Desktop selects audio through the existing native file chooser and does not run
this MediaStore/UniversalAdapter path. No desktop runtime change is needed here.
