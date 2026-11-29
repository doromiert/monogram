package org.telegram.messenger.xmpp;

import java.util.*;
import org.telegram.tgnet.TLRPC;

/** Only new live reactions to our own messages become notifications. */
final class MonogramReactionNotifications {
    private static String key(TLRPC.MessagePeerReaction reaction) {
        if(reaction.peer_id==null || reaction.peer_id.user_id<=0 || !(reaction.reaction instanceof TLRPC.TL_reactionEmoji)) return null;
        return reaction.peer_id.user_id+"\n"+((TLRPC.TL_reactionEmoji)reaction.reaction).emoticon;
    }
    static List<TLRPC.MessagePeerReaction> added(TLRPC.Message target,TLRPC.MessageReactions before,TLRPC.MessageReactions after,long self,boolean live) {
        ArrayList<TLRPC.MessagePeerReaction> result=new ArrayList<>();
        if(!live || target==null || !target.out || target.dialog_id==self || after==null) return result;
        Set<String> seen=new HashSet<>();
        if(before!=null) for(TLRPC.MessagePeerReaction reaction:before.recent_reactions) seen.add(key(reaction));
        for(TLRPC.MessagePeerReaction reaction:after.recent_reactions) {
            String key=key(reaction);
            if(key!=null && reaction.peer_id.user_id!=self && seen.add(key)) result.add(reaction);
        }
        return result;
    }
}
