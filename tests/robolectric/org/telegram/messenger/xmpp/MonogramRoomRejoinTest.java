package org.telegram.messenger.xmpp;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import com.negzero.monogram.xmpp.XmppSession;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Implementation;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class,shadows=MonogramRoomRejoinTest.Bridge.class)
public class MonogramRoomRejoinTest {
    @Implements(value=MonogramController.class,isInAndroidSdk=false)
    public static class Bridge {
        @Implementation public void __constructor__(int account) {}
    }
    private static final class Queue extends AbstractExecutorService {
        final List<Runnable> jobs=new ArrayList<>();
        public void execute(Runnable job) { jobs.add(job); }
        public void shutdown() {}
        public List<Runnable> shutdownNow() { return new ArrayList<>(); }
        public boolean isShutdown() { return false; }
        public boolean isTerminated() { return false; }
        public boolean awaitTermination(long time,TimeUnit unit) { return false; }
    }
    private MonogramController controller(Queue queue,ConcurrentHashMap<Long,Object> retries) {
        MonogramController controller=ReflectionHelpers.callConstructor(MonogramController.class,ReflectionHelpers.ClassParameter.from(int.class,0));
        ReflectionHelpers.setField(controller,"accountEpoch",1L);
        ReflectionHelpers.setField(controller,"sessionEpoch",1L);
        ReflectionHelpers.setField(controller,"roomWorker",queue);
        ReflectionHelpers.setField(controller,"pendingRoomRejoins",retries);
        return controller;
    }
    private void recover(MonogramController controller,long owner) {
        ReflectionHelpers.callInstanceMethod(controller,"recoverPendingRoom",
            ReflectionHelpers.ClassParameter.from(XmppSession.class,null),
            ReflectionHelpers.ClassParameter.from(long.class,-12L),
            ReflectionHelpers.ClassParameter.from(long.class,owner));
    }
    @Test public void multipleQueuedMessagesCoalesceRoomRecoveryAndLogoutCancelsTheQueuedAttempt() {
        Queue queue=new Queue();ConcurrentHashMap<Long,Object> retries=new ConcurrentHashMap<>();
        MonogramController controller=controller(queue,retries);
        recover(controller,1);recover(controller,1);
        assertEquals(1,queue.jobs.size());assertEquals(1,retries.size());
        retries.clear(); // The real logout/disconnect paths clear the same map.
        queue.jobs.get(0).run();
        assertTrue(retries.isEmpty());assertEquals(1,queue.jobs.size());
    }
    @Test public void oldAccountWorkCannotReplaceOrRemoveTheNewAccountsRecovery() {
        Queue queue=new Queue();ConcurrentHashMap<Long,Object> retries=new ConcurrentHashMap<>();
        MonogramController controller=controller(queue,retries);
        recover(controller,1);Object old=retries.get(-12L);
        ReflectionHelpers.setField(controller,"accountEpoch",2L);
        ReflectionHelpers.setField(controller,"sessionEpoch",2L);
        recover(controller,2);Object current=retries.get(-12L);assertNotSame(old,current);
        recover(controller,1);assertSame(current,retries.get(-12L));
        queue.jobs.get(0).run();assertSame(current,retries.get(-12L));
        assertEquals(2,queue.jobs.size());
    }
}
