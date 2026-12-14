package org.telegram.messenger.xmpp;

import static org.junit.Assert.*;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import com.negzero.monogram.xmpp.ReplyReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.telegram.messenger.ApplicationLoader;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class,shadows=MonogramMessageRegressionTest.Device.class)
public class MonogramFastReplyLookupTest {
    @Test public void upgradeBackfillsScopedIdsAndUsesIndexedLookups() throws Exception {
        Context context=RuntimeEnvironment.getApplication();ApplicationLoader.applicationContext=context;
        String name="fast-reply-upgrade.db";context.deleteDatabase(name);
        try(SQLiteDatabase db=SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name),null)) {
            db.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY,peer INTEGER)");
            db.execSQL("CREATE TABLE message_ids(peer INTEGER,outgoing INTEGER,kind TEXT,value TEXT,message INTEGER,namespace INTEGER)");
            db.execSQL("CREATE INDEX message_ids_reply_lookup ON message_ids(peer,kind,value,message)");
            db.execSQL("INSERT INTO message_ids VALUES(2,0,'stanza',?,7,3)",new Object[]{"bob@example.org\noriginal"});
            db.execSQL("INSERT INTO message_ids VALUES(2,0,'origin','unscoped',8,3)");
            db.setVersion(38);
        }
        try(MonogramStore store=new MonogramStore(context,name)) {
            SQLiteDatabase db=store.getReadableDatabase();assertEquals(MonogramStore.SCHEMA_VERSION,db.getVersion());
            try(Cursor row=db.rawQuery("SELECT reply_id FROM message_ids WHERE kind='stanza'",null)) {assertTrue(row.moveToFirst());assertEquals("original",row.getString(0));}
            try(Cursor row=db.rawQuery("SELECT reply_id FROM message_ids WHERE kind='origin'",null)) {assertTrue(row.moveToFirst());assertTrue(row.isNull(0));}
            try(Cursor plan=db.rawQuery("EXPLAIN QUERY PLAN SELECT message FROM message_ids WHERE peer=2 AND kind='stanza' AND reply_id='original'",null)) {
                boolean indexed=false;while(plan.moveToNext())indexed|=plan.getString(3).contains("message_stanza_reply_lookup");assertTrue(indexed);
            }
            try(Cursor plan=db.rawQuery("EXPLAIN QUERY PLAN SELECT id FROM messages WHERE peer=2 AND id>0 ORDER BY id LIMIT 100",null)) {
                boolean indexed=false;while(plan.moveToNext())indexed|=plan.getString(3).contains("message_batch_lookup");assertTrue(indexed);
            }
        } finally {context.deleteDatabase(name);}
    }
    @Test public void ambiguousStanzaIdsAndResourceChecksRemainStrict() throws Exception {
        Context context=RuntimeEnvironment.getApplication();ApplicationLoader.applicationContext=context;
        String name="fast-reply-author.db";context.deleteDatabase(name);
        try(MonogramStore store=new MonogramStore(context,name)) {
            long self=store.peer("alice@example.org"),peer=store.peer("bob@example.org");
            SQLiteDatabase db=store.getWritableDatabase();
            java.lang.reflect.Method resolve=MonogramStore.class.getDeclaredMethod("resolveReply",long.class,long.class,ReplyReference.class);resolve.setAccessible(true);
            java.lang.reflect.Method remember=MonogramStore.class.getDeclaredMethod("rememberMessageId",SQLiteDatabase.class,android.content.ContentValues.class);remember.setAccessible(true);
            for(int i=1;i<=2;i++) {
                db.execSQL("INSERT INTO messages(id,peer,stanza,body,encrypted,outgoing,time) VALUES(?,?,?,?,?,?,0)",new Object[]{i,peer,"row-"+i,"fixture",3,0});
                android.content.ContentValues id=new android.content.ContentValues();id.put("peer",peer);id.put("outgoing",0);id.put("kind","stanza");id.put("value","server"+i+"\nshared-id");id.put("message",i);id.put("namespace",3);remember.invoke(null,db,id);
                db.execSQL("INSERT INTO message_senders(message,sender) VALUES(?,?)",new Object[]{i,"bob@example.org/device"+i});
            }
            assertEquals(0,resolve.invoke(store,peer,self,new ReplyReference("bob@example.org","shared-id",null)));
            assertEquals(1,resolve.invoke(store,peer,self,new ReplyReference("bob@example.org/device1","shared-id",null)));
            assertEquals(0,resolve.invoke(store,peer,self,new ReplyReference("mallory@example.org","shared-id",null)));
        } finally {context.deleteDatabase(name);}
    }
}
