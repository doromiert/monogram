package org.telegram.messenger.xmpp;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class)
public class MonogramFeaturedStickersTest {
    @Test public void unsupportedFeaturedCatalogsCompleteInsteadOfRetryingForever() throws Exception {
        Class<?> allocator=Class.forName("sun.misc.Unsafe");
        java.lang.reflect.Field field=allocator.getDeclaredField("theUnsafe");field.setAccessible(true);
        MonogramController controller=(MonogramController)allocator.getMethod("allocateInstance",Class.class).invoke(field.get(null),MonogramController.class);
        for(TLObject request:new TLObject[]{new TLRPC.TL_messages_getFeaturedStickers(),new TLRPC.TL_messages_getFeaturedEmojiStickers()}) {
            TLObject response=ReflectionHelpers.callInstanceMethod(controller,"handle",ReflectionHelpers.ClassParameter.from(TLObject.class,request),
                    ReflectionHelpers.ClassParameter.from(String.class,null),ReflectionHelpers.ClassParameter.from(String.class,null));
            assertTrue("Native loader must receive a catalog, not an error/null retry",response instanceof TLRPC.TL_messages_featuredStickers);
            TLRPC.TL_messages_featuredStickers catalog=(TLRPC.TL_messages_featuredStickers)response;
            assertNotNull(catalog.sets);assertTrue(catalog.sets.isEmpty());assertTrue(catalog.unread.isEmpty());
            assertFalse(catalog.premium);
        }
    }
}
