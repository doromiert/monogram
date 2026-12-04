package org.telegram.messenger.xmpp;

import static org.junit.Assert.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;
import org.telegram.SQLite.*;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class,shadows={
    MonogramMediaDraftsTest.Account.class,MonogramMediaDraftsTest.App.class,
    MonogramMediaDraftsTest.Ui.class,MonogramMediaDraftsTest.Caption.class,
    MonogramMediaDraftsTest.NativeMessage.class,MonogramSentMediaHandoffTest.Storage.class,
    MonogramSentMediaHandoffTest.Database.class,MonogramSentMediaHandoffTest.Cursor.class,
    MonogramSentMediaHandoffTest.Queue.class,MonogramSentMediaHandoffTest.Preparation.class})
public class MonogramSentMediaHandoffTest {
    private MonogramMediaDraftsTest fixture;
    private static boolean committed;
    private static final long RANDOM=846293L;
    private static final BlockingQueue<Runnable> preparation=new LinkedBlockingQueue<>();
    @Implements(value=DispatchQueue.class,isInAndroidSdk=false)
    public static class Queue {
        @Implementation public boolean postRunnable(Runnable action){action.run();return true;}
    }
    @Implements(value=MessagesStorage.class,isInAndroidSdk=false)
    public static class Storage {
        @Implementation public static void __staticInitializer__(){}
        @Implementation public static MessagesStorage getInstance(int account){return Shadow.newInstanceOf(MessagesStorage.class);}
        @Implementation public DispatchQueue getStorageQueue(){return Shadow.newInstanceOf(DispatchQueue.class);}
        @Implementation public SQLiteDatabase getDatabase(){return Shadow.newInstanceOf(SQLiteDatabase.class);}
        @Implementation public void getMonogramDraftReferences(java.util.function.Consumer<Set<String>> result){result.accept(Collections.emptySet());}
    }
    @Implements(value=SQLiteDatabase.class,isInAndroidSdk=false)
    public static class Database {
        @Implementation public SQLiteCursor queryFinalized(String sql,Object... args){
            assertTrue(sql.contains("INNER JOIN randoms_v2"));assertTrue(sql.contains("m.out=1"));
            assertEquals(2,args.length);assertEquals(42L,((Number)args[0]).longValue());assertEquals(RANDOM,((Number)args[1]).longValue());
            return Shadow.newInstanceOf(SQLiteCursor.class);
        }
    }
    @Implements(value=SQLiteCursor.class,isInAndroidSdk=false)
    public static class Cursor {
        private boolean consumed;
        @Implementation public boolean next(){boolean row=!consumed && committed;consumed=true;return row;}
        @Implementation public void dispose(){}
    }
    @Implements(value=SendMessagesHelper.class,isInAndroidSdk=false)
    public static class Preparation {
        @Implementation public static void __staticInitializer__(){}
        @Implementation public static void afterMediaPreparation(Runnable ready){preparation.add(ready);}
    }
    @Before public void setup(){fixture=new MonogramMediaDraftsTest();fixture.setup();committed=false;preparation.clear();}
    @After public void cleanup()throws Exception{fixture.close();}
    private void writes()throws Exception{
        ((ExecutorService)ReflectionHelpers.getStaticField(MonogramMediaDrafts.class,"WRITER")).submit(()->{}).get(5,TimeUnit.SECONDS);
    }
    @SuppressWarnings("unchecked") private MonogramMediaDrafts.Session draft()throws Exception{
        MediaController.PhotoEntry photo=ReflectionHelpers.callInstanceMethod(fixture,"photo",ReflectionHelpers.ClassParameter.from(int.class,7),ReflectionHelpers.ClassParameter.from(boolean.class,true));
        MonogramMediaDrafts.Session session=ReflectionHelpers.callInstanceMethod(fixture,"save",ReflectionHelpers.ClassParameter.from(long.class,42L),ReflectionHelpers.ClassParameter.from(List.class,Collections.singletonList(photo)),ReflectionHelpers.ClassParameter.from(boolean.class,true));
        SendMessagesHelper.SendingMediaInfo info=new SendMessagesHelper.SendingMediaInfo();session.tag(info,photo);
        message=new TLRPC.TL_message();message.out=true;message.dialog_id=42;message.id=-1;message.random_id=RANDOM;message.params=info.params;
        writes();return session;
    }
    private TLRPC.Message message;
    @Test public void completedNativeSendClearsDraftWithoutSerializedParams()throws Exception{
        MonogramMediaDrafts.Session session=draft();committed=true;
        MonogramMediaDrafts.accepted(0,message);writes();
        assertFalse(session.owner.manifest().getBaseFile().exists());
        assertTrue(new java.io.File(session.owner.directory(),"assets").isDirectory());
    }
    @Test public void reopeningWaitsForPreparationAndDoesNotRestoreTheQueuedSend()throws Exception{
        MonogramMediaDrafts.Session old=draft();old.pickerClosed();
        MonogramMediaDrafts.Session fresh=MonogramMediaDrafts.bind(0,42,ignored->{});
        AtomicReference<MonogramMediaDrafts.Restored> result=new AtomicReference<>();CountDownLatch done=new CountDownLatch(1);
        fresh.restore(found->{result.set(found);done.countDown();});
        Runnable ready=preparation.poll(5,TimeUnit.SECONDS);assertNotNull(ready);assertNull(result.get());
        committed=true;MonogramMediaDrafts.accepted(0,message);writes();ready.run();
        assertTrue(done.await(5,TimeUnit.SECONDS));assertTrue(result.get().photos.isEmpty());
    }
    @Test public void uncommittedPreparationRetainsTheRecoverableSelection()throws Exception{
        MonogramMediaDrafts.Session session=draft();MonogramMediaDrafts.accepted(0,message);writes();
        assertTrue(session.owner.manifest().getBaseFile().exists());
        AtomicReference<MonogramMediaDrafts.Restored> result=new AtomicReference<>();CountDownLatch done=new CountDownLatch(1);
        session.restore(found->{result.set(found);done.countDown();});
        Runnable ready=preparation.poll(5,TimeUnit.SECONDS);assertNotNull(ready);ready.run();
        assertTrue(done.await(5,TimeUnit.SECONDS));assertEquals(1,result.get().photos.size());
    }
}
