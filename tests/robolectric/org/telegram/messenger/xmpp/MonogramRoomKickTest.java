package org.telegram.messenger.xmpp;

import static org.junit.Assert.*;
import com.negzero.monogram.xmpp.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class)
public class MonogramRoomKickTest {
    private MonogramStore store;private long self,room,bob;private XmppRooms.State state;
    @Before public void setup() throws Exception {
        android.content.Context context=RuntimeEnvironment.getApplication();org.telegram.messenger.ApplicationLoader.applicationContext=context;
        context.deleteDatabase("room-kick.db");store=new MonogramStore(context,"room-kick.db");
        self=store.peer("alice@example.org");room=store.room("friends@conference.example.org","Alice");
        state=MessageFixture.mixState("friends@conference.example.org","alice-id",true);
        store.roomState(state,self);bob=store.knownPeer("bob@example.org");
    }
    @After public void cleanup() {store.close();RuntimeEnvironment.getApplication().deleteDatabase("room-kick.db");}
    @Test public void nativeUserIdResolvesOnlyItsCurrentRoomOccupantsWithoutChangingLocalMembership() {
        assertEquals(1,store.kickTargets(room,bob,self,state).size());
        assertEquals("friends@conference.example.org/bob-id",store.kickTargets(room,bob,self,state).get(0).address);
        assertEquals(bob,store.knownOccupant("friends@conference.example.org/bob-id"));
        assertThrows(IllegalArgumentException.class,()->store.kickTargets(room,self,self,state));
    }
    @Test public void acknowledgedOfflineMembershipRemovalPreservesOtherMembers() throws Exception {
        java.util.Map<String,String> members=new java.util.LinkedHashMap<>();members.put("alice@example.org","owner");members.put("bob@example.org","member");
        store.roomRoster(room,members);
        store.getWritableDatabase().execSQL("UPDATE room_participants SET active=0 WHERE user=?",new Object[]{bob});
        assertTrue(store.roomMember(-room,bob));assertEquals(2,store.roomFull(room,self).full_chat.participants.participants.size());
        store.roomMembershipRemoved(room,bob);
        assertFalse(store.roomMember(-room,bob));assertTrue(store.roomMember(-room,self));
        assertEquals(1,store.roomFull(room,self).full_chat.participants.participants.size());
    }
    @Test public void staleForeignOrDepartedTargetsCannotRemoveAnotherUser() throws Exception {
        XmppRooms.State other=MessageFixture.mixState("other@conference.example.org","alice-id",true);
        assertThrows(IllegalStateException.class,()->store.kickTargets(room,bob,self,other));
        assertThrows(IllegalStateException.class,()->store.kickTargets(room,bob,self,MessageFixture.mixState("friends@conference.example.org","alice-id",false)));
        store.getWritableDatabase().execSQL("UPDATE room_participants SET active=0 WHERE user=?",new Object[]{bob});
        assertThrows(IllegalStateException.class,()->store.kickTargets(room,bob,self,state));
    }
    @Test public void reusedNicknameWithDifferentRealIdentityIsRejectedAndKickRequestUsesRoomExecutor() {
        ReflectionHelpers.setField(state.occupants.get(1),"realJid","mallory@example.org");
        assertThrows(IllegalStateException.class,()->store.kickTargets(room,bob,self,state));
        org.telegram.tgnet.TLRPC.TL_messages_deleteChatUser request=new org.telegram.tgnet.TLRPC.TL_messages_deleteChatUser();
        assertTrue(ReflectionHelpers.callStaticMethod(MonogramController.class,"roomMutation",ReflectionHelpers.ClassParameter.from(org.telegram.tgnet.TLObject.class,request)));
        assertEquals(bob,store.knownOccupant("friends@conference.example.org/bob-id"));
    }
}
