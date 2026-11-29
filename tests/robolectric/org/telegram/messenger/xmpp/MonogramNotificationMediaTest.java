package org.telegram.messenger.xmpp;
import static org.junit.Assert.*;
import android.content.SharedPreferences;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class,shadows={MonogramNotificationMediaTest.Base.class,MonogramNotificationMediaTest.Account.class,MonogramNotificationMediaTest.Users.class,MonogramNotificationMediaTest.Config.class,MonogramNotificationMediaTest.Text.class,MonogramNotificationMediaTest.Ui.class,MonogramNotificationMediaTest.Notifications.class,MonogramNotificationMediaTest.Objects.class,MonogramNotificationMediaTest.Shared.class})
public class MonogramNotificationMediaTest {
    static SharedPreferences preferences;static AccountInstance account;static MessagesController users;static UserConfig config;
    @Implements(value=SharedConfig.class,isInAndroidSdk=false) public static class Shared {@Implementation public static void __staticInitializer__(){}}
    @Implements(value=BaseController.class,isInAndroidSdk=false) public static class Base {
        @Implementation protected AccountInstance getAccountInstance(){return account;}
        @Implementation protected MessagesController getMessagesController(){return users;}
        @Implementation protected UserConfig getUserConfig(){return config;}
    }
    @Implements(value=AccountInstance.class,isInAndroidSdk=false) public static class Account {
        @Implementation public SharedPreferences getNotificationsSettings(){return preferences;}
    }
    @Implements(value=MessagesController.class,isInAndroidSdk=false) public static class Users extends Base {
        @Implementation public static void __staticInitializer__(){}
        @Implementation public TLRPC.User getUser(Long id){TLRPC.TL_user user=new TLRPC.TL_user();user.id=id;user.first_name="Alice";return user;}
    }
    @Implements(value=UserConfig.class,isInAndroidSdk=false) public static class Config {
        @Implementation public static void __staticInitializer__(){}
        @Implementation public long getClientUserId(){return 1;}
    }
    @Implements(value=LocaleController.class,isInAndroidSdk=false) public static class Text {
        @Implementation public static String getString(int id){return Integer.toString(id);}
    }
    @Implements(value=AndroidUtilities.class,isInAndroidSdk=false) public static class Ui {
        @Implementation public static void __staticInitializer__(){}
        @Implementation public static boolean needShowPasscode(){return false;}
    }
    @Implements(value=NotificationsController.class,isInAndroidSdk=false) public static class Notifications extends Base {
        @Implementation public static void __staticInitializer__(){}
    }
    @Implements(value=MessageObject.class,isInAndroidSdk=false) public static class Objects {
        @Implementation public static void __staticInitializer__(){}
    }
    private static <T>T blank(Class<T> type)throws Exception {
        return org.robolectric.shadow.api.Shadow.newInstanceOf(type);
    }
    @Before public void setup()throws Exception {
        ApplicationLoader.applicationContext=RuntimeEnvironment.getApplication();preferences=ApplicationLoader.applicationContext.getSharedPreferences("media-notifications",0);preferences.edit().clear().commit();
        account=blank(AccountInstance.class);users=blank(MessagesController.class);config=blank(UserConfig.class);SharedConfig.isWaitingForPasscodeEnter=false;
    }
    private String label(TLRPC.MessageMedia media,boolean rich)throws Exception {
        TLRPC.Message message=new TLRPC.TL_message();message.id=2;message.dialog_id=7;message.message="";message.media=media;message.peer_id=new TLRPC.TL_peerUser();message.peer_id.user_id=7;
        if(rich)message.rich_message=new TL_iv.RichMessage();
        MessageObject object=blank(MessageObject.class);object.messageOwner=message;object.messageText="File";object.type=rich ? MessageObject.TYPE_ARTICLE : 1000;
        return blank(NotificationsController.class).getShortStringForMessage(object,new String[1],new boolean[1]);
    }
    @Test public void richCaptionMetadataCannotReplacePhotoVideoOrStickerLabelsWithFile()throws Exception {
        assertEquals(Integer.toString(R.string.AttachPhoto),label(MonogramAttachments.remoteMedia(2,"image.jpg","image/jpeg",100),true));
        TLRPC.MessageMedia video=MonogramAttachments.remoteMedia(2,"video.mp4","video/mp4",100);
        for(TLRPC.DocumentAttribute a:video.document.attributes)if(a instanceof TLRPC.TL_documentAttributeVideo){a.w=1280;a.h=720;}
        assertEquals(Integer.toString(R.string.AttachVideo),label(video,true));
        TLRPC.TL_messageMediaDocument sticker=new TLRPC.TL_messageMediaDocument();sticker.document=new TLRPC.TL_document();sticker.document.mime_type="image/webp";
        sticker.document.attributes.add(new TLRPC.TL_documentAttributeSticker());
        assertEquals(Integer.toString(R.string.AttachSticker),label(sticker,true));
    }
    @Test public void richMessageTextStillHonorsDisabledNotificationPreviews()throws Exception {
        preferences.edit().putBoolean("content_preview_7",false).commit();
        assertNotEquals("File",label(new TLRPC.TL_messageMediaEmpty(),true));
    }
}
