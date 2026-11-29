package org.telegram.messenger.xmpp;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import org.telegram.messenger.MessageObject;

/** Account-local, bounded snapshots of rendered messages; never retains views or does I/O. */
final class MonogramChatCache {
    static final int CHATS = 4, LATEST = 50, AROUND = 100;
    static final class Page {
        final ArrayList<MessageObject> messages;
        final boolean end;
        Page(List<MessageObject> messages, boolean end) { this.messages = new ArrayList<>(messages); this.end = end; }
    }
    private static final class Window {
        final ArrayList<MessageObject> messages;
        final boolean latest, oldest;
        Window(List<MessageObject> messages, boolean latest, boolean oldest) {
            this.messages = new ArrayList<>(messages); this.latest = latest; this.oldest = oldest;
        }
    }
    private static final class Snapshot {
        final Window latest, around;
        Snapshot(Window latest, Window around) { this.latest = latest; this.around = around; }
    }
    private final LinkedHashMap<Long, Snapshot> chats = new LinkedHashMap<>(CHATS, .75f, true);
    private final LinkedHashMap<Integer, Long> views = new LinkedHashMap<>();

    synchronized void opened(int guid, long peer) {
        views.put(guid, peer);
        while (views.size() > 32) views.remove(views.keySet().iterator().next());
    }
    synchronized void remember(int guid, long peer, List<MessageObject> displayed, int anchor, boolean latest, boolean oldest) {
        if (!Long.valueOf(peer).equals(views.get(guid))) return; // A reset revokes old fragments.
        ArrayList<MessageObject> rows = new ArrayList<>();
        for (MessageObject row : displayed) if (row.getId() != 0 && row.type >= 0 && !row.deleted
                && row.getDialogId() == peer) rows.add(row);
        if (rows.isEmpty()) { chats.remove(peer); return; }
        int at = 0;
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).getId() == anchor) { at = i; break; }
        int start = Math.max(0, Math.min(at - AROUND / 2, rows.size() - AROUND));
        int stop = Math.min(rows.size(), start + AROUND), recent = Math.min(rows.size(), LATEST);
        chats.put(peer, new Snapshot(latest ? new Window(rows.subList(0, recent), true, oldest && recent == rows.size()) : null,
                new Window(rows.subList(start, stop), latest && start == 0, oldest && stop == rows.size())));
        while (chats.size() > CHATS) chats.remove(chats.keySet().iterator().next());
    }
    synchronized Page page(long peer, int offset, int count, int type) {
        if (count <= 0 || count > AROUND) return null;
        Snapshot saved = chats.get(peer);
        if (saved == null) return null;
        if (offset == 0 && (type == 0 || type == 2)) {
            Window window = saved.latest;
            if (window == null || window.messages.size() < count && !window.oldest) return null;
            int end = Math.min(count, window.messages.size());
            return new Page(window.messages.subList(0, end), window.oldest && end == window.messages.size());
        }
        if (offset <= 0 || type != 3) return null; // Date queries and backfill keep their normal path.
        for (Window window : new Window[]{saved.around, saved.latest}) {
            if (window == null) continue;
            for (int i = 0; i < window.messages.size(); i++) if (window.messages.get(i).getId() == offset) {
                int start = Math.max(0, Math.min(i - count / 2, window.messages.size() - count));
                int end = Math.min(window.messages.size(), start + count);
                if (end - start < count && !(window.latest && window.oldest)) return null;
                return new Page(window.messages.subList(start, end), window.oldest && end == window.messages.size());
            }
        }
        return null;
    }
    synchronized void replace(long peer, List<MessageObject> changed, boolean archive) {
        Snapshot saved = chats.get(peer);
        if (saved == null) return;
        for (MessageObject row : changed) {
            boolean found = false;
            for (Window window : new Window[]{saved.latest, saved.around}) if (window != null) {
                for (int i = 0; i < window.messages.size(); i++) if (window.messages.get(i).getId() == row.getId()) {
                    window.messages.set(i, row); found = true;
                }
            }
            // Backfilled older rows need not evict the visible page. Newer unseen rows do.
            if (!found && (!archive || saved.latest != null && !saved.latest.messages.isEmpty()
                    && row.messageOwner.date >= saved.latest.messages.get(0).messageOwner.date)) {
                chats.remove(peer); return;
            }
        }
    }
    synchronized void deleted(Collection<Integer> ids) {
        for (Snapshot saved : chats.values()) for (Window window : new Window[]{saved.latest, saved.around})
            if (window != null) window.messages.removeIf(row -> ids.contains(row.getId()));
    }
    synchronized void invalidate(long peer) { chats.remove(peer); }
    synchronized void clear() { chats.clear(); views.clear(); }
}
