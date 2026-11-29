package org.telegram.messenger.xmpp;
import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class)
public class MonogramReactionUsageTest {
    @Test public void frequencySurvivesRestartAndRemainsDistinctFromRecencyAndOtherAccounts() {
        android.content.SharedPreferences prefs=RuntimeEnvironment.getApplication().getSharedPreferences("usage-test",0);
        prefs.edit().clear().commit();
        MonogramReactionUsage.record(prefs,"alice",Arrays.asList("🔥","🔥"),10);
        MonogramReactionUsage.record(prefs,"alice",Collections.singleton("🔥"),20);
        MonogramReactionUsage.record(prefs,"alice",Collections.singleton("🦊"),30);
        assertEquals(Arrays.asList("🔥","🦊"),MonogramReactionUsage.ranked(prefs,"alice",false));
        assertEquals(Arrays.asList("🦊","🔥"),MonogramReactionUsage.ranked(prefs,"alice",true));
        assertTrue(MonogramReactionUsage.ranked(prefs,"bob",false).isEmpty());
        prefs.edit().putLong("alice\nrecent-cleared",30).commit();
        assertTrue(MonogramReactionUsage.ranked(prefs,"alice",true).isEmpty());
        assertEquals(2,MonogramReactionUsage.ranked(RuntimeEnvironment.getApplication().getSharedPreferences("usage-test",0),"alice",false).size());
    }
}
