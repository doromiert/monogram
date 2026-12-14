// SPDX-License-Identifier: GPL-3.0-or-later
package org.telegram.messenger.xmpp;

import static org.junit.Assert.*;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import com.negzero.monogram.xmpp.*;
import java.util.Map;
import org.jivesoftware.smack.packet.Message;
import org.jivesoftware.smack.util.PacketParserUtils;
import org.jxmpp.jid.impl.JidCreate;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.telegram.messenger.ApplicationLoader;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class,shadows=MonogramMessageRegressionTest.Device.class)
public class MonogramSenderClientTest {
    @Test public void diagnosticsSurviveRestartAndOldRowsStayUnattributed() throws Exception {
        Context context=RuntimeEnvironment.getApplication();
        ApplicationLoader.applicationContext=context;
        String file="sender-client.db";context.deleteDatabase(file);
        int old,local,room;long self;
        org.jxmpp.jid.EntityFullJid own=JidCreate.entityFullFrom("alice@example.org/phone");
        try(MonogramStore store=new MonogramStore(context,file)) {
            self=store.peer("alice@example.org");
            old=store.save(XmppMessage.sent(own,"bob@example.org","old","before",false));
            SQLiteDatabase db=store.getWritableDatabase();
            db.execSQL("ALTER TABLE messages DROP COLUMN sender_client");
            db.setVersion(40);
        }
        try(MonogramStore store=new MonogramStore(context,file)) {
            assertEquals(41,store.getWritableDatabase().getVersion());
            assertEquals("before",store.getMessage(old,self).message);
            assertFalse(store.messageMetadata(old,self).containsKey("client"));
            local=store.save(XmppMessage.sent(own,"bob@example.org","new","after",XmppMessage.Encryption.OMEMO2,null,null)
                    .withSenderClient(SenderClient.mobile("0.2.271","16",2345)));
            Message outer=PacketParserUtils.parseStanza("<message xmlns='jabber:client' from='room@conference.example.org/Bob' to='alice@example.org' type='groupchat' id='post'>"
                    +"<encrypted xmlns='urn:xmpp:omemo:2'><header sid='1234'/><payload>AA==</payload></encrypted>"
                    +"<client xmlns='urn:monogram:client:0' platform='desktop' version='0.3.0' os='ZenOS 26.11' device='1234'/></message>");
            store.room("room@conference.example.org","Alice");
            room=store.saveRoom(XmppRoomMessage.from(outer,JidCreate.entityBareFrom("room@conference.example.org"),
                    own.asEntityBareJid(),"Alice",null,true,false),self);
            assertTrue(room>0);
        }
        try(MonogramStore store=new MonogramStore(context,file)) {
            Map<String,String> mine=store.messageMetadata(local,self);
            assertEquals("after",store.getMessage(local,self).message);
            assertEquals("Monogram Mobile 0.2.271",mine.get("client"));
            assertEquals("2345",mine.get("device"));
            assertEquals("Android 16",mine.get("os"));
            Map<String,String> theirs=store.messageMetadata(room,self);
            assertEquals("Monogram Desktop 0.3.0",theirs.get("client"));
            assertEquals("1234",theirs.get("device"));
            assertEquals("ZenOS 26.11",theirs.get("os"));
        } finally { context.deleteDatabase(file); }
    }

    @Test public void v40BackupRestoresWithoutAcceptingUnrelatedSchemaChanges() throws Exception {
        Context context=RuntimeEnvironment.getApplication();
        String old="backup-before-client.db",fresh="backup-after-client.db";
        context.deleteDatabase(old);context.deleteDatabase(fresh);
        try(MonogramStore prior=new MonogramStore(context,old);MonogramStore destination=new MonogramStore(context,fresh)) {
            int id=prior.save(XmppMessage.sent(JidCreate.entityFullFrom("alice@example.org/phone"),"bob@example.org","before","original",false));
            SQLiteDatabase db=prior.getWritableDatabase();
            db.execSQL("ALTER TABLE messages DROP COLUMN sender_client");
            db.setVersion(40);
            SQLiteDatabase target=destination.getWritableDatabase();
            db.execSQL("CREATE TABLE unrelated(a INTEGER)");
            assertThrows(java.io.IOException.class,()->MonogramBackupDatabase.restoreIntoEmpty(db,target,MonogramBackupDatabase.Scope.HISTORY,"alice@example.org",value->value));
            db.execSQL("DROP TABLE unrelated");
            MonogramBackupDatabase.restoreIntoEmpty(db,target,MonogramBackupDatabase.Scope.HISTORY,"alice@example.org",value->value);
            long self=destination.peer("alice@example.org");
            assertEquals("original",destination.getMessage(id,self).message);
            assertThrows(java.io.IOException.class,()->MonogramBackupDatabase.restoreIntoEmpty(db,target,MonogramBackupDatabase.Scope.HISTORY,"alice@example.org",value->value));
            assertEquals("original",destination.getMessage(id,self).message);
            assertFalse(destination.messageMetadata(id,self).containsKey("client"));
        } finally { context.deleteDatabase(old);context.deleteDatabase(fresh); }
    }
}
