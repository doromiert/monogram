package org.telegram.messenger.xmpp;

import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class,shadows=MonogramMediaDraftsTest.NativeMessage.class)
public class MonogramChatCacheTest {
    private MessageObject message(long peer,int id) {
        MessageObject object=new MessageObject(0,new TLRPC.TL_message(),false,false);
        object.messageOwner=new TLRPC.TL_message();object.messageOwner.id=id;
        object.messageOwner.dialog_id=peer;object.messageOwner.date=id;object.type=0;
        return object;
    }
    private ArrayList<MessageObject> rows(long peer,int count) {
        ArrayList<MessageObject> rows=new ArrayList<>();
        for(int id=count;id>0;id--)rows.add(message(peer,id));return rows;
    }
    @Test public void reopenUsesRenderedObjectsWithoutLosingLocalMediaOrReplyState() {
        MonogramChatCache cache=new MonogramChatCache();ArrayList<MessageObject> rows=rows(12,150);
        MessageObject sticker=rows.get(0);sticker.mediaExists=true;sticker.attachPathExists=true;
        sticker.messageOwner.attachPath="/private/sticker.webp";sticker.replyMessageObject=rows.get(1);
        cache.opened(1,12);cache.remember(1,12,rows,150,true,false);
        MonogramChatCache.Page page=cache.page(12,0,25,2);assertEquals(25,page.messages.size());
        assertSame(sticker,page.messages.get(0));assertTrue(page.messages.get(0).mediaExists);
        assertSame(rows.get(1),page.messages.get(0).replyMessageObject);assertFalse(page.end);
        page.messages.clear();assertEquals(25,cache.page(12,0,25,2).messages.size());
    }
    @Test public void anchorAndLatestWindowsNeverJoinAcrossMissingHistory() {
        MonogramChatCache cache=new MonogramChatCache();cache.opened(1,-12);
        cache.remember(1,-12,rows(-12,1000),400,true,false);
        MonogramChatCache.Page around=cache.page(-12,400,50,3);assertEquals(50,around.messages.size());
        assertEquals(425,around.messages.get(0).getId());assertEquals(376,around.messages.get(49).getId());
        assertEquals(1000,cache.page(-12,0,25,2).messages.get(0).getId());
        assertNull(cache.page(-12,700,50,3));assertNull(cache.page(-12,0,100,2));
        assertNull(cache.page(-12,400,50,4));assertNull(cache.page(-12,400,50,0));
    }
    @Test public void changesDeleteAndReplaceCachedRowsWhileOlderBackfillDoesNotEvict() {
        MonogramChatCache cache=new MonogramChatCache();cache.opened(1,12);
        cache.remember(1,12,rows(12,10),10,true,true);
        MessageObject downloaded=message(12,8);downloaded.mediaExists=true;
        cache.replace(12,Collections.singletonList(downloaded),false);
        cache.replace(12,Collections.singletonList(message(12,-20)),true);
        cache.deleted(Arrays.asList(10,9));MonogramChatCache.Page page=cache.page(12,0,25,2);
        assertEquals(8,page.messages.size());assertSame(downloaded,page.messages.get(0));assertTrue(page.end);
        cache.replace(12,Collections.singletonList(message(12,11)),true);assertNull(cache.page(12,0,25,2));
    }
    @Test public void accountResetRevokesOldFragmentsAndCachesAreBounded() {
        MonogramChatCache cache=new MonogramChatCache();cache.opened(1,12);
        cache.remember(1,12,rows(12,10),10,true,true);cache.clear();
        cache.remember(1,12,rows(12,10),10,true,true);assertNull(cache.page(12,0,25,2));
        for(int peer=1;peer<=MonogramChatCache.CHATS+1;peer++) {
            cache.opened(peer,peer);cache.remember(peer,peer,rows(peer,200),150,true,false);
        }
        assertNull(cache.page(1,0,25,2));assertNotNull(cache.page(5,0,25,2));
        cache.invalidate(5);assertNull(cache.page(5,0,25,2));
    }
    @Test public void partialOldWindowCannotPretendToContainLatestOrForeignRows() {
        MonogramChatCache cache=new MonogramChatCache();cache.opened(1,12);
        ArrayList<MessageObject> rows=rows(12,10);rows.add(message(99,100));
        MessageObject header=message(12,0);rows.add(header);rows.get(2).deleted=true;
        cache.remember(1,12,rows,8,false,true);assertNull(cache.page(12,0,25,2));
        assertNull(cache.page(99,0,25,2));assertNull(cache.page(12,8,25,3));
        assertEquals(5,cache.page(12,7,5,3).messages.size());
    }
}
