// SPDX-License-Identifier: GPL-3.0-or-later
package org.telegram.ui.Components;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BetaUpdate;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class, qualifiers = "w360dp-h640dp")
public class UpdateReminderTest {
    private static class FakeLoader extends ApplicationLoader {
        boolean downloading;
        @Override public boolean isDownloadingUpdate() { return downloading; }
        @Override public void downloadUpdate() { downloading = true; }
    }

    private static void collect(View view, List<View> controls) {
        if (view instanceof CheckBox || view instanceof ButtonWithCounterView) controls.add(view);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), controls);
        }
    }

    @Test public void actualSheetBlocksDismissAndBackButAllowsUpdate() {
        ApplicationLoader.applicationContext = RuntimeEnvironment.getApplication();
        ApplicationLoader.applicationHandler = new Handler(Looper.getMainLooper());
        FakeLoader fake = new FakeLoader();
        ApplicationLoader.applicationLoaderInstance = fake;
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        for (String action : new String[] {"later", "back", "update"}) {
            UpdateAppAlertDialog sheet = new UpdateAppAlertDialog(activity,
                    new BetaUpdate("0.2.272", 74899, ""), 0);
            sheet.show();
            List<View> controls = new ArrayList<>();
            collect(sheet.getWindow().getDecorView(), controls);
            assertEquals(3, controls.size());
            CheckBox acknowledgement = (CheckBox) controls.get(0);
            View now = controls.get(1), later = controls.get(2);
            assertTrue(acknowledgement.getText().toString().contains("bug reports should be ignored"));
            assertTrue(now.isEnabled());
            assertFalse(acknowledgement.isChecked());
            assertFalse(later.isEnabled());
            sheet.onBackPressed();
            assertFalse(sheet.isDismissed());
            sheet.dismiss();
            assertFalse(sheet.isDismissed());
            acknowledgement.performClick();
            assertTrue(later.isEnabled());
            acknowledgement.performClick();
            assertFalse(later.isEnabled());
            if (action.equals("update")) {
                now.performClick();
                assertTrue(fake.downloading);
            } else {
                acknowledgement.performClick();
                if (action.equals("back")) sheet.onBackPressed();
                else later.performClick();
                assertFalse(fake.downloading);
            }
            assertTrue(sheet.isDismissed());
        }
    }
}
