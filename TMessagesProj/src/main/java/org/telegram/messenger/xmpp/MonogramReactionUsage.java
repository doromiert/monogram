package org.telegram.messenger.xmpp;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

/** Account-local frequency and recency; never publish reaction preferences. */
public final class MonogramReactionUsage {
    private MonogramReactionUsage() {}
    private static SharedPreferences preferences(int account) {
        return ApplicationLoader.applicationContext.getSharedPreferences("monogram-reaction-usage-"+account,Context.MODE_PRIVATE);
    }
    public static List<String> frequent(int account) { return ranked(preferences(account),MonogramController.get(account).accountJid(),false); }
    static synchronized List<String> ranked(SharedPreferences prefs,String owner,boolean recent) {
        ArrayList<String> result=new ArrayList<>();if(owner.isEmpty()) return result;
        JSONObject data=data(prefs,owner);
        for(Iterator<String> keys=data.keys();keys.hasNext();) {
            String emoji=keys.next();org.json.JSONArray usage=data.optJSONArray(emoji);
            if(usage!=null && MonogramReactions.isEmoji(emoji) && (!recent || usage.optLong(1)>prefs.getLong(owner+"\nrecent-cleared",0))) result.add(emoji);
        }
        result.sort((a,b) -> {org.json.JSONArray x=data.optJSONArray(a),y=data.optJSONArray(b);
            int order=Long.compare(y.optLong(recent?1:0),x.optLong(recent?1:0));
            if(order==0) order=Long.compare(y.optLong(1),x.optLong(1));return order!=0 ? order : a.compareTo(b);});
        if(result.size()>100) result.subList(100,result.size()).clear();
        return result;
    }
    private static JSONObject data(SharedPreferences prefs,String owner) {
        try {return new JSONObject(prefs.getString(owner,"{}"));} catch(Exception invalid) {return new JSONObject();}
    }
    static synchronized void record(SharedPreferences prefs,String owner,Collection<String> added,long stamp) {
        if(owner.isEmpty() || added.isEmpty()) return;
        JSONObject data=data(prefs,owner);
        try {
            for(String emoji:new LinkedHashSet<>(added)) if(MonogramReactions.isEmoji(emoji)) {
                org.json.JSONArray old=data.optJSONArray(emoji);
                data.put(emoji,new org.json.JSONArray().put(old==null ? 1 : Math.min(1000000,old.optLong(0)+1)).put(stamp));
            }
            prefs.edit().putString(owner,data.toString()).apply();
        } catch(org.json.JSONException impossible) {throw new IllegalStateException(impossible);}
    }
    static void sent(int account,Collection<String> selected,Collection<String> previous) {
        ArrayList<String> added=new ArrayList<>(selected);added.removeAll(previous);
        record(preferences(account),MonogramController.get(account).accountJid(),added,System.currentTimeMillis());
    }
    static TLObject handle(int account,TLObject request) {
        if(!(request instanceof TLRPC.TL_messages_getTopReactions) && !(request instanceof TLRPC.TL_messages_getRecentReactions)
                && !(request instanceof TLRPC.TL_messages_clearRecentReactions)) return null;
        String owner=MonogramController.get(account).accountJid();SharedPreferences prefs=preferences(account);
        if(request instanceof TLRPC.TL_messages_clearRecentReactions) {
            prefs.edit().putLong(owner+"\nrecent-cleared",System.currentTimeMillis()).apply();return new TLRPC.TL_boolTrue();
        }
        boolean recent=request instanceof TLRPC.TL_messages_getRecentReactions;
        int limit=recent ? ((TLRPC.TL_messages_getRecentReactions)request).limit : ((TLRPC.TL_messages_getTopReactions)request).limit;
        TLRPC.TL_messages_reactions result=new TLRPC.TL_messages_reactions();
        List<String> values=ranked(prefs,owner,recent);
        for(String code:values.subList(0,Math.min(values.size(),Math.max(0,Math.min(100,limit))))) {
            TLRPC.TL_reactionEmoji emoji=new TLRPC.TL_reactionEmoji();emoji.emoticon=code;result.reactions.add(emoji);
        }
        return result;
    }
}
