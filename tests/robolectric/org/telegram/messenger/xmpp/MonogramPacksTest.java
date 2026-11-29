package org.telegram.messenger.xmpp;

import static org.junit.Assert.*;
import android.content.Context;
import com.negzero.monogram.xmpp.FileShare;
import java.io.File;
import java.util.ArrayList;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk=36,application=android.app.Application.class,
        shadows={MonogramPacksTest.Account.class, MonogramPacksTest.App.class, MonogramPacksTest.Ui.class, MonogramPacksTest.PackUi.class, MonogramPacksTest.EmojiUi.class,MonogramPacksTest.Vault.class,MonogramPacksTest.Logging.class})
public class MonogramPacksTest {
    static String jid;
    static MonogramController controller;
    @Implements(value=MonogramController.class,isInAndroidSdk=false)
    public static class Account {
        @Implementation public static MonogramController get(int account) { return controller; }
        @Implementation public String accountJid() { return jid; }
    }
    // Pack-save error callbacks must run without bootstrapping the native logger/AppCenter.
    @Implements(value=org.telegram.messenger.FileLog.class,isInAndroidSdk=false)
    public static class Logging {
        @Implementation public static void e(Throwable failure) { failure.printStackTrace(System.err); }
        @Implementation public static void e(String text) { System.err.println(text); }
    }
    @Implements(value=ApplicationLoader.class,isInAndroidSdk=false)
    public static class App { @Implementation public static void __staticInitializer__() {} }
    @Implements(value=org.telegram.messenger.AndroidUtilities.class,isInAndroidSdk=false)
    public static class Ui {
        @Implementation public static void __staticInitializer__() {}
        @Implementation public static void runOnUIThread(Runnable action) { action.run(); }
        @Implementation public static void runOnUIThread(Runnable action, long delay) { action.run(); }
    }
    @Implements(value=MonogramPacks.class,isInAndroidSdk=false)
    public static class PackUi {
        public static int refreshes;
        @Implementation public static void refresh(int account) {refreshes++;}
        @Implementation protected static org.json.JSONObject request(String token,String method,String key,String value,MonogramPacks.Request operation) throws Exception {
            if(method.equals("getStickerSet")) {
                if(value.equals("Broken")) throw new java.io.IOException("fixture failure");
                org.json.JSONArray items=new org.json.JSONArray();
                for(int i:remoteIndices) items.put(new org.json.JSONObject().put("file_id",String.valueOf(i)).put("file_unique_id","fixture-"+i).put("emoji","🙂"));
                return new org.json.JSONObject().put("result",new org.json.JSONObject().put("name",value).put("title",value).put("sticker_type",remoteEmojis ? "custom_emoji" : "regular").put("stickers",items));
            }
            fileRequests.incrementAndGet();
            int now=networkActive.incrementAndGet();networkPeak.accumulateAndGet(now,Math::max);
            try {
                parallelReady.countDown();
                if(!parallelReady.await(5,java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException("Downloads were serialized");
                return new org.json.JSONObject().put("result",new org.json.JSONObject().put("file_path",value+".png"));
            } finally { networkActive.decrementAndGet(); }
        }
        @Implementation protected static byte[] download(String url,int limit,MonogramPacks.Request operation) {
            return java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=");
        }
    }
    static volatile int[] remoteIndices;
    static boolean remoteEmojis;
    static java.util.concurrent.atomic.AtomicInteger fileRequests=new java.util.concurrent.atomic.AtomicInteger();
    static java.util.concurrent.CountDownLatch parallelReady;
    static java.util.concurrent.atomic.AtomicInteger networkActive=new java.util.concurrent.atomic.AtomicInteger(),networkPeak=new java.util.concurrent.atomic.AtomicInteger();
    @Implements(value=AccountVault.class,isInAndroidSdk=false)
    public static class Vault {
        @Implementation protected String encrypt(String value) { return "fixture"; }
        @Implementation protected String decrypt(String value) { return "fixture"; }
    }
    @Implements(value=org.telegram.ui.Components.AnimatedEmojiDrawable.class,isInAndroidSdk=false)
    public static class EmojiUi { @Implementation public static void clearMonogramPacks(int account) {} }
    @Before public void setup() {
        ApplicationLoader.applicationContext=RuntimeEnvironment.getApplication();
        ApplicationLoader.applicationLoaderInstance=new ApplicationLoader();
        controller=Shadow.newInstanceOf(MonogramController.class); jid="alice@example.org";
        remoteIndices=new int[]{0,1,2,3,4,5,6,7};remoteEmojis=false;fileRequests.set(0);parallelReady=new java.util.concurrent.CountDownLatch(0);
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test public void packScopeKeepsLegacyBytesAndTracksAccountChanges() throws Exception {
        java.lang.reflect.Method scope=MonogramPacks.class.getDeclaredMethod("scope",int.class);scope.setAccessible(true);
        for(String address:new String[]{"alice@example.org","bob@example.org",""}) {
            jid=address;String expected="0-";
            for(byte value:java.security.MessageDigest.getInstance("SHA-256").digest(address.getBytes(java.nio.charset.StandardCharsets.UTF_8)))expected+=String.format(java.util.Locale.ROOT,"%02x",value&255);
            assertEquals(expected,scope.invoke(null,0));
            assertSame("Repeated frame reads must reuse the scope string",scope.invoke(null,0),scope.invoke(null,0));
        }
        jid="alice@example.org";assertNotEquals(scope.invoke(null,0),scope.invoke(null,1));
    }

    @Test public void gifStickerRetainsBothFramesAndArchiveRoundTrips() throws Exception {
        jid="gif-sticker@example.org";
        byte[] gif=java.util.Base64.getDecoder().decode("R0lGODlhAgACAPAAAP8AAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQACgAAACwAAAAAAgACAAACAoRRACH5BAAPAAAALAAAAAACAAIAgAAA/wAAAAIChFEAOw==");
        android.net.Uri uri=android.net.Uri.parse("content://pack-fixture/animated.gif");
        org.robolectric.Shadows.shadowOf(ApplicationLoader.applicationContext.getContentResolver()).registerInputStream(uri,new java.io.ByteArrayInputStream(gif));
        java.util.concurrent.CountDownLatch saved=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<String> error=new java.util.concurrent.atomic.AtomicReference<>();
        MonogramPacks.saveSticker(0,0,"Animations",uri,"Two frames","🙂",failure->{error.set(failure);saved.countDown();});
        assertTrue(saved.await(10,java.util.concurrent.TimeUnit.SECONDS));assertNull(error.get());
        java.util.Map<?,?> cache=ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE");cache.clear();
        MonogramPacks.Pack pack=MonogramPacks.packs(0).get(0);
        assertEquals("image/gif",pack.items.get(0).mime);
        TLRPC.Document document=MonogramPacks.document(0,pack.items.get(0).id);
        assertArrayEquals(gif,java.nio.file.Files.readAllBytes(new File(document.localPath).toPath()));
        assertTrue(MessageObject.isVideoStickerDocument(document));assertTrue(MessageObject.isStickerDocument(document));assertFalse(MessageObject.isGifDocument(document));
        assertEquals(org.telegram.messenger.FileLoader.IMAGE_TYPE_ANIMATION,MonogramStickers.localThumbnail(document.thumbs.get(0),document).imageType);
        File directory=new File(document.localPath).getParentFile(),archive=File.createTempFile("gif-test-",".xmsp");
        File staging=java.nio.file.Files.createTempDirectory("gif-pack-").toFile();
        MonogramPackArchive.write(pack,directory,archive,()->{});
        MonogramPacks.Pack imported=MonogramPackArchive.read(archive,staging,()->{},(name,done,total)->{});
        assertEquals("image/gif",imported.items.get(0).mime);
        assertArrayEquals(gif,java.nio.file.Files.readAllBytes(new File(staging,imported.items.get(0).file).toPath()));
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test public void pairedArchiveUpdatesKeepNativeIdsAndDoNotDuplicatePacks()throws Exception {
        jid="sync-packs@example.org";File directory=java.nio.file.Files.createTempDirectory("paired-native-pack").toFile();
        byte[] png=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=");java.nio.file.Files.write(new File(directory,"opaque.png").toPath(),png);
        MonogramPacks.Pack source=new MonogramPacks.Pack();source.name="My stickers";source.source="local:fixture";source.syncId="aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
        MonogramPacks.Item item=new MonogramPacks.Item();item.name="Wave";item.emoji="👋";item.mime="image/png";item.file="opaque.png";item.width=item.height=1;item.syncId="11111111-1111-4111-8111-111111111111";source.items.add(item);
        File archive=new File(directory,"paired.xmsp");MonogramPackArchive.write(source,directory,archive,()->{});MonogramPacks.Pack first=MonogramPacks.importSyncArchive(0,archive,source.syncId);
        source.name="Renamed stickers";item.emoji="👍";MonogramPackArchive.write(source,directory,archive,()->{});MonogramPacks.Pack second=MonogramPacks.importSyncArchive(0,archive,source.syncId);
        assertEquals(first.id,second.id);assertEquals(first.items.get(0).id,second.items.get(0).id);assertEquals("Renamed stickers",second.name);assertEquals("👍",second.items.get(0).emoji);assertEquals(1,MonogramPacks.packs(0).size());
        java.util.Map<?,?> cache=ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE");cache.clear();assertEquals(source.syncId,MonogramPacks.packs(0).get(0).syncId);
    }
    @Test public void recentAndFavoriteGifCollectionsPersistIndependentlyPerAccount() throws Exception {
        jid="gif-library@example.org";
        org.json.JSONObject image=new org.json.JSONObject().put("url","https://media0.giphy.com/media/example/giphy.gif").put("width","2").put("height","2");
        org.json.JSONObject entry=new org.json.JSONObject().put("id","example").put("images",new org.json.JSONObject().put("original",image));
        TLRPC.BotInlineResult gif=MonogramGiphy.parse(new org.json.JSONObject().put("data",new org.json.JSONArray().put(entry)),false).results.get(0);
        assertTrue(MonogramGiphy.remember(0,gif));assertTrue(MonogramGiphy.setFavorite(0,gif,true));
        assertEquals(1,MonogramGiphy.library(0,false).size());assertEquals(1,MonogramGiphy.library(0,true).size());
        assertEquals(gif.content.url,MonogramGiphy.library(0,true).get(0).content.url);
        assertTrue(MonogramGiphy.removeRecent(0,gif));assertTrue(MonogramGiphy.library(0,false).isEmpty());assertTrue(MonogramGiphy.isFavorite(0,gif));
        assertTrue(MonogramGiphy.remember(0,gif));assertTrue(MonogramGiphy.setFavorite(0,gif,false));
        assertEquals(1,MonogramGiphy.library(0,false).size());assertTrue(MonogramGiphy.library(0,true).isEmpty());
        jid="other-gif-library@example.org";assertTrue(MonogramGiphy.library(0,false).isEmpty());
        jid="gif-library@example.org";assertEquals(1,MonogramGiphy.library(0,false).size());
        TLRPC.TL_document local=new TLRPC.TL_document();local.id=123;local.mime_type="image/gif";local.file_reference=new byte[0];
        File file=File.createTempFile("gif-local-",".gif");local.localPath=file.getAbsolutePath();
        assertTrue(MonogramGiphy.setFavorite(0,local,true));
        assertEquals(local.localPath,MonogramGiphy.library(0,true).get(0).document.localPath);
    }
    @Test public void exportedPackKeepsNzspNameInDocumentsUi() {
        android.content.Intent intent=MonogramPacks.exportIntent("Friends/Pack.xmsp");
        assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT,intent.getAction());
        assertEquals("application/vnd.monogram.sticker-pack",intent.getType());
        assertEquals("Friends_Pack.nzsp",intent.getStringExtra(android.content.Intent.EXTRA_TITLE));
        assertTrue(intent.hasCategory(android.content.Intent.CATEGORY_OPENABLE));
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test public void archiveImportUsesFreshNativeIdsAndFailurePreservesInstalledPack() throws Exception {
        jid="archive@example.org";
        MonogramPacks.Pack original=new MonogramPacks.Pack();original.id=0x4d50000300000001L;original.name="Friends";original.source="local:archive";
        MonogramPacks.Item item=new MonogramPacks.Item();item.id=0x4d50000300000002L;item.name="Wave";item.emoji="👋";item.mime="image/png";item.file="original.png";item.width=item.height=1;original.items.add(item);
        String scope=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"scope",ReflectionHelpers.ClassParameter.from(int.class,0));
        File directory=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"directory",ReflectionHelpers.ClassParameter.from(String.class,scope));directory.mkdirs();
        byte[] image=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=");
        java.nio.file.Files.write(new File(directory,item.file).toPath(),image);
        ArrayList<MonogramPacks.Pack> packs=new ArrayList<>();packs.add(original);
        ReflectionHelpers.callStaticMethod(MonogramPacks.class,"write",ReflectionHelpers.ClassParameter.from(String.class,scope),ReflectionHelpers.ClassParameter.from(ArrayList.class,packs));
        java.util.concurrent.CountDownLatch exported=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<File> archive=new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> error=new java.util.concurrent.atomic.AtomicReference<>();
        MonogramPacks.exportArchive(0,original.id,(file,failure)->{archive.set(file);error.set(failure);exported.countDown();});
        assertTrue(exported.await(10,java.util.concurrent.TimeUnit.SECONDS));assertNull(error.get());assertNotNull(archive.get());
        for(int pass=0;pass<2;pass++) {
            android.net.Uri uri=android.net.Uri.parse("content://pack-fixture/archive"+pass);
            byte[] input=pass==0 ? java.nio.file.Files.readAllBytes(archive.get().toPath()) : new byte[]{1,2,3};
            org.robolectric.Shadows.shadowOf(ApplicationLoader.applicationContext.getContentResolver()).registerInputStream(uri,new java.io.ByteArrayInputStream(input));
            java.util.concurrent.CountDownLatch imported=new java.util.concurrent.CountDownLatch(1);
            // Do not count the previous job's terminal snapshot as this import's completion.
            java.util.concurrent.atomic.AtomicBoolean active=new java.util.concurrent.atomic.AtomicBoolean();
            MonogramPacks.ImportObserver observer=progress->{if(progress.active)active.set(true);else if(active.get())imported.countDown();};
            MonogramPacks.addImportObserver(0,observer);MonogramPacks.startArchiveImport(0,uri);
            assertTrue(imported.await(10,java.util.concurrent.TimeUnit.SECONDS));MonogramPacks.removeImportObserver(0,observer);
            assertEquals(2,MonogramPacks.packs(0).size());
            assertEquals(pass==0,MonogramPacks.importProgress(0).complete);
        }
        assertTrue(archive.get().getName().endsWith(".nzsp"));
        MonogramPacks.Pack restored=MonogramPacks.packs(0).get(0);
        assertNotEquals(original.id,restored.id);assertNotEquals(item.id,restored.items.get(0).id);
        assertEquals(item.name,restored.items.get(0).name);assertTrue(restored.privatePack);assertFalse(restored.connected);
        assertTrue(restored.source.startsWith("xmsp:"));assertNotNull(MonogramPacks.document(0,restored.items.get(0).id));archive.get().delete();
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test public void namedStickerCanBeCreatedAndAddedToAnExistingPack() throws Exception {
        jid="named-sticker@example.org";
        for(int pass=0;pass<2;pass++) {
            byte[] image=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=");
            android.net.Uri uri=android.net.Uri.parse("content://pack-fixture/named"+pass);
            org.robolectric.Shadows.shadowOf(ApplicationLoader.applicationContext.getContentResolver()).registerInputStream(uri,new java.io.ByteArrayInputStream(image));
            long id=pass==0 ? 0 : MonogramPacks.packs(0).get(0).id;
            java.util.concurrent.CountDownLatch saved=new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicReference<String> error=new java.util.concurrent.atomic.AtomicReference<>();
            MonogramPacks.saveSticker(0,id,"Friends",uri,"Wave "+pass,"👋",failure->{error.set(failure);saved.countDown();});
            assertTrue(saved.await(10,java.util.concurrent.TimeUnit.SECONDS));assertNull(error.get());
            java.util.Map<?,?> cache=ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE");cache.clear();
            ArrayList<MonogramPacks.Pack> packs=MonogramPacks.packs(0);assertEquals(1,packs.size());
            assertEquals(pass+1,packs.get(0).items.size());
            assertEquals("Wave "+pass,packs.get(0).items.get(pass).name);
            assertEquals("👋",packs.get(0).items.get(pass).emoji);
            if(pass>0) assertEquals(id,packs.get(0).id);
        }
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test public void packFileOpensUninstalledAndPreservesExistingLibraryOnInvalidInput() throws Exception {
        jid="pack-file-open@example.org";
        String scope=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"scope",ReflectionHelpers.ClassParameter.from(int.class,0));
        File directory=new File(ApplicationLoader.applicationContext.getFilesDir(),"monogram-packs/"+scope);assertTrue(directory.mkdirs());
        MonogramPacks.Pack original=new MonogramPacks.Pack();original.id=0x4d50000100000000L;original.name="Friends";original.source="local:fixture";
        MonogramPacks.Item artwork=new MonogramPacks.Item();artwork.id=0x4d50000100000001L;artwork.name="Wave";artwork.emoji="👋";artwork.mime="image/png";original.items.add(artwork);
        MonogramPacks.Item item=original.items.get(0);item.file="opaque.png";item.width=item.height=1;
        byte[] png=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=");
        java.nio.file.Files.write(new File(directory,item.file).toPath(),png);
        File archive=new File(ApplicationLoader.applicationContext.getCacheDir(),"friends.pack");
        MonogramPackArchive.write(original,directory,archive,()->{});
        for(int attempt=0;attempt<2;attempt++) {
            android.net.Uri uri=android.net.Uri.parse("content://pack-fixture/open/"+attempt);
            byte[] bytes=attempt==0 ? java.nio.file.Files.readAllBytes(archive.toPath()) : new byte[]{1,2,3};
            org.robolectric.Shadows.shadowOf(ApplicationLoader.applicationContext.getContentResolver()).registerInputStream(uri,new java.io.ByteArrayInputStream(bytes));
            java.util.concurrent.CountDownLatch done=new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicReference<MonogramPacks.Pack> opened=new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.atomic.AtomicReference<String> error=new java.util.concurrent.atomic.AtomicReference<>();
            MonogramPacks.openArchive(0,uri,false,(pack,failure)->{opened.set(pack);error.set(failure);done.countDown();});
            assertTrue(done.await(10,java.util.concurrent.TimeUnit.SECONDS));
            if(attempt==0){assertNull(error.get());assertNotNull(opened.get());assertFalse(opened.get().installed);
                TLRPC.TL_inputStickerSetID input=new TLRPC.TL_inputStickerSetID();input.id=opened.get().id;
                assertNotNull(MonogramPacks.find(0,input));assertEquals(original.name,MonogramPacks.find(0,input).set.title);
            }else {assertNotNull(error.get());assertNull(opened.get());}
            assertEquals(1,MonogramPacks.packs(0).size());
        }
        MonogramPacks.Pack preview=MonogramPacks.packs(0).get(0);
        MonogramPacks.installed(0,preview.id,true);assertTrue(MonogramPacks.pack(0,preview.id).installed);
    }
    @Test public void fileManagerIntentsResolveWithMimeOpaqueUrisAndWithoutMime() throws Exception {
        File manifest=new File("src/main/AndroidManifest.xml");
        if(!manifest.isFile())manifest=new File("TMessagesProj/src/main/AndroidManifest.xml");
        org.w3c.dom.Document xml=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifest);
        java.util.ArrayList<android.content.IntentFilter> filters=new java.util.ArrayList<>();
        org.w3c.dom.NodeList nodes=xml.getElementsByTagName("intent-filter");
        for(int n=0;n<nodes.getLength();n++) {
            android.content.IntentFilter filter=new android.content.IntentFilter();
            org.w3c.dom.NodeList children=nodes.item(n).getChildNodes();
            for(int c=0;c<children.getLength();c++)if(children.item(c) instanceof org.w3c.dom.Element) {
                org.w3c.dom.Element child=(org.w3c.dom.Element)children.item(c);
                String tag=child.getTagName();String name=child.getAttribute("android:name");
                if(tag.equals("action"))filter.addAction(name);
                if(tag.equals("category"))filter.addCategory(name);
                if(!tag.equals("data"))continue;
                String type=child.getAttribute("android:mimeType");if(!type.isEmpty())filter.addDataType(type);
                String scheme=child.getAttribute("android:scheme");if(!scheme.isEmpty())filter.addDataScheme(scheme);
                String host=child.getAttribute("android:host");if(!host.isEmpty())filter.addDataAuthority(host,null);
                String pattern=child.getAttribute("android:pathPattern").replace("\\\\","\\");if(!pattern.isEmpty())filter.addDataPath(pattern,android.os.PatternMatcher.PATTERN_SIMPLE_GLOB);
            }
            filters.add(filter);
        }
        String[][] cases={{"content://docs/document/123","application/vnd.monogram.sticker-pack"},
                {"content://docs/document/123","application/octet-stream"},
                {"content://files/friends.pack","application/zip"},{"file:///sdcard/friends.pack",null},
                {"content://files/emoji.nzsp","application/octet-stream"},{"file:///sdcard/emoji.xmsp",null}};
        for(String[] item:cases) {
            android.net.Uri uri=android.net.Uri.parse(item[0]);boolean matched=false;
            for(android.content.IntentFilter filter:filters)if(filter.match(android.content.Intent.ACTION_VIEW,item[1],uri.getScheme(),uri,
                    java.util.Collections.singleton(android.content.Intent.CATEGORY_DEFAULT),"pack-test")>=0)matched=true;
            assertTrue("No file association for "+item[0]+" type="+item[1],matched);
        }
    }
    @Test public void packFileRecognitionAcceptsAliasesButDoesNotClaimOtherDocuments() {
        for(String name:new String[]{"friends.pack","emoji.NZSP","cats.XmSp"})assertTrue(org.telegram.ui.MonogramPackFiles.isPack(name,"application/octet-stream"));
        assertTrue(org.telegram.ui.MonogramPackFiles.isPack("opaque.bin","application/vnd.monogram.sticker-pack"));
        for(String name:new String[]{"x.pack.exe","photo.png","pack",""})assertFalse(org.telegram.ui.MonogramPackFiles.isPack(name,"application/zip"));
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test public void customEmojiNameAndFallbackAreIndependentAndPersist() throws Exception {
        jid="named-emoji@example.org";byte[] png=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=");
        android.net.Uri uri=android.net.Uri.parse("content://pack-fixture/custom-name");org.robolectric.Shadows.shadowOf(ApplicationLoader.applicationContext.getContentResolver()).registerInputStream(uri,new java.io.ByteArrayInputStream(png));
        java.util.concurrent.CountDownLatch ready=new java.util.concurrent.CountDownLatch(1);java.util.concurrent.atomic.AtomicReference<String> failure=new java.util.concurrent.atomic.AtomicReference<>();
        MonogramPacks.create(0,"Custom",true,new java.util.ArrayList<>(java.util.Collections.singletonList(uri)),e->{failure.set(e);ready.countDown();});assertTrue(ready.await(10,java.util.concurrent.TimeUnit.SECONDS));assertNull(failure.get());
        MonogramPacks.Pack pack=MonogramPacks.packs(0).get(0);MonogramPacks.Item item=pack.items.get(0);String original=item.emoji;
        MonogramPacks.rename(0,pack.id,item.id,"NVIDIA",false);assertEquals(original,MonogramPacks.pack(0,pack.id).items.get(0).emoji);
        MonogramPacks.rename(0,pack.id,item.id,"😺",true);java.util.Map<?,?> cache=ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE");cache.clear();
        item=MonogramPacks.pack(0,pack.id).items.get(0);assertEquals("NVIDIA",item.name);assertEquals("😺",item.emoji);assertEquals("NVIDIA",MonogramPacks.namedEmojis(0,":nvid",false).get(item.id));
        TLRPC.TL_inputStickerSetID input=new TLRPC.TL_inputStickerSetID();input.id=pack.id;assertEquals("nvidia",MonogramPacks.find(0,input).keywords.get(0).keyword.get(0));
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test public void replaceKeepsPositionAndOldDocumentsAndFailurePreservesThePack() throws Exception {
        jid="replace-sticker@example.org";
        byte[] image=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=");
        long packId=0,oldId=0,neighborId=0,replacementId=0;File oldFile=null;byte[] oldBytes=null;
        for(int pass=0;pass<5;pass++) {
            android.net.Uri uri=android.net.Uri.parse("content://pack-fixture/replace"+pass);
            org.robolectric.Shadows.shadowOf(ApplicationLoader.applicationContext.getContentResolver()).registerInputStream(uri,
                    new java.io.ByteArrayInputStream(pass==4 ? new byte[]{1,2,3} : image));
            java.util.concurrent.CountDownLatch saved=new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicReference<String> error=new java.util.concurrent.atomic.AtomicReference<>();
            MonogramPacks.Callback done=failure->{error.set(failure);saved.countDown();};
            if(pass<2) MonogramPacks.saveSticker(0,packId,"Friends",uri,"Sticker "+pass,"🙂",done);
            else MonogramPacks.replaceSticker(0,packId,pass==3 ? 123L : pass==4 ? replacementId : oldId,uri,"Edited","👋",done);
            assertTrue(saved.await(10,java.util.concurrent.TimeUnit.SECONDS));
            if(pass<3) assertNull(error.get());else assertNotNull(error.get());
            java.util.Map<?,?> cache=ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE");cache.clear();
            if(pass==0) {
                MonogramPacks.Pack pack=MonogramPacks.packs(0).get(0);packId=pack.id;oldId=pack.items.get(0).id;
                oldFile=new File(MonogramPacks.document(0,oldId).localPath);oldBytes=java.nio.file.Files.readAllBytes(oldFile.toPath());
            } else if(pass==1) neighborId=MonogramPacks.pack(0,packId).items.get(1).id;
            else {
                MonogramPacks.Pack pack=MonogramPacks.pack(0,packId);
                assertEquals(2,pack.items.size());assertEquals(neighborId,pack.items.get(1).id);
                assertNotEquals(oldId,pack.items.get(0).id);assertEquals("Edited",pack.items.get(0).name);assertEquals("👋",pack.items.get(0).emoji);
                assertNotNull(MonogramPacks.document(0,oldId));assertEquals(oldFile,new File(MonogramPacks.document(0,oldId).localPath));
                assertArrayEquals(oldBytes,java.nio.file.Files.readAllBytes(oldFile.toPath()));
                assertEquals("Sticker 0",MonogramPacks.stickerName(0,oldId));
                assertEquals("Edited",MonogramPacks.stickerName(0,pack.items.get(0).id));
                assertEquals(1,MonogramPacks.sets(0,false).size());
                if(pass==2) replacementId=pack.items.get(0).id;
                else assertEquals(replacementId,pack.items.get(0).id);
            }
        }
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test public void metadataPrecedesArtworkAndArchivePreservesPlaceholderIdsAndOrder() throws Exception {
        jid="metadata@example.org";String scope=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"scope",ReflectionHelpers.ClassParameter.from(int.class,0));
        File directory=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"directory",ReflectionHelpers.ClassParameter.from(String.class,scope));directory.mkdirs();
        byte[] png=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=");
        ArrayList<MonogramPacks.Pack> packs=new ArrayList<>();
        for(int i=0;i<2;i++){MonogramPacks.Pack pack=new MonogramPacks.Pack();pack.id=0x4d50006000000001L+i;pack.name="Pack "+i;pack.source="local:fixture";MonogramPacks.Item item=new MonogramPacks.Item();item.id=0x4d50007000000001L+i;item.name="Wave";item.emoji="👋";item.mime="image/png";item.file="fixture"+i+".png";item.width=item.height=1;pack.items.add(item);packs.add(pack);java.nio.file.Files.write(new File(directory,item.file).toPath(),png);}
        ReflectionHelpers.callStaticMethod(MonogramPacks.class,"write",ReflectionHelpers.ClassParameter.from(String.class,scope),ReflectionHelpers.ClassParameter.from(ArrayList.class,packs));
        MonogramPacks.Pack tagged=MonogramPacks.syncTag(0,packs.get(0).id);org.json.JSONObject metadata=MonogramPacks.syncMetadata(tagged);File archive=MonogramPacks.exportSyncArchive(0,tagged);
        packs.remove(0);ReflectionHelpers.callStaticMethod(MonogramPacks.class,"write",ReflectionHelpers.ClassParameter.from(String.class,scope),ReflectionHelpers.ClassParameter.from(ArrayList.class,packs));new File(directory,tagged.items.get(0).file).delete();
        MonogramPacks.Pack pending=MonogramPacks.importSyncMetadata(0,metadata);assertTrue(pending.syncPending);assertThrows(java.io.IOException.class,()->MonogramPacks.exportSyncArchive(0,pending));assertTrue(MonogramPacks.document(0,pending.items.get(0).id).monogramSyncPending);assertFalse(new File(MonogramPacks.document(0,pending.items.get(0).id).localPath).exists());
        MonogramPacks.reorder(0,false,java.util.Arrays.asList(packs.get(0).id,pending.id));
        MonogramPacks.Pack ready=MonogramPacks.importSyncArchive(0,archive,tagged.syncId);assertFalse(ready.syncPending);assertEquals(pending.id,ready.id);assertEquals(pending.items.get(0).id,ready.items.get(0).id);assertEquals(packs.get(0).id,MonogramPacks.packs(0).get(0).id);assertTrue(new File(MonogramPacks.document(0,ready.items.get(0).id).localPath).isFile());assertFalse(MonogramPacks.document(0,ready.items.get(0).id).monogramSyncPending);
        archive.delete();
    }
    @Test public void syncedPackOrderUsesStableIdsAndWaitsForMissingPacks() throws Exception {
        jid="sync-order@example.org";
        String scope=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"scope",ReflectionHelpers.ClassParameter.from(int.class,0));
        ArrayList<MonogramPacks.Pack> packs=new ArrayList<>();
        for(int i=0;i<5;i++){
            MonogramPacks.Pack pack=new MonogramPacks.Pack();pack.id=0x4d50005000000001L+i;pack.syncId=java.util.UUID.randomUUID().toString();
            pack.name="Pack "+i;pack.source="local:fixture";pack.emojis=i==1||i==4;pack.installed=i!=3;
            MonogramPacks.Item item=new MonogramPacks.Item();item.id=0x4d50006000000001L+i;item.name="Emoji";item.emoji="🙂";item.mime="image/png";item.file="art.png";item.width=item.height=1;pack.items.add(item);packs.add(pack);
        }
        ReflectionHelpers.callStaticMethod(MonogramPacks.class,"write",ReflectionHelpers.ClassParameter.from(String.class,scope),ReflectionHelpers.ClassParameter.from(ArrayList.class,packs));
        org.json.JSONObject order=new org.json.JSONObject().put("stickers",new org.json.JSONArray().put(packs.get(2).syncId).put(packs.get(0).syncId)).put("emojis",new org.json.JSONArray().put(packs.get(4).syncId).put(packs.get(1).syncId));
        assertTrue(MonogramPacks.applySyncOrder(0,order));
        ((java.util.Map<?,?>)ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE")).clear();
        ArrayList<MonogramPacks.Pack> restored=MonogramPacks.packs(0);int[] expected={2,4,0,3,1};
        for(int i=0;i<expected.length;i++)assertEquals(packs.get(expected[i]).id,restored.get(i).id);
        assertEquals(packs.get(4).syncId,MonogramPacks.syncOrder(0).getJSONArray("emojis").getString(0));
        order.getJSONArray("stickers").put(java.util.UUID.randomUUID().toString());assertFalse(MonogramPacks.applySyncOrder(0,order));
        assertEquals(packs.get(2).id,MonogramPacks.packs(0).get(0).id);
    }
    @Test public void packOrderSurvivesRestartWithoutMovingEmojiOrHiddenPacks() throws Exception {
        jid="order@example.org";
        String scope=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"scope",ReflectionHelpers.ClassParameter.from(int.class,0));
        ArrayList<MonogramPacks.Pack> packs=new ArrayList<>();
        for(int i=0;i<5;i++) {
            MonogramPacks.Pack pack=new MonogramPacks.Pack();pack.id=0x4d50003000000001L+i;
            pack.name="Pack "+i;pack.source="local:fixture";pack.emojis=i==1;pack.installed=i!=3;
            MonogramPacks.Item item=new MonogramPacks.Item();item.id=0x4d50004000000001L+i;
            item.name="Sticker";item.emoji="🙂";item.mime="image/png";item.file="artwork.png";item.width=item.height=1;pack.items.add(item);
            packs.add(pack);
        }
        ReflectionHelpers.callStaticMethod(MonogramPacks.class,"write",ReflectionHelpers.ClassParameter.from(String.class,scope),ReflectionHelpers.ClassParameter.from(ArrayList.class,packs));
        MonogramPacks.reorder(0,false,java.util.Arrays.asList(packs.get(4).id,packs.get(4).id,123L,packs.get(0).id));
        java.util.Map<?,?> cache=ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE");cache.clear();
        ArrayList<MonogramPacks.Pack> restored=MonogramPacks.packs(0);
        int[] expected={4,1,0,3,2};
        for(int i=0;i<5;i++) {
            assertEquals(packs.get(expected[i]).id,restored.get(i).id);
            assertEquals(packs.get(expected[i]).items.get(0).id,restored.get(i).items.get(0).id);
        }
        assertEquals(packs.get(4).id,MonogramPacks.sets(0,false).get(0).set.id);
        assertEquals(packs.get(1).id,MonogramPacks.sets(0,true).get(0).set.id);
        jid="order-other@example.org";assertTrue(MonogramPacks.packs(0).isEmpty());
    }
    @Test public void detachAndNativeEditsPersistWithoutStickerOrPackCountCaps() throws Exception {
        jid="editor@example.org";
        String scope=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"scope",ReflectionHelpers.ClassParameter.from(int.class,0));
        ArrayList<MonogramPacks.Pack> packs=new ArrayList<>();
        for(int p=0;p<105;p++) {
            MonogramPacks.Pack pack=new MonogramPacks.Pack();pack.id=0x4d50001000000000L+p+1;
            pack.name="Pack "+p;pack.source="https://t.me/addstickers/Pack_"+p;pack.connected=p==0;
            for(int i=0;i<(p==0 ? 260 : 1);i++) {
                MonogramPacks.Item item=new MonogramPacks.Item();item.id=0x4d50002000000000L+p*1000+i+1;
                item.name="Sticker "+i;item.emoji="🙂";item.mime="image/png";item.file="artwork.png";item.width=item.height=1;pack.items.add(item);
            }
            packs.add(pack);
        }
        ReflectionHelpers.callStaticMethod(MonogramPacks.class,"write",ReflectionHelpers.ClassParameter.from(String.class,scope),ReflectionHelpers.ClassParameter.from(ArrayList.class,packs));
        long id=packs.get(0).id,first=packs.get(0).items.get(0).id,last=packs.get(0).items.get(259).id;
        try { MonogramPacks.rename(0,id,0,"Changed",false);fail("Connected pack was edited"); } catch(IllegalStateException expected) {}
        MonogramPacks.detach(0,id);
        MonogramPacks.Pack detached=MonogramPacks.pack(0,id);
        assertFalse(detached.connected);assertFalse(MonogramPacks.telegramSource(detached));
        assertEquals(260,detached.items.size());assertEquals(first,detached.items.get(0).id);
        assertEquals("artwork.png",detached.items.get(0).file);
        MonogramPacks.rename(0,id,0,"My pack",false);
        MonogramPacks.rename(0,id,last,"My sticker",false);
        MonogramPacks.rename(0,id,last,"👋",true);
        MonogramPacks.moveItem(0,id,last,0);
        MonogramPacks.removeItem(0,id,first);
        java.util.Map<?,?> cache=ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE");cache.clear();
        detached=MonogramPacks.pack(0,id);
        assertEquals(105,MonogramPacks.packs(0).size());assertEquals(259,detached.items.size());
        assertEquals("My pack",detached.name);assertEquals(last,detached.items.get(0).id);
        assertEquals("My sticker",detached.items.get(0).name);assertEquals("👋",detached.items.get(0).emoji);
        TLRPC.TL_inputStickerSetID input=new TLRPC.TL_inputStickerSetID();input.id=id;
        assertTrue(MonogramPacks.find(0,input).set.creator);
        jid="other@example.org";assertNull(MonogramPacks.pack(0,id));
    }
    @Test public void bulkQueueContinuesAfterFailureAndDownloadsFourAtATimeInOriginalOrder() throws Exception {
        jid="bulk@example.org";parallelReady=new java.util.concurrent.CountDownLatch(4);networkActive.set(0);networkPeak.set(0);
        MonogramPacks.saveToken(0,"123456:abcdefghijklmnopqrstuvwx");
        java.util.concurrent.CountDownLatch finished=new java.util.concurrent.CountDownLatch(1);
        MonogramPacks.ImportObserver observer=progress->{if(!progress.active) finished.countDown();};
        MonogramPacks.addImportObserver(0,observer);
        try {
            MonogramPacks.startImport(0,"https://t.me/addstickers/First\nhttps://t.me/addstickers/Broken\nhttps://t.me/addstickers/Last");
            assertTrue(finished.await(15,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(4,networkPeak.get());assertEquals(0,networkActive.get());
            assertEquals(2,MonogramPacks.packs(0).size());
            for(MonogramPacks.Pack pack:MonogramPacks.packs(0)) {
                assertEquals(8,pack.items.size());
                for(int i=0;i<8;i++) assertEquals("Item "+(i+1),pack.items.get(i).name);
            }
            assertTrue(MonogramPacks.importProgress(0).error.contains("2 / 3 packs imported"));
        } finally { MonogramPacks.removeImportObserver(0,observer); }
    }
    private static void finishImport(Runnable start) throws Exception {
        start.run(); java.util.concurrent.CountDownLatch finished=new java.util.concurrent.CountDownLatch(1);
        MonogramPacks.ImportObserver observer=state->{if(!state.active) finished.countDown();};
        MonogramPacks.addImportObserver(0,observer);
        try {
            assertTrue(finished.await(15,java.util.concurrent.TimeUnit.SECONDS));
            assertNull(MonogramPacks.importProgress(0).error);assertTrue(MonogramPacks.importProgress(0).complete);
        } finally { MonogramPacks.removeImportObserver(0,observer); }
    }
    @Test public void telegramResyncReusesFilesPreservesOrderAndRetainsRemovedReferences() throws Exception {
        jid="telegram-updates@example.org";
        MonogramPacks.saveToken(0,"123456:abcdefghijklmnopqrstuvwx");
        finishImport(()->MonogramPacks.startImport(0,"https://t.me/addstickers/Updates"));
        MonogramPacks.Pack original=MonogramPacks.packs(0).get(0);long id=original.id;
        assertTrue(original.connected);assertFalse(original.autoSync);assertEquals(8,fileRequests.get());
        long removedId=original.items.get(0).id;String removedPath=MonogramPacks.document(0,removedId).localPath;
        ArrayList<Long> retained=new ArrayList<>();for(int i=1;i<8;i++) retained.add(original.items.get(i).id);
        MonogramPacks.autoSync(0,id,true);
        remoteIndices=new int[]{7,6,5,4,3,2,1,8};
        finishImport(()->MonogramPacks.resync(0,id));
        MonogramPacks.Pack updated=MonogramPacks.pack(0,id);
        assertEquals(9,fileRequests.get());assertTrue(updated.autoSync);assertTrue(updated.lastSync>0);assertEquals("",updated.syncError);
        assertEquals(8,updated.items.size());
        for(int i=0;i<7;i++) assertEquals(retained.get(i).longValue(),updated.items.get(i).id);
        assertEquals("fixture-8",updated.items.get(7).remoteId);
        assertNotNull(MonogramPacks.document(0,removedId));assertEquals(removedPath,MonogramPacks.document(0,removedId).localPath);
        assertTrue(new File(removedPath).isFile());assertEquals(1,MonogramPacks.sets(0,false).size());
        MonogramPacks.maybeAutoSync(0);assertEquals(9,fileRequests.get());
        java.util.Map<?,?> cache=ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE");cache.clear();
        assertTrue(MonogramPacks.pack(0,id).autoSync);assertEquals("fixture-8",MonogramPacks.pack(0,id).items.get(7).remoteId);
        jid="another-update-account@example.org";assertNull(MonogramPacks.pack(0,id));assertNull(MonogramPacks.document(0,removedId));
        jid="telegram-updates@example.org";
        MonogramPacks.detach(0,id);updated=MonogramPacks.pack(0,id);assertFalse(updated.connected);assertFalse(updated.autoSync);
        assertThrows(IllegalStateException.class,()->MonogramPacks.resync(0,id));
        assertThrows(IllegalStateException.class,()->MonogramPacks.autoSync(0,id,true));
        MonogramPacks.rename(0,id,0,"My editable copy",false);assertEquals("My editable copy",MonogramPacks.pack(0,id).name);
        MonogramPacks.logout(0);
    }
    @Test public void connectedCustomEmojiPacksAlsoResyncAndBecomeEditableOnlyAfterDetach() throws Exception {
        jid="emoji-updates@example.org";remoteEmojis=true;
        MonogramPacks.saveToken(0,"123456:abcdefghijklmnopqrstuvwx");
        finishImport(()->MonogramPacks.startImport(0,"https://t.me/addemoji/EmojiUpdates"));
        MonogramPacks.Pack original=MonogramPacks.packs(0).get(0);
        assertTrue(original.emojis);assertTrue(original.connected);
        assertThrows(IllegalStateException.class,()->MonogramPacks.rename(0,original.id,0,"Not detached",false));
        finishImport(()->MonogramPacks.resync(0,original.id));
        assertEquals(8,fileRequests.get());assertEquals(original.items.get(0).id,MonogramPacks.pack(0,original.id).items.get(0).id);
        assertEquals(1,MonogramPacks.sets(0,true).size());assertTrue(MonogramPacks.sets(0,false).isEmpty());
        MonogramPacks.detach(0,original.id);MonogramPacks.rename(0,original.id,0,"Local emoji",false);
        assertEquals("Local emoji",MonogramPacks.pack(0,original.id).name);
    }
    @Test public void anUpdateCannotOverwriteAPackDetachedWhileDownloading() throws Exception {
        jid="detach-during-update@example.org";
        MonogramPacks.saveToken(0,"123456:abcdefghijklmnopqrstuvwx");
        finishImport(()->MonogramPacks.startImport(0,"https://t.me/addstickers/Detach"));
        MonogramPacks.Pack snapshot=MonogramPacks.packs(0).get(0);MonogramPacks.detach(0,snapshot.id);
        MonogramPacks.rename(0,snapshot.id,0,"Detached local edits",false);
        ArrayList<MonogramPacks.Pack> current=MonogramPacks.packs(0);
        String scope=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"scope",ReflectionHelpers.ClassParameter.from(int.class,0));
        assertThrows(Exception.class,()->MonogramPacks.mergeUpdate(scope,current,snapshot));
        assertEquals("Detached local edits",MonogramPacks.pack(0,snapshot.id).name);
        assertEquals(snapshot.items.get(0).id,MonogramPacks.pack(0,snapshot.id).items.get(0).id);
    }
    private static class Connection extends javax.net.ssl.HttpsURLConnection {
        boolean disconnected;
        Connection() throws Exception { super(new java.net.URL("https://example.org")); }
        public void disconnect() { disconnected=true; }
        public boolean usingProxy() { return false; }
        public void connect() {}
        public String getCipherSuite() { return "fixture"; }
        public java.security.cert.Certificate[] getLocalCertificates() { return null; }
        public java.security.cert.Certificate[] getServerCertificates() { return null; }
    }
    @Test public void cancellationDisconnectsEveryParallelConnection() throws Exception {
        MonogramPacks.Request root=ReflectionHelpers.callConstructor(MonogramPacks.Request.class,ReflectionHelpers.ClassParameter.from(int.class,0));
        Connection[] connections=new Connection[4];
        for(int i=0;i<4;i++) {
            MonogramPacks.Request child=ReflectionHelpers.callConstructor(MonogramPacks.Request.class,ReflectionHelpers.ClassParameter.from(int.class,0));
            ReflectionHelpers.setField(child,"parent",root);connections[i]=new Connection();
            ReflectionHelpers.callInstanceMethod(child,"attach",ReflectionHelpers.ClassParameter.from(javax.net.ssl.HttpsURLConnection.class,connections[i]));
        }
        root.cancel();for(Connection connection:connections) assertTrue(connection.disconnected);
    }
    @Test public void bulkLinksValidateAllInputAndDeduplicateCanonicalPackNames() {
        ArrayList<String> links=MonogramPacks.parseLinks("https://t.me/addstickers/Cats\nhttps://telegram.me/addemoji/Smiles, https://t.me/addstickers/cats");
        assertEquals(2,links.size());assertEquals("https://t.me/addstickers/Cats",links.get(0));
        assertEquals("https://t.me/addemoji/Smiles",links.get(1));
        try { MonogramPacks.parseLinks("https://t.me/addstickers/Cats\nhttps://evil.example/pack");fail(); } catch(IllegalArgumentException expected) {}
    }
    @Test public void packLinksAreStrictAndNamesRemainSeparateFromEmojiTags() throws Exception {
        assertFalse(MonogramPacks.parseLink("https://t.me/addstickers/Cat_pack").emojis);
        assertFalse(MonogramPacks.parseLink("https://t.me/addstickers/NeuAnaxKulupeNaklejei").emojis);
        assertTrue(MonogramPacks.parseLink("https://telegram.me/addemoji/Cat_pack").emojis);
        for(String link:new String[]{"http://t.me/addstickers/a","https://t.me.evil/addstickers/a","https://user@t.me/addstickers/a","https://t.me/addemoji/a?token=secret","https://t.me/addemoji/../a","https://t.me/addemoji/a/b"}) {
            try { MonogramPacks.parseLink(link); fail(link); } catch(IllegalArgumentException expected) { }
        }
        assertEquals("My friends",MonogramPacks.name(" My friends "));
        for(String invalid:new String[]{"","\n","bad\u0000name"}) try { MonogramPacks.name(invalid);fail(); } catch(IllegalArgumentException expected) { }
    }
    @Test public void importDiagnosticsDistinguishFailuresWithoutReturningApiSecrets() throws Exception {
        String secret="123456789:secret-token-do-not-display";
        String rejected=MonogramPacks.telegramError(401,new org.json.JSONObject().put("error_code",401).put("description",secret)).getMessage();
        assertTrue(rejected.contains("Bot token was rejected"));assertTrue(rejected.contains("HTTP 401"));assertFalse(rejected.contains(secret));
        String missing=MonogramPacks.telegramError(400,new org.json.JSONObject().put("error_code",400).put("description","STICKERSET_INVALID "+secret)).getMessage();
        assertTrue(missing.contains("could not find"));assertFalse(missing.contains(secret));
        assertTrue(MonogramPacks.telegramError(429,null).getMessage().contains("rate limiting"));
        java.lang.reflect.Constructor<MonogramPacks.ImportProgress> constructor=MonogramPacks.ImportProgress.class.getDeclaredConstructor(String.class,String.class,String.class,int.class,int.class,long.class,long.class,boolean.class,boolean.class);
        constructor.setAccessible(true);
        MonogramPacks.ImportProgress progress=constructor.newInstance("Downloading sticker","Pack",null,4,120,0L,-1L,true,false);
        String timedOut=MonogramPacks.importError(new java.net.SocketTimeoutException(secret),progress);
        assertTrue(timedOut.contains("timed out"));assertTrue(timedOut.contains("item 5/120"));assertFalse(timedOut.contains(secret));
        assertFalse(MonogramPacks.importError(new java.io.IOException(secret),progress).contains(secret));
    }
    @Test public void nativePacksRestoreLocalFilesAndDoNotCrossAccountBoundaries() throws Exception {
        MonogramPacks.Pack pack=new MonogramPacks.Pack(); pack.id=0x4d50000100000001L;pack.name="Friends";pack.source="local:fixture";
        MonogramPacks.Item item=new MonogramPacks.Item();item.id=0x4d50000200000002L;item.name="Alice laughing";item.emoji="😂";item.mime="image/png";item.file="opaque.png";item.width=120;item.height=120;pack.items.add(item);
        ArrayList<MonogramPacks.Pack> packs=new ArrayList<>();packs.add(pack);
        String scope=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"scope",ReflectionHelpers.ClassParameter.from(int.class,0));
        ReflectionHelpers.callStaticMethod(MonogramPacks.class,"write",ReflectionHelpers.ClassParameter.from(String.class,scope),ReflectionHelpers.ClassParameter.from(ArrayList.class,packs));
        TLRPC.Document doc=MonogramPacks.document(0,item.id);assertNotNull(doc);assertTrue(doc.localPath.endsWith("/opaque.png"));assertTrue(MessageObject.isStickerDocument(doc));
        assertEquals("😂",doc.attributes.get(0).alt);assertEquals("Alice laughing",MonogramPacks.packs(0).get(0).items.get(0).name);
        assertEquals(item.id,MonogramPacks.sets(0,false).get(0).packs.get(0).documents.get(0).longValue());
        assertEquals(new File(doc.localPath),MonogramPacks.thumb(0,doc.thumbs.get(0).location.volume_id,doc.thumbs.get(0).location.local_id));
        File image=new File(doc.localPath);image.getParentFile().mkdirs();
        java.nio.file.Files.write(image.toPath(),java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aDPsAAAAASUVORK5CYII="));
        org.telegram.messenger.ImageLocation thumbnail=org.telegram.messenger.ImageLocation.getForDocument(doc.thumbs.get(0),doc);
        assertEquals(doc.localPath,thumbnail.path);assertEquals(0,thumbnail.imageType);
        doc.mime_type="application/x-tgsticker";
        assertEquals(org.telegram.messenger.FileLoader.IMAGE_TYPE_LOTTIE,org.telegram.messenger.ImageLocation.getForDocument(doc.thumbs.get(0),doc).imageType);
        doc.mime_type="image/png";
        ArrayList<MonogramPacks.Pack> duplicate=new ArrayList<>(packs);duplicate.add(pack);
        assertThrows(RuntimeException.class,()->ReflectionHelpers.callStaticMethod(MonogramPacks.class,"write",ReflectionHelpers.ClassParameter.from(String.class,scope),ReflectionHelpers.ClassParameter.from(ArrayList.class,duplicate)));
        assertEquals(1,MonogramPacks.sets(0,false).size());
        jid="bob@example.org";assertNull(MonogramPacks.document(0,item.id));assertTrue(MonogramPacks.sets(0,false).isEmpty());
        jid="alice@example.org";assertNotNull(MonogramPacks.document(0,item.id));
    }
    @Test public void failedCreationRollsBackFilesAndCorruptManifestCannotBeOverwritten() throws Exception {
        jid="rollback@example.org";
        android.net.Uri first=android.net.Uri.parse("content://pack-fixture/first"),second=android.net.Uri.parse("content://pack-fixture/invalid");
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(8,8,android.graphics.Bitmap.Config.ARGB_8888);
        java.io.ByteArrayOutputStream encoded=new java.io.ByteArrayOutputStream();bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,encoded);bitmap.recycle();
        org.robolectric.Shadows.shadowOf(ApplicationLoader.applicationContext.getContentResolver()).registerInputStream(first,new java.io.ByteArrayInputStream(encoded.toByteArray()));
        org.robolectric.Shadows.shadowOf(ApplicationLoader.applicationContext.getContentResolver()).registerInputStream(second,new java.io.ByteArrayInputStream(new byte[]{31,(byte)139,8,0,0,0,0,0,0,0,0,0}));
        ArrayList<android.net.Uri> sources=new ArrayList<>();sources.add(first);sources.add(second);
        java.util.concurrent.CountDownLatch finished=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<String> error=new java.util.concurrent.atomic.AtomicReference<>();
        MonogramPacks.create(0,"Uncommitted",false,sources,result->{error.set(result);finished.countDown();});
        assertTrue(finished.await(5,java.util.concurrent.TimeUnit.SECONDS));assertNotNull(error.get());
        String scope=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"scope",ReflectionHelpers.ClassParameter.from(int.class,0));
        File dir=ReflectionHelpers.callStaticMethod(MonogramPacks.class,"directory",ReflectionHelpers.ClassParameter.from(String.class,scope));
        assertEquals(0,dir.listFiles().length);assertTrue(MonogramPacks.packs(0).isEmpty());
        MonogramPacks.Request cancelled=ReflectionHelpers.callConstructor(MonogramPacks.Request.class,ReflectionHelpers.ClassParameter.from(int.class,0));cancelled.cancel();
        assertThrows(RuntimeException.class,()->ReflectionHelpers.callInstanceMethod(cancelled,"check"));
        File manifest=new File(dir,"packs.json");byte[] invalid="broken existing data".getBytes(java.nio.charset.StandardCharsets.UTF_8);java.nio.file.Files.write(manifest.toPath(),invalid);
        java.util.Map cache=ReflectionHelpers.getStaticField(MonogramPacks.class,"CACHE");cache.remove(scope);
        assertTrue(MonogramPacks.storageError(0));
        assertThrows(RuntimeException.class,()->ReflectionHelpers.callStaticMethod(MonogramPacks.class,"write",ReflectionHelpers.ClassParameter.from(String.class,scope),ReflectionHelpers.ClassParameter.from(ArrayList.class,new ArrayList<MonogramPacks.Pack>())));
        assertArrayEquals(invalid,java.nio.file.Files.readAllBytes(manifest.toPath()));
    }
    @Test public void importProgressSurvivesObserverRemovalAndSupportsCancelAndLogout() throws Exception {
        jid="progress@example.org";
        Class<?> jobClass=Class.forName(MonogramPacks.class.getName()+"$ImportJob");
        Object job=ReflectionHelpers.callConstructor(jobClass,ReflectionHelpers.ClassParameter.from(int.class,0));
        String owner=MonogramPacks.owner(0);java.util.Map imports=ReflectionHelpers.getStaticField(MonogramPacks.class,"IMPORTS");imports.put(owner,job);
        java.util.concurrent.atomic.AtomicInteger events=new java.util.concurrent.atomic.AtomicInteger();
        MonogramPacks.ImportObserver observer=progress->events.incrementAndGet();MonogramPacks.addImportObserver(0,observer);
        ReflectionHelpers.callInstanceMethod(job,"update",ReflectionHelpers.ClassParameter.from(String.class,"Downloading file"),ReflectionHelpers.ClassParameter.from(String.class,"Pack"),ReflectionHelpers.ClassParameter.from(int.class,3),ReflectionHelpers.ClassParameter.from(int.class,120),ReflectionHelpers.ClassParameter.from(long.class,25L),ReflectionHelpers.ClassParameter.from(long.class,100L));
        assertTrue(MonogramPacks.importProgress(0).active);assertEquals(3,MonogramPacks.importProgress(0).completed);assertEquals(25,MonogramPacks.importProgress(0).currentBytes);
        MonogramPacks.removeImportObserver(0,observer);int before=events.get();
        ReflectionHelpers.callInstanceMethod(job,"bytes",ReflectionHelpers.ClassParameter.from(long.class,80L),ReflectionHelpers.ClassParameter.from(long.class,100L));
        assertEquals(before,events.get());assertTrue(MonogramPacks.importProgress(0).active);
        MonogramPacks.ImportObserver reopened=progress->events.incrementAndGet();MonogramPacks.addImportObserver(0,reopened);assertTrue(events.get()>before);assertEquals(80,MonogramPacks.importProgress(0).currentBytes);
        MonogramPacks.cancelImport(0);MonogramPacks.Request request=ReflectionHelpers.getField(job,"request");
        assertThrows(RuntimeException.class,()->ReflectionHelpers.callInstanceMethod(request,"check"));
        ReflectionHelpers.callInstanceMethod(job,"finished",ReflectionHelpers.ClassParameter.from(String.class,null));
        assertFalse(MonogramPacks.importProgress(0).active);assertTrue(MonogramPacks.importProgress(0).cancelled);assertFalse(MonogramPacks.importProgress(0).complete);
        Object next=ReflectionHelpers.callConstructor(jobClass,ReflectionHelpers.ClassParameter.from(int.class,0));imports.put(owner,next);
        ReflectionHelpers.callInstanceMethod(next,"update",ReflectionHelpers.ClassParameter.from(String.class,"Saving pack"),ReflectionHelpers.ClassParameter.from(String.class,"Pack"),ReflectionHelpers.ClassParameter.from(int.class,120),ReflectionHelpers.ClassParameter.from(int.class,120),ReflectionHelpers.ClassParameter.from(long.class,0L),ReflectionHelpers.ClassParameter.from(long.class,-1L));
        ReflectionHelpers.callInstanceMethod(next,"finished",ReflectionHelpers.ClassParameter.from(String.class,null));
        assertTrue(MonogramPacks.importProgress(0).complete);assertEquals(120,MonogramPacks.importProgress(0).completed);
        Object queued=ReflectionHelpers.callConstructor(jobClass,ReflectionHelpers.ClassParameter.from(int.class,0));imports.put(owner,queued);
        MonogramPacks.logout(0);assertNull(MonogramPacks.importProgress(0));
        MonogramPacks.Request old=ReflectionHelpers.getField(queued,"request");assertThrows(RuntimeException.class,()->ReflectionHelpers.callInstanceMethod(old,"check"));
        MonogramPacks.removeImportObserver(0,reopened);
    }
    @Test public void knownStickerKindSurvivesPhotoAndVideoMetadataDecodingAndSerialization() throws Exception {
        TLRPC.TL_messageMediaDocument previous=new TLRPC.TL_messageMediaDocument();previous.flags=1;previous.document=new TLRPC.TL_document();
        previous.document.id=7;previous.document.mime_type="image/webp";previous.document.file_reference=new byte[0];previous.document.localPath="/private/cached-sticker";previous.document.size=30;
        TLRPC.TL_documentAttributeSticker sticker=new TLRPC.TL_documentAttributeSticker();sticker.alt="🙂";sticker.stickerset=new TLRPC.TL_inputStickerSetEmpty();previous.document.attributes.add(sticker);
        TLRPC.TL_messageMediaPhoto photo=new TLRPC.TL_messageMediaPhoto();photo.photo=new TLRPC.TL_photoEmpty();
        TLRPC.MessageMedia restored=MonogramStickers.preserve(previous,photo);assertTrue(restored instanceof TLRPC.TL_messageMediaDocument);assertTrue(MessageObject.isStickerDocument(restored.document));
        org.telegram.tgnet.SerializedData data=new org.telegram.tgnet.SerializedData();restored.serializeToStream(data);
        org.telegram.tgnet.SerializedData input=new org.telegram.tgnet.SerializedData(data.toByteArray());TLRPC.MessageMedia read=TLRPC.MessageMedia.TLdeserialize(input,input.readInt32(true),true);data.cleanup();input.cleanup();assertTrue(MessageObject.isStickerDocument(read.document));
        previous.document.mime_type="video/webm";TLRPC.TL_messageMediaDocument video=new TLRPC.TL_messageMediaDocument();video.document=new TLRPC.TL_document();video.document.mime_type="video/webm";
        MonogramAttachments.preserveMediaAttributes(previous,video);assertTrue(MessageObject.isVideoStickerDocument(video.document));
    }
    @Test public void markerProjectsPngToNativeStickerWithoutRelabellingOrdinaryImages() throws Exception {
        FileShare sharing=new FileShare("<file-sharing xmlns='urn:xmpp:sfs:0'><file xmlns='urn:xmpp:file:metadata:0'><name>opaque.png</name><media-type>image/png</media-type><size>42</size></file><sources><url-data xmlns='http://jabber.org/protocol/url-data' target='https://example.org/opaque.png'/></sources></file-sharing>");
        TLRPC.TL_message message=new TLRPC.TL_message();message.id=7;message.message="😂";message.attachPath="/private/opaque";
        MonogramStickers.apply(message,sharing);assertNull(message.media);
        MonogramStickers.apply(message,sharing.asSticker());assertNotNull(message.media.document);assertTrue(MessageObject.isStickerDocument(message.media.document));
        assertEquals(42,message.media.document.size);assertEquals(MonogramAttachments.PHOTO_VOLUME,message.media.document.thumbs.get(0).location.volume_id);
        assertEquals(7,message.media.document.thumbs.get(0).location.local_id);assertEquals("/private/opaque",message.media.document.localPath);
    }
}
