package org.telegram.messenger.xmpp;
import static org.junit.Assert.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;
import org.telegram.messenger.*;
import org.telegram.tgnet.*;
import com.negzero.monogram.xmpp.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class,shadows={MonogramArchiveSearchTest.Bridge.class,MonogramArchiveSearchTest.Session.class,MonogramArchiveSearchTest.Utility.class,MonogramArchiveSearchTest.Dispatch.class,MonogramArchiveSearchTest.Ui.class})
public class MonogramArchiveSearchTest {
    static MonogramStore store;static long self,peer;static org.jivesoftware.smack.tcp.XMPPTCPConnection connection;
    @Implements(value=MonogramController.class,isInAndroidSdk=false) public static class Bridge {
        @Implementation public void __constructor__(int account){}
        @Implementation protected TLObject handle(TLObject request,String encryption,String poll)throws Exception {
            TLRPC.TL_messages_search q=(TLRPC.TL_messages_search)request;
            return store.search(self,peer,q.q,q.offset_id,q.add_offset,q.limit,0,0,0,q.filter,false,false);
        }
        @Implementation protected void syncOwnReads(boolean reload,boolean reconcile){}
    }
    @Implements(value=XmppSession.class,isInAndroidSdk=false) public static class Session {
        @Implementation public org.jivesoftware.smack.tcp.XMPPTCPConnection connection(){return connection;}
    }
    @Implements(value=Utilities.class,isInAndroidSdk=false) public static class Utility {@Implementation public static void __staticInitializer__(){}}
    @Implements(value=DispatchQueue.class,isInAndroidSdk=false) public static class Dispatch {@Implementation public void postRunnable(Runnable task){task.run();}}
    @Implements(value=AndroidUtilities.class,isInAndroidSdk=false) public static class Ui {
        @Implementation public static void __staticInitializer__(){}
        @Implementation public static void runOnUIThread(Runnable task){task.run();}
    }
    static class Inline extends AbstractExecutorService {
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return Collections.emptyList();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long n,TimeUnit unit){return true;}
    }
    static class Queue extends Inline {final ArrayDeque<Runnable> tasks=new ArrayDeque<>();public void execute(Runnable r){tasks.add(r);}}
    private MonogramController controller;private Queue worker,archive;private Object sync,window,pending;private Class<?> syncType,windowType,requestType;
    private final AtomicReference<TLObject> result=new AtomicReference<>();
    @SuppressWarnings("unchecked") private static <T>T blank(Class<T> type)throws Exception {
        if(type!=org.jivesoftware.smack.tcp.XMPPTCPConnection.class) return org.robolectric.shadow.api.Shadow.newInstanceOf(type);
        Class<?> unsafe=Class.forName("sun.misc.Unsafe");java.lang.reflect.Field field=unsafe.getDeclaredField("theUnsafe");field.setAccessible(true);
        return (T)unsafe.getMethod("allocateInstance",Class.class).invoke(field.get(null),type);
    }
    private static Object construct(Class<?> type,Class<?>[] types,Object... args)throws Exception {java.lang.reflect.Constructor<?> c=type.getDeclaredConstructor(types);c.setAccessible(true);return c.newInstance(args);}
    @Before public void setup()throws Exception {
        ApplicationLoader.applicationContext=RuntimeEnvironment.getApplication();ApplicationLoader.applicationContext.deleteDatabase("archive-search.db");
        store=new MonogramStore(ApplicationLoader.applicationContext,"archive-search.db");self=store.peer("alice@example.org");peer=store.peer("bob@example.org");
        for(int i=0;i<50;i++)store.save(MessageFixture.replyMessage("recent-"+i,"recent-"+i,null,"recent text",true,false,100000L+i,"phone",false,null));
        controller=ReflectionHelpers.callConstructor(MonogramController.class,ReflectionHelpers.ClassParameter.from(int.class,0));worker=new Queue();archive=new Queue();
        ReflectionHelpers.setField(controller,"store",store);ReflectionHelpers.setField(controller,"self",self);ReflectionHelpers.setField(controller,"accountEpoch",3L);
        ReflectionHelpers.setField(controller,"worker",worker);ReflectionHelpers.setField(controller,"cacheWorker",new Inline());ReflectionHelpers.setField(controller,"archiveWorker",archive);
        ReflectionHelpers.setField(controller,"searchRequests",new ConcurrentHashMap<>());ReflectionHelpers.setField(controller,"translationRequests",new ConcurrentHashMap<>());ReflectionHelpers.setField(controller,"pendingSends",new ConcurrentHashMap<>());
        ReflectionHelpers.setStaticField(Utilities.class,"stageQueue",blank(DispatchQueue.class));
        connection=blank(org.jivesoftware.smack.tcp.XMPPTCPConnection.class);ReflectionHelpers.setField(connection,"authenticated",true);
        XmppSession session=blank(XmppSession.class);ReflectionHelpers.setField(controller,"session",session);
        syncType=Class.forName(MonogramController.class.getName()+"$ArchiveSync");windowType=Class.forName(MonogramController.class.getName()+"$ArchiveTask");requestType=Class.forName(MonogramController.class.getName()+"$SearchRequest");
        sync=construct(syncType,new Class<?>[]{XmppSession.class,long.class,String.class},session,3L,"alice@example.org");
        window=construct(windowType,new Class<?>[]{long.class},peer);ReflectionHelpers.setField(window,"loaded",1);ReflectionHelpers.setField(window,"desired",1);
        ((Map<Long,Object>)ReflectionHelpers.getField(sync,"windows")).put(peer,window);ReflectionHelpers.setField(controller,"archiveSync",sync);
        TLRPC.TL_messages_search query=new TLRPC.TL_messages_search();query.peer=new TLRPC.TL_inputPeerUser();query.peer.user_id=peer;query.q="needle";query.limit=1;query.filter=new TLRPC.TL_inputMessagesFilterEmpty();
        RequestDelegate callback=(response,error)->{assertNull(error);result.set(response);};pending=construct(requestType,new Class<?>[]{int.class,long.class,TLRPC.TL_messages_search.class,RequestDelegate.class},9,3L,query,callback);
        ((Map<Integer,Object>)ReflectionHelpers.getField(controller,"searchRequests")).put(9,pending);
    }
    @After public void close(){store.close();RuntimeEnvironment.getApplication().deleteDatabase("archive-search.db");}
    private void start()throws Exception {java.lang.reflect.Method method=MonogramController.class.getDeclaredMethod("searchPage",requestType);method.setAccessible(true);method.invoke(controller,pending);worker.tasks.remove().run();}
    private void finishOlderPage()throws Exception {
        store.save(MessageFixture.replyMessage("older","older",null,"older needle",true,false,50000,"phone",false,null));
        java.lang.reflect.Method method=MonogramController.class.getDeclaredMethod("finishArchivePage",syncType,windowType,String.class,boolean.class);method.setAccessible(true);method.invoke(controller,sync,window,"oldest",true);
    }
    @Test public void searchFindsAnOlderMatchAfterTheInitialFiftyWithoutBlockingTheCaller()throws Exception {
        start();assertNull(result.get());assertEquals(1,archive.tasks.size());
        finishOlderPage();TLRPC.TL_messages_messagesSlice matches=(TLRPC.TL_messages_messagesSlice)result.get();
        assertNotNull(matches);assertEquals("older needle",matches.messages.get(0).message);assertEquals(1,matches.messages.size());
    }
    @Test public void cancellingTheQueryStopsPagingAndDoesNotDeliverStaleResults()throws Exception {
        start();controller.cancelRequest(9);finishOlderPage();assertNull(result.get());assertEquals(1,archive.tasks.size());
    }
}
