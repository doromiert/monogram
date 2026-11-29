package org.telegram.messenger.xmpp;
import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.telegram.tgnet.TLRPC;
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class)
public class MonogramReactionNotificationsTest {
    private TLRPC.Message target(boolean outgoing) {TLRPC.Message message=new TLRPC.TL_message();message.out=outgoing;message.dialog_id=7;return message;}
    private TLRPC.MessageReactions reactions(long user,String... codes) {
        TLRPC.MessageReactions result=new TLRPC.TL_messageReactions();
        for(String code:codes) {TLRPC.TL_messagePeerReaction r=new TLRPC.TL_messagePeerReaction();r.peer_id=new TLRPC.TL_peerUser();r.peer_id.user_id=user;TLRPC.TL_reactionEmoji emoji=new TLRPC.TL_reactionEmoji();emoji.emoticon=code;r.reaction=emoji;result.recent_reactions.add(r);}return result;
    }
    @Test public void notifyOnlyTheNewEmojiFromAnotherUserOnOurOwnMessage() {
        assertEquals(1,MonogramReactionNotifications.added(target(true),reactions(7,"🔥"),reactions(7,"🔥","🦊"),1,true).size());
        assertTrue(MonogramReactionNotifications.added(target(true),reactions(7,"🔥"),reactions(7,"🔥"),1,true).isEmpty());
        assertTrue(MonogramReactionNotifications.added(target(true),reactions(7,"🔥"),reactions(7),1,true).isEmpty());
    }
    @Test public void archiveCarbonsSelfReactionsAndOtherPeoplesMessagesStaySilent() {
        assertTrue(MonogramReactionNotifications.added(target(true),null,reactions(7,"🔥"),1,false).isEmpty());
        assertTrue(MonogramReactionNotifications.added(target(true),null,reactions(1,"🔥"),1,true).isEmpty());
        assertTrue(MonogramReactionNotifications.added(target(false),null,reactions(7,"🔥"),1,true).isEmpty());
    }
}
