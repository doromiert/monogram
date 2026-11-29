package org.telegram.messenger.xmpp;
import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;
import org.telegram.tgnet.ConnectionsManager;
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class,shadows={MonogramForegroundReconnectTest.Bridge.class,MonogramForegroundReconnectTest.Connection.class})
public class MonogramForegroundReconnectTest {
    static MonogramController bridge;static int checks,restores;
    @Implements(value=MonogramController.class,isInAndroidSdk=false)
    public static class Bridge {
        @Implementation public void __constructor__(int account) {}
        @Implementation public static MonogramController get(int account) {return bridge;}
        @Implementation public void networkChanged() {checks++;}
        @Implementation public void restore() {restores++;}
    }
    @Implements(value=ConnectionsManager.class,isInAndroidSdk=false)
    public static class Connection {
        @Implementation public static void __staticInitializer__() {}
        @Implementation public void __constructor__(int account) {}
    }
    @Test public void quickCloseAndReopenChecksTheAuthenticatedSocketRatherThanAssumingItIsAlive() {
        bridge=ReflectionHelpers.callConstructor(MonogramController.class,ReflectionHelpers.ClassParameter.from(int.class,0));
        ConnectionsManager connection=ReflectionHelpers.callConstructor(ConnectionsManager.class,ReflectionHelpers.ClassParameter.from(int.class,0));
        org.telegram.messenger.BuildVars.LOGS_ENABLED=false;checks=restores=0;
        ReflectionHelpers.setField(connection,"appResumeCount",1);
        connection.setAppPaused(true,false);connection.setAppPaused(false,false);
        assertEquals(1,checks);assertEquals(0,restores);
        assertEquals(0,connection.getPauseTime());
    }
}
