# Mentions-only unread state (0.2.269)

Rooms using Mentions Only remain muted for Telegram's ordinary unread badges and
Exclude Muted Chats folder rule. Existing unread-mention counters provide the
highlighted badge and the exception that includes a mentioned room in that folder.
The notification controller keeps its existing mention-sender override, so ordinary
room messages stay silent while mentions remain eligible for notifications.

Desktop applies the same distinction to its notification policy, gray/accent badge
and folder filtering. It tracks structured own-JID references and whole room-nickname
mentions, excluding code, quotes and URLs from nickname matching. Counts persist,
clear on reads and follow edits/retractions; old unread rows are classified in
background batches. Explicit folder includes/excludes retain their normal precedence.

Verification: builds and source regression coverage; no automated or live-send
tests were executed under the user's standing instruction.
