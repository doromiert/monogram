package org.telegram.messenger.xmpp;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Local-library filtering belongs on searchQueue, never in the adapter's UI-thread fill. */
public final class MonogramAudioSearch {
    private MonogramAudioSearch() {}
    public static ArrayList<MediaController.AudioEntry> filter(List<MediaController.AudioEntry> entries,String query,BooleanSupplier cancelled) {
        String q=query.trim().toLowerCase(Locale.ROOT),transliterated=AndroidUtilities.translitSafe(q);
        ArrayList<MediaController.AudioEntry> found=new ArrayList<>();
        for(MediaController.AudioEntry entry:entries) {
            if(Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) return null;
            if(q.isEmpty() || matches(entry.author,q,transliterated) || matches(entry.title,q,transliterated)) found.add(entry);
        }
        return cancelled.getAsBoolean() ? null : found;
    }
    private static boolean matches(String value,String query,String transliterated) {
        if(value==null) return false;
        String lower=value.toLowerCase(Locale.ROOT);
        if(lower.startsWith(query) || lower.contains(" "+query)) return true;
        String translated=AndroidUtilities.translitSafe(lower);
        return translated.startsWith(transliterated) || translated.contains(" "+transliterated);
    }
    public static ArrayList<MessageObject> filterMessages(List<MessageObject> entries,String query,BooleanSupplier cancelled) {
        String q=query.toLowerCase(Locale.ROOT),transliterated=AndroidUtilities.translitSafe(q);
        ArrayList<MessageObject> found=new ArrayList<>();
        for(MessageObject entry:entries) {
            if(Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) return null;
            if(q.isEmpty() || matches(entry.getMusicTitle(),q,transliterated) || matches(entry.getMusicAuthor(),q,transliterated)) found.add(entry);
        }
        return cancelled.getAsBoolean() ? null : found;
    }
}
