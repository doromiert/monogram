package org.telegram.ui;
import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class)
public class MonogramContactsTabTest {
    @Test public void hiddenContactsHaveNoPageAndCallsSettingsProfileRemainAdjacent() {
        assertArrayEquals(new int[]{0,1,2,2,3},positions(true));
        assertArrayEquals(new int[]{0,-1,1,1,2},positions(false));
    }
    private int[] positions(boolean visible) {
        int[] result=new int[5];for(int index=0;index<5;index++) result[index]=MainTabsActivity.tabPosition(index,visible);return result;
    }
}
