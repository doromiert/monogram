// SPDX-License-Identifier: GPL-3.0-or-later
package org.telegram.messenger.xmpp;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import java.io.*;
import java.net.URL;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;
import javax.net.ssl.HttpsURLConnection;

/** Account-local private packs. Importing never publishes files, keys or a manifest to PEP. */
public final class MonogramPacks {
    public static final long THUMB_VOLUME = 0x4d54000000000000L;
    private static final long DOCUMENT_PREFIX = 0x4d50000000000000L;
    private static final long ID_MASK = 0x0000ffffffffffffL;
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();
    private static final int MAX_FILE = 20 * 1024 * 1024, MAX_PACK = 100 * 1024 * 1024, MAX_MANIFEST = 4 * 1024 * 1024;
    private static final java.util.concurrent.ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final java.util.concurrent.ExecutorService DOWNLOADS=java.util.concurrent.Executors.newFixedThreadPool(4,r -> {
        Thread thread=new Thread(r,"monogram-sticker-download");thread.setDaemon(true);return thread;
    });
    private static final java.util.concurrent.ScheduledExecutorService SYNC_TIMER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "monogram-pack-updates"); thread.setDaemon(true); return thread;
    });
    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ScheduledFuture<?>> SYNC_TASKS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, ArrayList<Pack>> CACHE = new HashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<Integer, java.util.concurrent.atomic.AtomicLong> GENERATIONS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Set<String> INVALID = new HashSet<>();
    public static String owner(int account) { return scope(account) + "#" + GENERATIONS.computeIfAbsent(account, ignored -> new java.util.concurrent.atomic.AtomicLong()).get(); }
    private MonogramPacks() {}
    public static final class Item {
        public long id;
        public String syncId = "";
        public String name, emoji, mime, file, remoteId = "";
        public int width, height;
    }
    public static final class Pack {
        public long id;
        public String syncId = "";
        public String name, source;
        public boolean emojis, installed = true, syncPending;
        public boolean privatePack = true, connected = false, autoSync = false;
        public long lastSync;
        public String syncError = "";
        public final ArrayList<Item> items = new ArrayList<>();
    }
    public interface Callback { void done(String error); }
    public interface ArchiveCallback { void done(File archive, String error); }
    public interface ImportObserver { void changed(ImportProgress progress); }
    public static final class ImportProgress {
        public final String stage, packName, error;
        public final int completed, total;
        public final long currentBytes, totalBytes;
        public final boolean active, cancelled, complete;
        private ImportProgress(String stage, String packName, String error, int completed, int total,
                long currentBytes, long totalBytes, boolean active, boolean cancelled) {
            this.stage = stage; this.packName = packName; this.error = error; this.completed = completed; this.total = total;
            this.currentBytes = currentBytes; this.totalBytes = totalBytes; this.active = active; this.cancelled = cancelled;
            complete = !active && !cancelled && error == null;
        }
    }
    private static final java.util.concurrent.ConcurrentHashMap<String, ImportJob> IMPORTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CopyOnWriteArrayList<java.lang.ref.WeakReference<ImportObserver>>> IMPORT_OBSERVERS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Set<String> IMPORT_NOTIFICATIONS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final class ImportJob {
        final int account;
        final String owner;
        final Request request;
        volatile ImportProgress progress;
        volatile int packIndex=1,packCount=1;
        volatile Set<Long> packIds = Collections.emptySet();
        ImportJob(int account) {
            this.account = account; request = new Request(account); owner = request.owner; request.importJob = this;
            progress = new ImportProgress("Queued", "", null, 0, 0, 0, -1, true, false);
        }
        synchronized void update(String stage, String packName, int completed, int total, long bytes, long length) {
            if (!progress.active || request.cancelled) return;
            if(packCount>1) stage="Pack "+packIndex+" / "+packCount+" · "+stage;
            progress = new ImportProgress(stage, packName, null, completed, total, bytes, length, true, false);
            notifyImport(this);
        }
        synchronized void bytes(long bytes, long length) {
            ImportProgress old = progress;
            if(!old.active || request.cancelled) return;
            progress=new ImportProgress(old.stage,old.packName,null,old.completed,old.total,bytes,length,true,false);
            notifyImport(this);
        }
        synchronized void finished(String error) {
            ImportProgress old = progress;
            boolean cancelled = request.cancelled && !request.committed;
            progress = new ImportProgress(cancelled ? "Cancelled" : error == null ? "Complete" : "Import failed", old.packName,
                    cancelled ? null : error, error == null && !cancelled ? old.total : old.completed, old.total,
                    old.currentBytes, old.totalBytes, false, cancelled);
            notifyImport(this);
        }
    }
    public static ImportProgress importProgress(int account) { ImportJob job = IMPORTS.get(owner(account)); return job == null ? null : job.progress; }
    public static ImportProgress importProgress(int account, long packId) {
        ImportJob job = IMPORTS.get(owner(account)); return job == null || !job.packIds.contains(packId) ? null : job.progress;
    }
    public static void cancelImport(int account, long packId) {
        ImportJob job = IMPORTS.get(owner(account)); if (job != null && job.packIds.contains(packId)) cancelImport(account);
    }
    public static void addImportObserver(int account, ImportObserver observer) {
        if (observer == null) return;
        String key = owner(account);
        java.util.concurrent.CopyOnWriteArrayList<java.lang.ref.WeakReference<ImportObserver>> observers = IMPORT_OBSERVERS.computeIfAbsent(key, ignored -> new java.util.concurrent.CopyOnWriteArrayList<>());
        for (java.lang.ref.WeakReference<ImportObserver> entry : observers) if (entry.get() == observer) return;
        observers.add(new java.lang.ref.WeakReference<>(observer));
        ImportJob job = IMPORTS.get(key); if (job != null) notifyImport(job);
    }
    public static void removeImportObserver(int account, ImportObserver observer) {
        // Removal also works after logout/account replacement without retaining the previous owner.
        for (java.util.concurrent.CopyOnWriteArrayList<java.lang.ref.WeakReference<ImportObserver>> observers : IMPORT_OBSERVERS.values())
            for (java.lang.ref.WeakReference<ImportObserver> entry : observers) if (entry.get() == null || entry.get() == observer) observers.remove(entry);
    }
    public static void cancelImport(int account) {
        ImportJob job = IMPORTS.get(owner(account)); if (job == null || !job.progress.active) return;
        job.request.cancel();
        synchronized (job) {
            if (job.request.committed || !job.progress.active) return;
            ImportProgress old = job.progress;
            job.progress = new ImportProgress("Cancelling…", old.packName, null, old.completed, old.total, old.currentBytes, old.totalBytes, true, false);
        }
        notifyImport(job);
    }
    private static void notifyImport(ImportJob job) {
        if (!IMPORT_OBSERVERS.containsKey(job.owner) || !IMPORT_NOTIFICATIONS.add(job.owner)) return;
        AndroidUtilities.runOnUIThread(() -> {
            IMPORT_NOTIFICATIONS.remove(job.owner);
            if (!job.owner.equals(owner(job.account))) return;
            ImportJob current = IMPORTS.get(job.owner); if (current == null) return;
            java.util.concurrent.CopyOnWriteArrayList<java.lang.ref.WeakReference<ImportObserver>> observers = IMPORT_OBSERVERS.get(job.owner);
            if (observers == null) return;
            for (java.lang.ref.WeakReference<ImportObserver> entry : observers) {
                ImportObserver observer = entry.get();
                if (observer == null) observers.remove(entry);
                else try { observer.changed(current.progress); } catch (RuntimeException ignored) { }
            }
        }, 100);
    }
    public static final class Request {
        private final int account;
        private final String owner;
        private volatile boolean cancelled, committed;
        private final Set<HttpsURLConnection> connections=new HashSet<>();
        private Request parent;
        private java.util.function.BiConsumer<Long,Long> byteProgress;
        private ImportJob importJob;
        private boolean mediaDownload;
        private long downloadLength = -1;
        private Request(int account) { this.account = account; owner = owner(account); }
        public synchronized void cancel() {
            if (importJob != null && committed && importJob.packIndex==importJob.packCount) return;
            cancelled = true; for(HttpsURLConnection connection:connections) connection.disconnect();
        }
        private void check() throws ImportFailure {
            if(parent!=null) parent.check();
            if (cancelled || !owner.equals(owner(account))) throw new ImportFailure("Pack import cancelled.");
        }
        private synchronized void attach(HttpsURLConnection active) throws ImportFailure { check(); if(parent!=null) parent.attach(active); connections.add(active); }
        private synchronized void detach(HttpsURLConnection active) { connections.remove(active); if(parent!=null) parent.detach(active); }
    }
    private static final java.util.concurrent.ConcurrentHashMap<Integer,String[]> SCOPES=new java.util.concurrent.ConcurrentHashMap<>();
    private static String scope(int account) {
        String jid=MonogramController.get(account).accountJid();
        String owner=jid==null ? "" : jid;
        return SCOPES.compute(account,(slot,old) -> old!=null && old[0].equals(owner) ? old : new String[]{owner,scopeName(account,owner)})[1];
    }
    static String scopeName(int account,String jid) {
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest((jid==null ? "" : jid).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            char[] hex="0123456789abcdef".toCharArray(),encoded=new char[hash.length*2];
            for(int i=0;i<hash.length;i++) {encoded[2*i]=hex[(hash[i]&255)>>>4];encoded[2*i+1]=hex[hash[i]&15];}
            return account+"-"+new String(encoded);
        } catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static File directory(String scope) { return new File(ApplicationLoader.applicationContext.getFilesDir(), "monogram-packs/" + scope); }
    private static SharedPreferences preferences(int account) {
        return ApplicationLoader.applicationContext.getSharedPreferences("monogram-packs-" + scope(account), Context.MODE_PRIVATE);
    }
    public static synchronized void logout(int account) {
        java.util.concurrent.ScheduledFuture<?> sync = SYNC_TASKS.remove(owner(account)); if (sync != null) sync.cancel(false);
        for (ImportJob job : IMPORTS.values()) if (job.account == account) {
            job.request.cancel(); IMPORTS.remove(job.owner, job); IMPORT_OBSERVERS.remove(job.owner); IMPORT_NOTIFICATIONS.remove(job.owner);
        }
        GENERATIONS.computeIfAbsent(account, ignored -> new java.util.concurrent.atomic.AtomicLong()).incrementAndGet();
        preferences(account).edit().remove("token").apply();
        CACHE.remove(scope(account));
        AnimatedEmojiDrawable.clearMonogramPacks(account);
    }

    static void validateSyncSource(String source){parseLink(source);}
    public static String syncToken(int account)throws Exception {String sealed=preferences(account).getString("token","");return sealed.isEmpty()?"":new AccountVault(account).decrypt(sealed);}
    public static synchronized Pack syncTag(int account,long packId)throws Exception {
        String scope=scope(account);ArrayList<Pack> list=copy(read(scope));
        for(Pack pack:list)if(pack.id==packId){boolean changed=false;
            if(pack.syncId.isEmpty()){pack.syncId=UUID.randomUUID().toString();changed=true;}
            for(Item item:pack.items)if(item.syncId.isEmpty()){item.syncId=UUID.randomUUID().toString();changed=true;}
            if(changed)write(scope,list);return pack;
        }throw new IOException("Pack was removed.");
    }
    public static synchronized JSONObject syncOrder(int account)throws Exception {
        JSONArray stickers=new JSONArray(),emojis=new JSONArray();
        for(Pack pack:packs(account))if(pack.installed&&!pack.items.isEmpty()&&!(pack.source!=null&&pack.source.startsWith("local:replaced:"))){
            pack=syncTag(account,pack.id);(pack.emojis?emojis:stickers).put(pack.syncId);
        }
        return new JSONObject().put("emojis",emojis).put("stickers",stickers);
    }
    public static synchronized boolean applySyncOrder(int account,JSONObject order)throws Exception {return applySyncOrder(account,order,0);}
    public static synchronized boolean applySyncOrder(int account,JSONObject order,long incomingRevision)throws Exception {
        if(incomingRevision>0&&MonogramPickerVersion.revision(account)>incomingRevision)return false;
        String scope=scope(account);ArrayList<Pack> packs=copy(read(scope));
        for(String kind:new String[]{"stickers","emojis"}){
            JSONArray ids=order.getJSONArray(kind);
            for(int i=0;i<ids.length();i++){boolean found=false;for(Pack pack:packs)if(pack.syncId.equals(ids.getString(i))&&pack.emojis==kind.equals("emojis")){found=true;break;}if(!found)return false;}
        }
        for(String kind:new String[]{"stickers","emojis"}){
            JSONArray ids=order.getJSONArray(kind);ArrayList<Long> local=new ArrayList<>();
            for(int i=0;i<ids.length();i++)for(Pack pack:packs)if(pack.syncId.equals(ids.getString(i)))local.add(pack.id);
            reorder(account,kind.equals("emojis"),local,false);
        }
        return true;
    }
    public static JSONObject syncMetadata(Pack pack)throws Exception {
        JSONArray items=new JSONArray();for(Item item:pack.items)items.put(new JSONObject().put("emoji",item.emoji).put("h",item.height).put("id",item.syncId).put("mime",item.mime).put("name",item.name).put("w",item.width));
        return new JSONObject().put("auto",pack.autoSync).put("connected",pack.connected).put("emojis",pack.emojis).put("id",pack.syncId).put("installed",pack.installed).put("items",items).put("name",pack.name).put("private",pack.privatePack).put("source",pack.source);
    }
    public static synchronized Pack importSyncMetadata(int account,JSONObject value)throws Exception {
        String scope=scope(account);ArrayList<Pack> packs=copy(read(scope));Pack previous=null;
        for(Pack p:packs)if(p.syncId.equals(value.getString("id"))){previous=p;break;}
        if(previous!=null&&!previous.syncPending&&syncMetadata(previous).toString().equals(value.toString()))return previous;
        Pack pack=new Pack();Set<Long> pending=new HashSet<>();pack.id=previous==null?id(scope,pending):previous.id;pack.syncId=value.getString("id");pack.syncPending=true;
        pack.name=name(value.getString("name"));pack.source=value.getString("source");pack.emojis=value.getBoolean("emojis");pack.installed=value.getBoolean("installed");pack.privatePack=value.getBoolean("private");pack.connected=value.getBoolean("connected");pack.autoSync=value.getBoolean("auto");
        Map<String,Item> existing=new HashMap<>();if(previous!=null)for(Item item:previous.items)existing.put(item.syncId,item);
        JSONArray items=value.getJSONArray("items");for(int i=0;i<items.length();i++){
            JSONObject row=items.getJSONObject(i);Item old=existing.get(row.getString("id")),item=new Item();item.syncId=row.getString("id");item.id=old==null?id(scope,pending):old.id;
            item.name=name(row.getString("name"));item.emoji=tag(row.getString("emoji"));item.mime=row.getString("mime");item.width=dimension(row.getInt("w"));item.height=dimension(row.getInt("h"));item.file=old==null?"pending_"+item.syncId.replace("-","")+".png":old.file;pack.items.add(item);
        }
        if(previous==null)packs.add(0,pack);else packs.set(packs.indexOf(previous),pack);write(scope,packs);
        AndroidUtilities.runOnUIThread(()->{AnimatedEmojiDrawable.clearMonogramPacks(account);refresh(account);});return pack;
    }
    public static synchronized boolean syncPending(int account,long itemId){for(Pack pack:read(scope(account)))if(pack.syncPending)for(Item item:pack.items)if(item.id==itemId)return true;return false;}
    public static String syncSignature(Pack pack)throws Exception {
        JSONObject value=new JSONObject().put("id",pack.syncId).put("name",pack.name).put("source",pack.source)
            .put("emojis",pack.emojis).put("installed",pack.installed).put("private",pack.privatePack).put("connected",pack.connected).put("auto",pack.autoSync);
        JSONArray items=new JSONArray();for(Item item:pack.items)items.put(new JSONObject().put("id",item.syncId).put("name",item.name).put("emoji",item.emoji).put("mime",item.mime).put("file",item.file).put("w",item.width).put("h",item.height));
        return MonogramLanSync.digest(value.put("items",items).toString());
    }
    public static File exportSyncArchive(int account,Pack pack)throws Exception {
        if(pack.syncPending)throw new IOException("This pack is still downloading from your paired device. Keep both devices connected and wait for the download to finish.");
        Request request=new Request(account);File output=File.createTempFile("pack-sync-",".xmsp",ApplicationLoader.applicationContext.getNoBackupFilesDir());
        try{MonogramPackArchive.write(pack,directory(scope(account)),output,request::check);return output;}catch(Exception error){output.delete();throw error;}
    }
    private static void retainSyncHistory(String scope,ArrayList<Pack> list,Pack previous,Pack incoming,Set<Long> pending){
        ArrayList<Item> removed=new ArrayList<>();for(Item old:previous.items){boolean keep=false;for(Item item:incoming.items)if(item.id==old.id){keep=true;break;}if(!keep)removed.add(old);}if(removed.isEmpty())return;
        String source="local:replaced:"+previous.id;Pack archive=null;for(Pack pack:list)if(source.equals(pack.source))archive=pack;
        if(archive==null){archive=new Pack();archive.id=id(scope,pending);archive.name=previous.name;archive.source=source;archive.emojis=previous.emojis;archive.installed=false;list.add(archive);}archive.items.addAll(removed);
    }
    public static Pack importSyncArchive(int account,File archive,String syncId)throws Exception {
        Request request=new Request(account);String scope=scope(account);File staging=File.createTempFile("sync-pack-","",ApplicationLoader.applicationContext.getNoBackupFilesDir());
        if(!staging.delete()||!staging.mkdir())throw new IOException("Cannot stage pack.");ArrayList<File> moved=new ArrayList<>();
        try{
            Pack pack=MonogramPackArchive.read(archive,staging,request::check,(n,c,t)->{});
            if(!pack.syncId.equals(syncId))throw new IOException("Pack sync identity does not match.");
            synchronized(MonogramPacks.class){request.check();ArrayList<Pack> list=copy(read(scope));Pack previous=null;
                for(Pack p:list)if(p.syncId.equals(syncId)){previous=p;break;}
                Set<Long> pending=new HashSet<>();pack.id=previous==null?id(scope,pending):previous.id;
                Map<String,Long> ids=new HashMap<>();if(previous!=null)for(Item item:previous.items)ids.put(item.syncId,item.id);
                File targetDir=directory(scope);if(!targetDir.isDirectory()&&!targetDir.mkdirs())throw new IOException();Set<String> files=new HashSet<>();
                for(Item item:pack.items){item.id=ids.containsKey(item.syncId)?ids.get(item.syncId):id(scope,pending);
                    if(files.add(item.file)){File target=new File(targetDir,item.file);if(target.exists()||!new File(staging,item.file).renameTo(target))throw new IOException();moved.add(target);}}
                request.check();if(previous!=null){if(!previous.syncPending)retainSyncHistory(scope,list,previous,pack,pending);list.set(list.indexOf(previous),pack);}else list.add(0,pack);
                write(scope,list);request.committed=true;moved.clear();
            }
            AndroidUtilities.runOnUIThread(()->{AnimatedEmojiDrawable.clearMonogramPacks(account);refresh(account);});
            return pack;
        }finally{for(File f:moved)f.delete();File[] files=staging.listFiles();if(files!=null)for(File f:files)f.delete();staging.delete();}
    }

    public static boolean configured(int account) { return preferences(account).contains("token"); }
    public static void saveToken(int account, String value) throws Exception {
        String token = value.trim();
        if (!token.isEmpty() && !token.matches("[0-9]{5,20}:[A-Za-z0-9_-]{20,200}")) throw new IllegalArgumentException("Enter a valid Telegram bot token.");
        SharedPreferences.Editor editor = preferences(account).edit();
        if (token.isEmpty()) editor.remove("token"); else editor.putString("token", new AccountVault(account).encrypt(token));
        if (!editor.commit()) throw new IOException("Could not save bot token.");
    }
    public static synchronized ArrayList<Pack> packs(int account) { return copy(read(scope(account))); }
    public static synchronized boolean storageError(int account) { read(scope(account)); return INVALID.contains(scope(account)); }
    private static ArrayList<Pack> copy(ArrayList<Pack> source) {
        ArrayList<Pack> result = new ArrayList<>();
        for (Pack old : source) {
            Pack pack = new Pack(); pack.id = old.id; pack.syncId=old.syncId; pack.syncPending=old.syncPending; pack.name = old.name; pack.source = old.source; pack.emojis = old.emojis; pack.installed = old.installed; pack.privatePack = old.privatePack; pack.connected = old.connected; pack.autoSync = old.autoSync; pack.lastSync = old.lastSync; pack.syncError = old.syncError;
            for (Item oldItem : old.items) {
                Item item = new Item(); item.id = oldItem.id; item.syncId=oldItem.syncId; item.name = oldItem.name; item.emoji = oldItem.emoji; item.mime = oldItem.mime;
                item.file = oldItem.file; item.remoteId = oldItem.remoteId; item.width = oldItem.width; item.height = oldItem.height; pack.items.add(item);
            }
            result.add(pack);
        }
        return result;
    }
    private static ArrayList<Pack> read(String scope) {
        if (CACHE.containsKey(scope)) return CACHE.get(scope);
        ArrayList<Pack> packs = new ArrayList<>();
        AtomicFile manifest = new AtomicFile(new File(directory(scope), "packs.json"));
        try (InputStream input = manifest.openRead()) {
            JSONArray array = new JSONObject(new String(bytes(input, MAX_MANIFEST), "UTF-8")).getJSONArray("packs");
            Set<Long> used = new HashSet<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.getJSONObject(i); Pack pack = new Pack();
                pack.syncId=object.optString("syncId",""); pack.id = object.getLong("id"); if (!localId(pack.id) || !used.add(pack.id)) throw new IOException(); pack.name = name(object.getString("name")); pack.source = object.optString("source");
                pack.syncPending=object.optBoolean("syncPending",false); pack.emojis = object.getBoolean("emojis"); pack.installed = object.optBoolean("installed", true);
                pack.privatePack = object.optBoolean("privatePack", true); pack.connected = object.optBoolean("connected", false);
                if (pack.connected) parseLink(pack.source);
                // Earlier imports kept the source link but never initialized connected.
                pack.connected = telegramSource(pack);
                pack.autoSync = pack.connected && object.optBoolean("autoSync", false);
                pack.lastSync = object.optLong("lastSync", 0); pack.syncError = object.optString("syncError", "");
                JSONArray items = object.getJSONArray("items");
                for (int j = 0; j < items.length(); j++) {
                    JSONObject entry = items.getJSONObject(j); Item item = new Item();
                    item.syncId=entry.optString("syncId",""); item.id = entry.getLong("id"); item.name = name(entry.getString("name")); item.emoji = tag(entry.optString("emoji", "🙂"));
                    item.mime = entry.getString("mime"); item.file = entry.getString("file"); item.remoteId = entry.optString("remoteId", "");
                    item.width = dimension(entry.optInt("width", 512)); item.height = dimension(entry.optInt("height", 512));
                    if (!localId(item.id) || !used.add(item.id) || !MonogramStickers.supported(item.mime) || !item.file.matches("[A-Za-z0-9_-]+\\.(webp|png|gif|tgs|webm)")) throw new IOException();
                    pack.items.add(item);
                }
                if (!localId(pack.id) || pack.items.isEmpty()) throw new IOException();
                packs.add(pack);
            }
        } catch (FileNotFoundException absent) { }
        catch (Exception invalid) { INVALID.add(scope); packs.clear(); }

        CACHE.put(scope, packs); return packs;
    }
    private static synchronized void write(String scope, ArrayList<Pack> packs) throws Exception {
        if (INVALID.contains(scope)) throw new IOException("Saved pack data could not be read. It has been preserved; restart after restoring a valid backup.");
        Set<Long> ids = new HashSet<>();
        for (Pack pack : packs) {
            if (!localId(pack.id) || !ids.add(pack.id)) throw new IOException("Duplicate pack ID.");
            for (Item item : pack.items) if (!localId(item.id) || !ids.add(item.id)) throw new IOException("Duplicate item ID.");
        }
        JSONArray array = new JSONArray();
        for (Pack pack : packs) {
            JSONObject object = new JSONObject().put("syncId",pack.syncId).put("syncPending",pack.syncPending).put("id", pack.id).put("name", pack.name).put("source", pack.source)
                    .put("emojis", pack.emojis).put("installed", pack.installed).put("privatePack", pack.privatePack).put("connected", pack.connected).put("autoSync", pack.autoSync).put("lastSync", pack.lastSync).put("syncError", pack.syncError); JSONArray items = new JSONArray();
            for (Item item : pack.items) items.put(new JSONObject().put("syncId",item.syncId).put("id", item.id).put("name", item.name).put("emoji", item.emoji)
                    .put("mime", item.mime).put("file", item.file).put("remoteId", item.remoteId).put("width", item.width).put("height", item.height));
            array.put(object.put("items", items));
        }
        byte[] data = new JSONObject().put("packs", array).toString().getBytes("UTF-8");
        if (data.length > MAX_MANIFEST) throw new IOException("Pack metadata exceeds the safe byte-size limit.");
        File dir = directory(scope); if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        AtomicFile manifest = new AtomicFile(new File(dir, "packs.json")); FileOutputStream output = null;
        try { output = manifest.startWrite(); output.write(data); manifest.finishWrite(output); }
        catch (Exception failure) { if (output != null) manifest.failWrite(output); throw failure; }
        CACHE.put(scope, packs);
    }
    public static boolean isLocalId(long id) { return localId(id); }
    static boolean localId(long id) { return (id & ~ID_MASK) == DOCUMENT_PREFIX && (id & ID_MASK) != 0; }
    private static synchronized long id(String scope, Set<Long> pending) {
        Set<Long> used = new HashSet<>(pending);
        for (Pack pack : read(scope)) { used.add(pack.id); for (Item item : pack.items) used.add(item.id); }
        long id; do { id = DOCUMENT_PREFIX | (RANDOM.nextLong() & ID_MASK); } while (!localId(id) || used.contains(id));
        pending.add(id); return id;
    }
    public static boolean isThumb(long volume) { return (volume & ~ID_MASK) == THUMB_VOLUME; }
    private static long thumbVolume(String scope, long id) {
        long account = Long.parseLong(scope.substring(scope.indexOf('-') + 1, scope.indexOf('-') + 9), 16);
        return THUMB_VOLUME | account << 16 | (id >>> 32 & 0xffffL);
    }
    public static String name(String value) {
        String name = value == null ? "" : value.trim();
        if (name.isEmpty() || name.length() > 100 || name.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Names must contain 1–100 characters.");
        return name;
    }
    private static String tag(String value) {
        if (value == null || value.isEmpty()) return "🙂";
        if (value.length() > 64 || value.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Emoji tags are too long.");
        return value;
    }
    private static int dimension(int value) { return Math.min(4096, Math.max(1, value)); }
    public static synchronized File thumb(int account, long volume, int local) {
        long id = DOCUMENT_PREFIX | (volume & 0xffffL) << 32 | (local & 0xffffffffL);
        String scope = scope(account); if (volume != thumbVolume(scope, id)) return null;
        for (Pack pack : read(scope)) for (Item item : pack.items) if (item.id == id) return new File(directory(scope), item.file);
        return null;
    }
    public static synchronized TLRPC.Document document(int account, long id) {
        for (Pack pack : read(scope(account))) for (Item item : pack.items) if (item.id == id) return document(scope(account), pack, item);
        return null;
    }
    /** Name search shares document IDs with Telegram's native animated-emoji suggestions. */
    public static synchronized java.util.Map<Long,String> namedEmojis(int account,String text,boolean exact) {
        String query=text==null?"":text.trim().toLowerCase(java.util.Locale.ROOT).replace(":","");
        java.util.Map<Long,String> result=new java.util.LinkedHashMap<>();if(query.isEmpty())return result;
        for(Pack pack:read(scope(account)))if(pack.emojis&&pack.installed)for(Item item:pack.items){
            String name=item.name.toLowerCase(java.util.Locale.ROOT);
            if(exact?name.equals(query):name.contains(query))result.put(item.id,item.name);
            if(result.size()>=32)return result;
        }return result;
    }
    public static synchronized String stickerName(int account, long id) {
        for (Pack pack : read(scope(account))) for (Item item : pack.items) if (item.id == id) return item.name;
        return null;
    }
    private static TLRPC.Document document(String scope, Pack pack, Item item) {
        File file = new File(directory(scope), item.file);
        TLRPC.TL_document doc = new TLRPC.TL_document(); doc.id = item.id; doc.dc_id = Integer.MIN_VALUE;
        doc.file_reference = new byte[0]; doc.monogramSyncPending=pack.syncPending; doc.mime_type = item.mime; doc.size = file.length(); doc.localPath = file.getAbsolutePath();
        TLRPC.TL_inputStickerSetID set = new TLRPC.TL_inputStickerSetID(); set.id = pack.id;
        if (pack.emojis) {
            TLRPC.TL_documentAttributeCustomEmoji attr = new TLRPC.TL_documentAttributeCustomEmoji(); attr.free = true; attr.alt = item.emoji; attr.stickerset = set; doc.attributes.add(attr);
        } else {
            TLRPC.TL_documentAttributeSticker attr = new TLRPC.TL_documentAttributeSticker(); attr.alt = item.emoji; attr.stickerset = set; doc.attributes.add(attr);
        }
        TLRPC.TL_documentAttributeFilename filename = new TLRPC.TL_documentAttributeFilename(); filename.file_name = item.file; doc.attributes.add(filename);
        TLRPC.TL_documentAttributeImageSize size = new TLRPC.TL_documentAttributeImageSize(); size.w = item.width; size.h = item.height; doc.attributes.add(size);
        TLRPC.TL_photoSize thumb = new TLRPC.TL_photoSize(); thumb.type = "s"; thumb.w = item.width; thumb.h = item.height; thumb.size = (int) doc.size;
        thumb.location = new TLRPC.TL_fileLocationToBeDeprecated(); thumb.location.volume_id = thumbVolume(scope, item.id); thumb.location.local_id = (int) item.id; thumb.location.dc_id = Integer.MIN_VALUE;
        doc.thumbs.add(thumb); doc.flags |= 1; return doc;
    }
    public static synchronized ArrayList<TLRPC.TL_messages_stickerSet> sets(int account, boolean emojis) {
        ArrayList<TLRPC.TL_messages_stickerSet> result = new ArrayList<>(); String scope = scope(account);
        for (Pack pack : read(scope)) if (pack.installed && pack.emojis == emojis) result.add(set(scope, pack));
        return result;
    }
    public static synchronized void reorder(int account, boolean emojis, List<Long> order) throws Exception {reorder(account,emojis,order,true);}
    private static void reorder(int account, boolean emojis, List<Long> order,boolean user) throws Exception {
        String scope = scope(account);
        ArrayList<Pack> packs = copy(read(scope));
        Map<Long, Integer> positions = new HashMap<>();
        for (Long id : order) if (id != null && !positions.containsKey(id)) positions.put(id, positions.size());
        ArrayList<Pack> ordered = new ArrayList<>();
        for (Pack pack : packs) if (pack.installed && pack.emojis == emojis) ordered.add(pack);
        ordered.sort(Comparator.comparingInt(pack -> positions.getOrDefault(pack.id, Integer.MAX_VALUE)));
        int index = 0;
        for (int i = 0; i < packs.size(); i++) {
            Pack pack = packs.get(i);
            if (pack.installed && pack.emojis == emojis) packs.set(i, ordered.get(index++));
        }
        write(scope, packs);if(user)MonogramPickerVersion.changed(account);
    }
    public static synchronized TLRPC.TL_messages_stickerSet find(int account, TLRPC.InputStickerSet input) {
        if (input == null) return null;
        for (Pack pack : read(scope(account))) if (input.id == pack.id || input.short_name != null && input.short_name.equals("monogram_" + pack.id)) return set(scope(account), pack);
        return null;
    }
    private static TLRPC.TL_messages_stickerSet set(String scope, Pack pack) {
        TLRPC.TL_messages_stickerSet set = new TLRPC.TL_messages_stickerSet(); set.set = new TLRPC.TL_stickerSet();
        set.set.id = pack.id; set.set.creator = true; set.set.title = pack.name; set.set.short_name = "monogram_" + pack.id; set.set.emojis = pack.emojis;
        set.set.flags |= 1; set.set.installed_date = pack.installed ? 1 : 0; set.set.count = pack.items.size();
        LinkedHashMap<String, TLRPC.TL_stickerPack> tags = new LinkedHashMap<>();
        for (Item item : pack.items) {
            set.documents.add(document(scope, pack, item));
            if(pack.emojis){TLRPC.TL_stickerKeyword keyword=new TLRPC.TL_stickerKeyword();keyword.document_id=item.id;keyword.keyword.add(item.name.toLowerCase(java.util.Locale.ROOT));set.keywords.add(keyword);}
            TLRPC.TL_stickerPack tag = tags.get(item.emoji);
            if (tag == null) { tag = new TLRPC.TL_stickerPack(); tag.emoticon = item.emoji; tags.put(item.emoji, tag); }
            tag.documents.add(item.id);
        }
        set.packs.addAll(tags.values()); return set;
    }
    public static void refresh(int account) {
        MediaDataController.getInstance(account).loadStickers(MediaDataController.TYPE_IMAGE, false, true);
        MediaDataController.getInstance(account).loadStickers(MediaDataController.TYPE_EMOJIPACKS, false, true);
        for (TLRPC.TL_messages_stickerSet set : sets(account, true)) AnimatedEmojiDrawable.getDocumentFetcher(account).putDocuments(set.documents);
    }
    public static synchronized Pack pack(int account, long id) {
        for (Pack pack : packs(account)) if (pack.id == id) return pack;
        return null;
    }
    public static boolean telegramSource(Pack pack) {
        if (pack == null || pack.source == null) return false;
        try { parseLink(pack.source); return true; } catch (IllegalArgumentException ignored) { return false; }
    }
    private static void requireEditable(Pack pack) {
        if(pack.syncPending)throw new IllegalStateException("This pack is still downloading. Keep both devices connected and wait for the download to finish before editing it.");
        if (pack.connected || telegramSource(pack)) throw new IllegalStateException("Detach this pack from Telegram before editing it.");
    }
    public static void detach(int account, long id) throws Exception {
        synchronized (MonogramPacks.class) {
            String scope=scope(account); ArrayList<Pack> packs=copy(read(scope)); boolean found=false;
            for (Pack pack:packs) if(pack.id==id) {
                pack.connected=false; pack.autoSync=false; pack.syncError=""; pack.source="local:"+UUID.randomUUID(); found=true; break;
            }
            if(!found) throw new IllegalArgumentException("Pack not found.");
            write(scope,packs);MonogramPickerVersion.changed(account);
        }
        refresh(account);
    }
    public static void moveItem(int account,long packId,long itemId,int position) throws Exception {
        synchronized (MonogramPacks.class) {
            String scope=scope(account); ArrayList<Pack> packs=copy(read(scope)); boolean found=false;
            for(Pack pack:packs) if(pack.id==packId) {
                requireEditable(pack);
                if(position<0 || position>=pack.items.size()) throw new IllegalArgumentException("Invalid sticker position.");
                for(int i=0;i<pack.items.size();i++) if(pack.items.get(i).id==itemId) {
                    pack.items.add(position,pack.items.remove(i)); found=true; break;
                }
            }
            if(!found) throw new IllegalArgumentException("Sticker not found.");
            write(scope,packs);MonogramPickerVersion.changed(account);
        }
        refresh(account);
    }
    public static void removeItem(int account,long packId,long itemId) throws Exception {
        synchronized (MonogramPacks.class) {
            String scope=scope(account); ArrayList<Pack> packs=copy(read(scope)); boolean found=false;
            for(Pack pack:packs) if(pack.id==packId) {
                requireEditable(pack);
                for(int i=0;i<pack.items.size();i++) if(pack.items.get(i).id==itemId) {
                    // Keep the final document resolvable for old messages, as with Remove pack.
                    if(pack.items.size()==1) pack.installed=false; else pack.items.remove(i);
                    found=true;break;
                }
            }
            if(!found) throw new IllegalArgumentException("Sticker not found.");
            write(scope,packs);MonogramPickerVersion.changed(account);
        }
        refresh(account);
    }
    public static void rename(int account, long packId, long itemId, String value, boolean emoji) throws Exception {
        synchronized (MonogramPacks.class) {
            String scope = scope(account); ArrayList<Pack> packs = copy(read(scope)); boolean found=false;
            for (Pack pack : packs) if (pack.id == packId) {
                requireEditable(pack);
                if (itemId == 0) { pack.name = name(value);found=true; }
                else for (Item item : pack.items) if (item.id == itemId) { if (emoji) item.emoji = tag(value); else item.name = name(value);found=true;break; }
                break;
            }
            if(!found) throw new IllegalArgumentException("Pack or sticker not found.");
            write(scope,packs);MonogramPickerVersion.changed(account);
        }
        refresh(account);
    }
    public static void installed(int account, long id, boolean installed) throws Exception {
        synchronized (MonogramPacks.class) { String scope = scope(account); ArrayList<Pack> packs = copy(read(scope));
            for (Pack pack : packs) if (pack.id == id) pack.installed = installed; write(scope, packs);MonogramPickerVersion.changed(account); }
        refresh(account);
    }
    public static void remove(int account, long id) throws Exception {
        synchronized (MonogramPacks.class) { String scope = scope(account); ArrayList<Pack> packs = copy(read(scope));
            // Retain files for already sent messages and their inline emoji references.
            for (Pack pack : packs) if (pack.id == id) pack.installed = false; write(scope, packs);MonogramPickerVersion.changed(account); }
        refresh(account);
    }
    static final class Link { final String name; final boolean emojis; Link(String n, boolean e) { name = n; emojis = e; } }
    static Link parseLink(String value) {
        Uri uri = Uri.parse(value.trim()); String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !("t.me".equalsIgnoreCase(host) || "telegram.me".equalsIgnoreCase(host))
                || uri.getUserInfo() != null || uri.getPort() != -1 || uri.getQuery() != null || uri.getFragment() != null) throw new IllegalArgumentException("Use an https://t.me/addstickers/name or addemoji/name link.");
        java.util.List<String> path = uri.getPathSegments();
        if (path.size() != 2 || !(path.get(0).equals("addstickers") || path.get(0).equals("addemoji")) || !path.get(1).matches("[A-Za-z0-9_]{1,64}")) throw new IllegalArgumentException("Invalid Telegram pack link.");
        return new Link(path.get(1), path.get(0).equals("addemoji"));
    }
    static ArrayList<String> parseLinks(String text) {
        java.util.LinkedHashMap<String,String> links=new java.util.LinkedHashMap<>();
        for(String value:text.trim().split("[\\s,]+")) {
            Link parsed=parseLink(value);
            String canonical="https://t.me/"+(parsed.emojis ? "addemoji/" : "addstickers/")+parsed.name;
            links.putIfAbsent(canonical.toLowerCase(java.util.Locale.ROOT),canonical);
        }
        return new ArrayList<>(links.values());
    }
    private static ImportJob beginImport(int account) {
        ImportJob job = new ImportJob(account), previous = IMPORTS.putIfAbsent(job.owner, job);
        if (previous != null && (previous.progress.active || !IMPORTS.replace(job.owner, previous, job)))
            throw new IllegalStateException("A pack is already being imported. Wait for it to finish or cancel it.");
        return job;
    }
    /** Policy only: callers must enforce encrypted transport for private pack sharing. */
    public static synchronized void privatePack(int account, long id, boolean value) throws Exception {
        String scope = scope(account); ArrayList<Pack> packs = copy(read(scope));
        for (Pack pack : packs) if (pack.id == id) { pack.privatePack = value; write(scope, packs); return; }
        throw new IllegalArgumentException("Pack is no longer available.");
    }
    /** A dedicated type preserves .nzsp in Android DocumentsUI (octet-stream adds .bin). */
    public static android.content.Intent exportIntent(String name) {
        String filename=name.replace('/', '_').replace('\\','_').replace('\n','_').replace('\r','_');
        if(filename.length()>80)filename=filename.substring(0,80);
        if(filename.endsWith(".xmsp"))filename=filename.substring(0,filename.length()-5);
        if(!filename.endsWith(".nzsp"))filename+=".nzsp";
        return new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                .setType("application/vnd.monogram.sticker-pack")
                .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                .putExtra(android.content.Intent.EXTRA_TITLE,filename);
    }
    /** Returns an unencrypted app-private snapshot; the caller deletes it after saving/sharing. */
    public static Request exportArchive(int account, long packId, ArchiveCallback callback) {
        final Request request = new Request(account); final String expectedScope = scope(account);
        WORKER.execute(() -> {
            File output = null; String error = null;
            try {
                request.check(); Pack selected = null;
                synchronized (MonogramPacks.class) {
                    for (Pack pack : copy(read(expectedScope))) if (pack.id == packId) { selected = pack; break; }
                }
                if (selected == null) throw new ImportFailure("Pack is no longer available.");
                if(selected.syncPending)throw new ImportFailure("This pack is still downloading. Keep both devices connected and wait for the download to finish before exporting it.");
                selected.syncId="";for(Item item:selected.items)item.syncId="";
                File directory = new File(ApplicationLoader.applicationContext.getCacheDir(), "monogram-pack-exports/" + expectedScope);
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException();
                output = File.createTempFile("pack-", ".nzsp", directory);
                MonogramPackArchive.write(selected, directory(expectedScope), output, request::check);
                request.check();
            } catch (ImportFailure failure) { error = failure.getMessage(); }
            catch (Exception failure) { error = "Could not export the pack. Check its artwork and available storage."; }
            if (error != null && output != null) { output.delete(); output = null; }
            final File archive = output; final String failure = error;
            AndroidUtilities.runOnUIThread(() -> {
                if (request.cancelled || !request.owner.equals(owner(account))) { if (archive != null) archive.delete(); return; }
                callback.done(archive, failure);
            });
        });
        return request;
    }
    /** Account-owned, token-free import of a plaintext snapshot selected through SAF. */
    public interface PackCallback { void done(Pack pack, String error); }
    public static void startArchiveImport(int account, Uri source) {
        openArchive(account,source,true,null);
    }
    /** The caller owns URI grants; parsing, copying and validation run on the pack worker. */
    public static Request openArchive(int account, Uri source, boolean install, PackCallback callback) {
        if (source == null || !("content".equals(source.getScheme()) || "file".equals(source.getScheme())))
            throw new IllegalArgumentException("Choose a .pack, .nzsp or .xmsp file.");
        final ImportJob job = beginImport(account); final Request operation = job.request;
        final String expectedScope = scope(account); notifyImport(job);
        WORKER.execute(() -> {
            File staging = null; ArrayList<File> moved = new ArrayList<>(); String error = null; Pack opened = null;
            try {
                operation.check(); job.update("Reading archive", "", 0, 0, 0, -1);
                staging = File.createTempFile("monogram-xmsp-", "", ApplicationLoader.applicationContext.getCacheDir());
                if (!staging.delete() || !staging.mkdir()) throw new IOException();
                File archive = new File(staging, "input.xmsp");
                try (InputStream input = ApplicationLoader.applicationContext.getContentResolver().openInputStream(source);
                     FileOutputStream output = new FileOutputStream(archive)) {
                    if (input == null) throw new IOException();
                    byte[] buffer = new byte[16384]; long total = 0; int count;
                    while ((count = input.read(buffer)) != -1) {
                        operation.check(); total += count;
                        if (total > MonogramPackArchive.MAX_ARCHIVE) throw new ImportFailure("Archive exceeds the 105 MB safe size limit.");
                        output.write(buffer, 0, count); job.bytes(total, -1);
                    }
                    output.getFD().sync();
                }
                Pack pack = MonogramPackArchive.read(archive, staging, operation::check,
                        (name, completed, total) -> job.update("Checking archive artwork", name, completed, total, 0, -1));
                pack.syncId="";for(Item item:pack.items)item.syncId="";pack.privatePack=true;pack.connected=false;pack.autoSync=false;pack.installed=install;
                pack.source = "xmsp:" + UUID.randomUUID();
                job.update("Saving pack", pack.name, pack.items.size(), pack.items.size(), 0, -1);
                synchronized (MonogramPacks.class) {
                    operation.check(); ArrayList<Pack> packs = copy(read(expectedScope)); Set<Long> pending = new HashSet<>();
                    pack.id = id(expectedScope, pending);
                    File targetDir = directory(expectedScope); if (!targetDir.isDirectory() && !targetDir.mkdirs()) throw new IOException();
                    Set<String> files = new HashSet<>();
                    synchronized (operation) {
                        operation.check();
                        for (Item item : pack.items) {
                            item.id = id(expectedScope, pending);
                            if (files.add(item.file)) {
                                File target = new File(targetDir, item.file);
                                if (target.exists() || !new File(staging, item.file).renameTo(target)) throw new IOException();
                                moved.add(target);
                            }
                        }
                        operation.check(); packs.add(0, pack); write(expectedScope, packs); MonogramPickerVersion.changed(account);operation.committed = true; moved.clear();opened=pack;
                    }
                }
            } catch (Exception failure) {
                error = failure instanceof ImportFailure ? failure.getMessage() : "Invalid or unsupported pack archive, or insufficient storage. The existing packs were preserved.";
            } finally {
                for (File file : moved) file.delete();
                if (staging != null) { File[] files = staging.listFiles(); if (files != null) for (File file : files) file.delete(); staging.delete(); }
            }
            final String failure = error; final Pack result=opened;
            AndroidUtilities.runOnUIThread(() -> {
                if (!job.owner.equals(owner(account)) || IMPORTS.get(job.owner) != job) return;
                try { if (operation.committed) refresh(account); } finally { job.finished(failure); }
                if(callback!=null && !operation.cancelled) callback.done(result,failure);
            });
        });
        return operation;
    }
    /** Account-owned import: leaving a screen only removes its observer, never cancels this job. */
    public static void startImport(int account, String link) {
        importTelegram(account, parseLinks(link), new ArrayList<>());
    }
    public static void resync(int account, long packId) {
        Pack pack = pack(account, packId);
        if (pack == null || !pack.installed || !telegramSource(pack)) throw new IllegalStateException("Only connected Telegram packs can be updated.");
        ArrayList<String> links = new ArrayList<>(); links.add(pack.source);
        ArrayList<Long> ids = new ArrayList<>(); ids.add(packId);
        importTelegram(account, links, ids);
    }
    public static synchronized void autoSync(int account, long packId, boolean enabled) throws Exception {
        String scope = scope(account); ArrayList<Pack> packs = copy(read(scope));
        for (Pack pack : packs) if (pack.id == packId) {
            if (!telegramSource(pack)) throw new IllegalStateException("Detached packs cannot receive Telegram updates.");
            if (enabled && !configured(account)) throw new IllegalStateException("Add a Telegram bot token in sticker settings first.");
            pack.connected = true; pack.autoSync = enabled; write(scope, packs);
            if (enabled) scheduleAutoSync(account); return;
        }
        throw new IllegalArgumentException("Pack not found.");
    }
    private static void scheduleAutoSync(int account) {
        String expectedOwner = owner(account);
        SYNC_TASKS.computeIfAbsent(expectedOwner, ignored -> SYNC_TIMER.scheduleWithFixedDelay(() -> {
            if (!expectedOwner.equals(owner(account))) {
                java.util.concurrent.ScheduledFuture<?> stale = SYNC_TASKS.remove(expectedOwner); if (stale != null) stale.cancel(false);
                return;
            }
            try { maybeAutoSync(account); } catch (RuntimeException ignoredFailure) { }
        }, 6, 6, java.util.concurrent.TimeUnit.HOURS));
    }
    /** Called on account activation. Updates are opt-in, at most once per six hours per pack. */
    public static void maybeAutoSync(int account) {
        if (!configured(account)) return;
        ImportProgress progress = importProgress(account); if (progress != null && progress.active) return;
        long now = System.currentTimeMillis(); ArrayList<String> links = new ArrayList<>(); ArrayList<Long> ids = new ArrayList<>();
        SharedPreferences prefs = preferences(account);
        for (Pack pack : packs(account)) if (pack.installed && pack.autoSync && telegramSource(pack)) {
            scheduleAutoSync(account);
            if (now - prefs.getLong("sync-attempt-" + pack.id, pack.lastSync) >= 6 * 60 * 60 * 1000L) { links.add(pack.source); ids.add(pack.id); }
        }
        if (!ids.isEmpty()) try { importTelegram(account, links, ids); } catch (IllegalStateException busy) { }
    }
    private static void importTelegram(int account, ArrayList<String> links, ArrayList<Long> targets) {
        final String expectedScope = scope(account), encryptedToken = preferences(account).getString("token", null);
        if (encryptedToken == null) throw new IllegalStateException("Add your own Telegram bot token first. The import uses Telegram’s official Bot API.");
        final ImportJob job = beginImport(account); job.packCount = links.size(); job.packIds = new HashSet<>(targets);
        final Request operation = job.request; final String expectedOwner = job.owner;
        final SharedPreferences prefs = preferences(account);
        notifyImport(job);
        WORKER.execute(() -> {
            ArrayList<String> errors = new ArrayList<>(); int saved = 0;
            for (int packIndex = 0; packIndex < links.size(); packIndex++) {
                String currentLink = links.get(packIndex); Link parsed = parseLink(currentLink);
                long targetId = targets.isEmpty() ? 0 : targets.get(packIndex);
                job.packIndex = packIndex + 1; operation.committed = false;
                String error = null; ArrayList<File> temporary = new ArrayList<>();
                try {
                    operation.check(); Pack previous = targetId == 0 ? null : pack(account, targetId);
                    if (targetId != 0 && (previous == null || !previous.installed || !currentLink.equals(previous.source)))
                        throw new ImportFailure("The pack was detached or removed. Its local copy was preserved.");
                    if (targetId != 0) prefs.edit().putLong("sync-attempt-" + targetId, System.currentTimeMillis()).apply();
                    job.update(targetId == 0 ? "Loading pack" : "Checking for updates", "", 0, 0, 0, -1);
                    String token = new AccountVault(account).decrypt(encryptedToken);
                    JSONObject result = request(token, "getStickerSet", "name", parsed.name, operation).getJSONObject("result");
                    if (!parsed.name.equalsIgnoreCase(result.getString("name")) || parsed.emojis != "custom_emoji".equals(result.optString("sticker_type"))) throw new IOException();
                    Set<Long> pending = new HashSet<>(); Pack pack = new Pack();
                    pack.id = targetId == 0 ? id(expectedScope, pending) : targetId;
                    pack.name = name(result.getString("title")); pack.source = currentLink; pack.emojis = parsed.emojis; pack.connected = true;
                    JSONArray stickers = result.getJSONArray("stickers"); if (stickers.length() < 1) throw new ImportFailure("This pack has no stickers.");
                    synchronized (MonogramPacks.class) {
                        if (targetId == 0) for (Pack old : read(expectedScope)) if (old.source.equalsIgnoreCase(currentLink) && old.installed) throw new ImportFailure("This pack is already installed. Use Check for updates in its menu.");
                    }
                    File dir = directory(expectedScope); if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
                    pack.items.addAll(downloadItems(account, token, stickers, pack, previous, dir, expectedScope, pending, operation, job));
                    Set<String> kept = new HashSet<>(); if (previous != null) for (Item item : previous.items) kept.add(item.file);
                    for (Item item : pack.items) if (!kept.contains(item.file)) temporary.add(new File(dir, item.file));
                    job.update("Saving pack", pack.name, stickers.length(), stickers.length(), 0, -1);
                    synchronized (MonogramPacks.class) {
                        operation.check(); ArrayList<Pack> packs = copy(read(expectedScope));
                        synchronized (operation) {
                            operation.check();
                            if (targetId == 0) {
                                for (Pack old : packs) if (old.source.equalsIgnoreCase(currentLink) && old.installed) throw new ImportFailure("This pack is already installed.");
                                pack.lastSync = System.currentTimeMillis(); packs.add(0, pack);
                            } else mergeUpdate(expectedScope, packs, pack);
                            write(expectedScope, packs);if(targetId==0)MonogramPickerVersion.changed(account); operation.committed = true; temporary.clear();
                        }
                    }
                } catch (Exception failure) { error = importError(failure, job.progress); }
                finally { for (File file : temporary) file.delete(); }
                if (operation.committed) saved++;
                if (error != null) {
                    errors.add(parsed.name + ": " + error);
                    if (targetId != 0 && !operation.cancelled) synchronized (MonogramPacks.class) {
                        try {
                            operation.check(); ArrayList<Pack> packs = copy(read(expectedScope));
                            for (Pack pack : packs) if (pack.id == targetId && pack.source.equals(currentLink)) pack.syncError = error;
                            write(expectedScope, packs);
                        } catch (Exception ignored) { }
                    }
                }
                if (operation.cancelled || !expectedOwner.equals(owner(account))) break;
            }
            final boolean anySaved = saved > 0; operation.committed = anySaved && !operation.cancelled;
            final String failure = errors.isEmpty() ? null : saved + " / " + links.size() + (targets.isEmpty() ? " packs imported.\n" : " packs updated.\n") + android.text.TextUtils.join("\n", errors);
            AndroidUtilities.runOnUIThread(() -> {
                if (!expectedOwner.equals(owner(account)) || IMPORTS.get(expectedOwner) != job) return;
                try { if (anySaved) refresh(account); } finally { job.finished(failure); }
            });
        });
    }
    /** Keep the pack's position and known sticker IDs; removed artwork remains resolvable in old messages/favorites. */
    static void mergeUpdate(String scope, ArrayList<Pack> packs, Pack updated) throws Exception {
        for (int i = 0; i < packs.size(); i++) {
            Pack old = packs.get(i); if (old.id != updated.id) continue;
            if (!old.installed || !telegramSource(old) || !old.source.equals(updated.source))
                throw new ImportFailure("The pack was detached or removed while updating. Its local copy was preserved.");
            Map<Long, Item> remaining = new LinkedHashMap<>(); for (Item item : updated.items) if (remaining.put(item.id, item) != null) throw new ImportFailure("Telegram returned duplicate sticker identities. The existing pack was preserved.");
            ArrayList<Item> ordered = new ArrayList<>(), removed = new ArrayList<>();
            for (Item item : old.items) { Item replacement = remaining.remove(item.id); if (replacement != null) ordered.add(replacement); else removed.add(item); }
            ordered.addAll(remaining.values()); updated.items.clear(); updated.items.addAll(ordered);
            updated.privatePack = old.privatePack; updated.autoSync = old.autoSync; updated.lastSync = System.currentTimeMillis(); updated.syncError = "";
            packs.set(i, updated);
            if (!removed.isEmpty()) {
                Set<Long> pending = new HashSet<>(); for (Item item : updated.items) pending.add(item.id);
                Pack history = new Pack(); history.id = id(scope, pending); history.name = old.name;
                history.source = "local:telegram-history:" + old.id; history.installed = false; history.emojis = old.emojis;
                history.privatePack = old.privatePack; history.items.addAll(removed); packs.add(history);
            }
            return;
        }
        throw new ImportFailure("The pack is no longer available.");
    }
    private static final class DownloadedItem {
        final int index; final Item item;
        DownloadedItem(int index,Item item) { this.index=index;this.item=item; }
    }
    private static ArrayList<Item> downloadItems(int account,String token,JSONArray stickers,Pack pack,Pack previous,File dir,String scope,
            Set<Long> pending,Request operation,ImportJob job) throws Exception {
        Request group=new Request(account);group.parent=operation;
        java.util.concurrent.CompletionService<DownloadedItem> completion=new java.util.concurrent.ExecutorCompletionService<>(DOWNLOADS);
        ArrayList<java.util.concurrent.Future<DownloadedItem>> active=new ArrayList<>();
        ArrayList<File> temporary=new ArrayList<>();
        ArrayList<Item> items=new ArrayList<>(java.util.Collections.nCopies(stickers.length(),null));
        java.util.concurrent.atomic.AtomicLong total=new java.util.concurrent.atomic.AtomicLong();
        long[] received=new long[stickers.length()],lengths=new long[stickers.length()];java.util.Arrays.fill(lengths,-1);
        int[] done={0};int next=0,finished=0;
        try {
            while(finished<stickers.length()) {
                operation.check();
                while(next<stickers.length() && active.size()<4) {
                    final int index=next++;final JSONObject sticker=stickers.getJSONObject(index);
                    String remoteId=sticker.optString("file_unique_id", "");
                    if(remoteId.isEmpty()) remoteId="file:"+sticker.getString("file_id");
                    final String identity=remoteId;
                    Item existing=null;
                    if(previous!=null) for(Item item:previous.items) if(identity.equals(item.remoteId) && new File(dir,item.file).isFile()) { existing=item;break; }
                    if(existing!=null) {
                        if(total.addAndGet(new File(dir,existing.file).length())>MAX_PACK) throw new ImportFailure("A pack may use up to 100 MB on this phone.");
                        existing.emoji=tag(sticker.optString("emoji","🙂"));items.set(index,existing);finished++;
                        synchronized(received) { done[0]++; }
                        job.update("Files checked",pack.name,done[0],stickers.length(),total.get(),-1);continue;
                    }
                    active.add(completion.submit(() -> {
                        Request child=new Request(account);child.parent=group;
                        JSONObject remote=request(token,"getFile","file_id",sticker.getString("file_id"),child).getJSONObject("result");
                        String path=remote.getString("file_path");
                        if(!path.matches("[A-Za-z0-9_/-]+\\.(webp|png|gif|tgs|webm)") || path.contains("..")) throw new IOException();
                        Item item=new Item();item.id=id(scope,pending);item.emoji=tag(sticker.optString("emoji","🙂"));item.name="Item "+(index+1);item.remoteId=identity;
                        String ext=path.substring(path.lastIndexOf('.'));item.file=UUID.randomUUID()+ext;
                        item.mime=ext.equals(".gif") ? "image/gif" : ext.equals(".tgs") ? "application/x-tgsticker" : ext.equals(".webm") ? "video/webm" : ext.equals(".png") ? "image/png" : "image/webp";
                        item.width=dimension(sticker.optInt("width",512));item.height=dimension(sticker.optInt("height",512));
                        child.mediaDownload=true;
                        child.byteProgress=(bytes,length) -> {
                            synchronized(received) {
                                received[index]=bytes;lengths[index]=length;long downloaded=0,expected=0;
                                for(int i=0;i<received.length;i++) { downloaded+=received[i];if(lengths[i]<0) expected=-1;else if(expected>=0) expected+=lengths[i]; }
                                job.update("Downloading files",pack.name,done[0],stickers.length(),downloaded,expected);
                            }
                        };
                        byte[] data=download("https://api.telegram.org/file/bot"+token+"/"+path,MAX_FILE,child);
                        child.check();
                        try { validateMedia(data,item.mime); } catch(Exception invalid) { throw new ImportFailure("Sticker "+(index+1)+" has invalid or unsupported media."); }
                        if(total.addAndGet(data.length)>MAX_PACK) throw new ImportFailure("A pack may use up to 100 MB on this phone.");
                        File target=new File(dir,item.file);synchronized(temporary) { temporary.add(target); }
                        try(FileOutputStream output=new FileOutputStream(target)) { output.write(data);output.getFD().sync(); }
                        child.check();
                        synchronized(received) { done[0]++;job.update("Files downloaded",pack.name,done[0],stickers.length(),total.get(),-1); }
                        return new DownloadedItem(index,item);
                    }));
                }
                if(active.isEmpty()) continue;
                java.util.concurrent.Future<DownloadedItem> ready=completion.take();active.remove(ready);
                DownloadedItem item;
                try { item=ready.get(); } catch(java.util.concurrent.ExecutionException failed) {
                    Throwable cause=failed.getCause();if(cause instanceof Exception) throw (Exception)cause;throw new IOException(cause);
                }
                items.set(item.index,item.item);finished++;
            }
            operation.check();return items;
        } catch(Exception failed) {
            group.cancel();
            // Await every writer before cleanup; interrupting a Future alone does not stop its I/O.
            for(java.util.concurrent.Future<DownloadedItem> future:active) try { future.get(); } catch(Exception ignored) {}
            synchronized(temporary) { for(File file:temporary) file.delete(); }
            throw failed;
        }
    }
    /** Copy selected files into account-private storage; source paths and names are never uploaded. */
    public static Request create(int account, String title, boolean emojis, ArrayList<Uri> sources, Callback callback) {
        return create(account,title,emojis,sources,0,callback);
    }
    public static Request addItems(int account,long packId,ArrayList<Uri> sources,Callback callback) {
        Pack pack=pack(account,packId);
        if(pack==null) { callback.done("Pack not found.");return new Request(account); }
        return create(account,pack.name,pack.emojis,sources,packId,callback);
    }
    private static Request create(int account,String title,boolean emojis,ArrayList<Uri> sources,long targetPackId,Callback callback) {
        return create(account,title,emojis,sources,targetPackId,"🙂",null,0,callback);
    }
    public static Request saveSticker(int account,long packId,String title,Uri source,String stickerName,String emoji,Callback callback) {
        ArrayList<Uri> sources=new ArrayList<>();sources.add(source);
        return create(account,title,false,sources,packId,emoji,stickerName,0,callback);
    }
    public static Request replaceSticker(int account,long packId,long itemId,Uri source,String stickerName,String emoji,Callback callback) {
        Pack pack=pack(account,packId);
        if(pack==null || itemId==0) { callback.done("Sticker not found.");return null; }
        ArrayList<Uri> sources=new ArrayList<>();sources.add(source);
        return create(account,pack.name,pack.emojis,sources,packId,emoji,stickerName,itemId,callback);
    }
    private static Request create(int account,String title,boolean emojis,ArrayList<Uri> sources,long targetPackId,String emoji,String stickerName,long replacedItemId,Callback callback) {
        final Request operation = new Request(account);
        final String expectedOwner = owner(account);
        final String expectedScope = scope(account);
        final String packName;
        try { packName = name(title); if (sources.isEmpty()) throw new IllegalArgumentException("Select at least one file."); }
        catch (Exception invalid) { callback.done(invalid.getMessage()); return operation; }
        final ArrayList<Uri> selected = new ArrayList<>(sources);
        WORKER.execute(() -> {
            ArrayList<File> temporary = new ArrayList<>(); String error = null; String stage="Preparing pack";
            try {
                File dir = directory(expectedScope); if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
                Set<Long> pending = new HashSet<>(); Pack pack = new Pack(); pack.id = id(expectedScope, pending); pack.name = packName; pack.source = "local:" + UUID.randomUUID(); pack.emojis = emojis;
                long total = 0;
                for (Uri source : selected) {
                    stage="Reading selected file";
                    operation.check();
                    if (!"content".equals(source.getScheme())) throw new ImportFailure("Choose files using the file picker.");
                    byte[] data;
                    try (InputStream input = ApplicationLoader.applicationContext.getContentResolver().openInputStream(source)) {
                        if (input == null) throw new IOException(); data = bytes(input, MAX_FILE, operation);
                    }
                    stage="Decoding selected media";
                    String ext; Item item = new Item(); item.id = id(expectedScope, pending); item.name = stickerName == null ? "Item " + (pack.items.size() + 1) : name(stickerName); item.emoji = tag(emoji);
                    if (data.length >= 13 && data[0]=='G' && data[1]=='I' && data[2]=='F') {
                        ext=".gif";item.mime="image/gif";
                        item.width=(data[6]&255)|((data[7]&255)<<8);item.height=(data[8]&255)|((data[9]&255)<<8);
                        double scale=Math.min(1.0,512.0/Math.max(item.width,item.height));
                        item.width=Math.max(1,(int)Math.round(item.width*scale));item.height=Math.max(1,(int)Math.round(item.height*scale));
                    } else if (data.length > 4 && (data[0] & 255) == 31 && (data[1] & 255) == 139) { ext = ".tgs"; item.mime = "application/x-tgsticker"; item.width = item.height = 512; }
                    else if (data.length > 4 && (data[0] & 255) == 26 && (data[1] & 255) == 69 && (data[2] & 255) == 223 && (data[3] & 255) == 163) {
                        ext = ".webm"; item.mime = "video/webm"; item.width = item.height = 512;
                    } else {
                        android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
                        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
                        if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 12000 || bounds.outHeight > 12000 || (long) bounds.outWidth * bounds.outHeight > 50000000) throw new ImportFailure("Use a supported image, TGS animation or WebM video.");
                        android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options(); options.inSampleSize = 1;
                        while (Math.max(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 1024) options.inSampleSize *= 2;
                        android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, options);
                        if (bitmap == null) throw new IOException();
                        android.graphics.Bitmap scaled = null;
                        try {
                            double scale = Math.min(1.0, 512.0 / Math.max(bitmap.getWidth(), bitmap.getHeight()));
                            item.width = Math.max(1, (int) Math.round(bitmap.getWidth() * scale)); item.height = Math.max(1, (int) Math.round(bitmap.getHeight() * scale));
                            scaled = android.graphics.Bitmap.createScaledBitmap(bitmap, item.width, item.height, true);
                            ByteArrayOutputStream image = new ByteArrayOutputStream();
                            if (!scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, image)) throw new IOException();
                            data = image.toByteArray();
                        } finally { if (scaled != null && scaled != bitmap) scaled.recycle(); bitmap.recycle(); }
                        ext = ".png"; item.mime = "image/png";
                    }
                    validateMedia(data, item.mime);
                    total += data.length; if (total > MAX_PACK) throw new ImportFailure("A pack may use up to 100 MB on this phone.");
                    stage="Saving artwork";
                    item.file = UUID.randomUUID() + ext; File target = new File(dir, item.file); temporary.add(target);
                    try (FileOutputStream output = new FileOutputStream(target)) { output.write(data); output.getFD().sync(); }
                    pack.items.add(item);
                }
                stage="Saving pack metadata";
                synchronized (MonogramPacks.class) {
                    if (!expectedOwner.equals(owner(account))) throw new ImportFailure("The account changed. Create the pack again on the intended account.");
                    ArrayList<Pack> packs = new ArrayList<>(read(expectedScope));
                    synchronized (operation) {
                        operation.check();
                        if(targetPackId==0) packs.add(0,pack);
                        else {
                            packs=copy(packs); Pack target=null;
                            for(Pack candidate:packs) if(candidate.id==targetPackId && candidate.installed) target=candidate;
                            if(target==null) throw new ImportFailure("Pack no longer available.");
                            requireEditable(target);
                            int replacedIndex=-1;
                            if(replacedItemId!=0) {
                                for(int i=0;i<target.items.size();i++) if(target.items.get(i).id==replacedItemId) replacedIndex=i;
                                if(replacedIndex<0 || pack.items.size()!=1) throw new ImportFailure("Sticker no longer available in this pack.");
                            }
                            long combined=total;
                            for(Item item:target.items) if(item.id!=replacedItemId) combined+=new File(dir,item.file).length();
                            if(combined>MAX_PACK) throw new ImportFailure("A pack may use up to 100 MB on this phone.");
                            if(replacedIndex<0) target.items.addAll(pack.items);
                            else {
                                // Keep old document IDs/artwork resolvable without changing stickers in earlier messages.
                                String archiveSource="local:replaced:"+target.id;
                                Pack archive=null;
                                for(Pack candidate:packs) if(!candidate.installed && archiveSource.equals(candidate.source)) archive=candidate;
                                if(archive==null) {
                                    archive=new Pack();archive.id=pack.id;archive.name=target.name;archive.source=archiveSource;
                                    archive.installed=false;archive.emojis=target.emojis;archive.privatePack=target.privatePack;packs.add(archive);
                                }
                                archive.items.add(target.items.set(replacedIndex,pack.items.get(0)));
                            }
                        }
                        write(expectedScope, packs); MonogramPickerVersion.changed(account);temporary.clear();
                    }
                }
            } catch (ImportFailure failure) { error = failure.getMessage(); }
            catch (Exception unavailable) {
                org.telegram.messenger.FileLog.e(unavailable);
                error="Could not save the sticker: "+stage+" ("+unavailable.getClass().getSimpleName()+").";
            }
            finally { for (File file : temporary) file.delete(); }
            final String failure = error;
            AndroidUtilities.runOnUIThread(() -> { if (!expectedOwner.equals(owner(account)) || operation.cancelled) return; if (failure == null) refresh(account); callback.done(failure); });
        });
        return operation;
    }
    static void validateMedia(byte[] data, String mime) throws Exception {
        if (data.length < 8 || data.length > MAX_FILE) throw new IOException();
        if ("application/x-tgsticker".equals(mime)) {
            try (java.util.zip.GZIPInputStream input = new java.util.zip.GZIPInputStream(new ByteArrayInputStream(data))) {
                JSONObject animation = new JSONObject(new String(bytes(input, 2 * 1024 * 1024), "UTF-8"));
                if (animation.optInt("w") != 512 || animation.optInt("h") != 512 || animation.optDouble("fr") <= 0 || animation.optDouble("fr") > 60
                        || animation.optDouble("op") - animation.optDouble("ip") > animation.optDouble("fr") * 3 || !animation.has("layers")) throw new IOException();
            }
        } else if ("image/gif".equals(mime)) {
            if(data.length<14 || data[0]!='G' || data[1]!='I' || data[2]!='F' || data[3]!='8'
                    || (data[4]!='7' && data[4]!='9') || data[5]!='a') throw new IOException("Invalid GIF.");
            int width=(data[6]&255)|((data[7]&255)<<8),height=(data[8]&255)|((data[9]&255)<<8);
            if(width<1 || height<1 || width>12000 || height>12000 || (long)width*height>50000000) throw new IOException("GIF dimensions are too large.");
        } else if ("image/webp".equals(mime)) {
            if (data.length < 12 || data[0] != 'R' || data[1] != 'I' || data[2] != 'F' || data[3] != 'F' || data[8] != 'W' || data[9] != 'E' || data[10] != 'B' || data[11] != 'P') throw new IOException();
        } else if ("image/png".equals(mime)) {
            if ((data[0] & 255) != 137 || data[1] != 'P' || data[2] != 'N' || data[3] != 'G' || data[4] != 13 || data[5] != 10 || data[6] != 26 || data[7] != 10) throw new IOException();
        } else if ("video/webm".equals(mime)) {
            if ((data[0] & 255) != 26 || (data[1] & 255) != 69 || (data[2] & 255) != 223 || (data[3] & 255) != 163) throw new IOException();
        } else throw new IOException();
    }
    private static final class ImportFailure extends IOException { ImportFailure(String text) { super(text); } }
    // Only fixed, redacted categories leave this boundary; API descriptions can contain secrets.
    static IOException telegramError(int status, JSONObject response) {
        int code = response == null ? status : response.optInt("error_code", status);
        String description = response == null ? "" : response.optString("description", "").toLowerCase(Locale.ROOT);
        String reason;
        if (code == 401 || status == 401 || description.contains("unauthorized")) reason = "Bot token was rejected. Replace it in pack settings.";
        else if (description.contains("stickerset_invalid") || description.contains("sticker set not found")) reason = "Telegram could not find that sticker pack. Check its link.";
        else if (description.contains("file is too big") || code == 413 || status == 413) reason = "File exceeds Telegram's bot download size limit.";
        else if (code == 429 || status == 429) reason = "Telegram is rate limiting this bot. Try again later.";
        else if (code == 403 || status == 403) reason = "Telegram denied this bot access.";
        else if (code == 404 || status == 404) reason = "Telegram API or file was not found. Check the bot token and retry.";
        else if (code >= 500 || status >= 500) reason = "Telegram service is temporarily unavailable.";
        else reason = "Telegram rejected the request.";
        return new ImportFailure(reason + " (HTTP " + status + ", API " + code + ")");
    }
    static String importError(Exception failure, ImportProgress progress) {
        String reason;
        if (failure instanceof ImportFailure) reason = failure.getMessage();
        else if (failure instanceof java.net.SocketTimeoutException) reason = "Connection timed out. Check the connection and retry.";
        else if (failure instanceof java.net.UnknownHostException || failure instanceof java.net.ConnectException) reason = "Could not reach Telegram. Check the connection and retry.";
        else if (failure instanceof javax.net.ssl.SSLException) reason = "A secure connection to Telegram could not be established.";
        else if (progress.stage.endsWith("Checking file")) reason = "Downloaded file is invalid or uses unsupported media.";
        else if (failure instanceof org.json.JSONException) reason = "Telegram returned incomplete or unsupported pack data.";
        else reason = "Import failed. Check the connection and available storage, then retry.";
        return reason + " Stage: " + progress.stage + (progress.total > 0 ? " (item " + Math.min(progress.completed + 1, progress.total) + "/" + progress.total + ")." : ".");
    }
    private static JSONObject request(String token, String method, String key, String value, Request operation) throws Exception {
        String url = "https://api.telegram.org/bot" + token + "/" + method + "?" + key + "=" + Uri.encode(value);
        JSONObject object = new JSONObject(new String(download(url, MAX_MANIFEST, operation), "UTF-8"));
        if (!object.optBoolean("ok")) throw telegramError(200, object); return object;
    }
    private static byte[] download(String value, int limit, Request operation) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(value).openConnection();
        connection.setConnectTimeout(10000); connection.setReadTimeout(20000); connection.setInstanceFollowRedirects(false);
        try { operation.attach(connection);
            int status = connection.getResponseCode();
            if (status != 200) {
                JSONObject error = null;
                try (InputStream input = connection.getErrorStream()) {
                    if (input != null) error = new JSONObject(new String(bytes(input, 65536, operation), "UTF-8"));
                } catch (Exception ignored) { operation.check(); }
                throw telegramError(status, error);
            }
            if (connection.getContentLength() > limit) throw new ImportFailure(operation.mediaDownload ? "File exceeds the 20 MB Telegram download limit." : "Telegram response exceeds the safe size limit.");
            if (operation.mediaDownload) {
                operation.downloadLength = connection.getContentLength() >= 0 ? connection.getContentLength() : -1;
                if(operation.importJob!=null) operation.importJob.bytes(0, operation.downloadLength);
                if(operation.byteProgress!=null) operation.byteProgress.accept(0L,operation.downloadLength);
            }
            try (InputStream input = connection.getInputStream()) { return bytes(input, limit, operation); }
        } finally { operation.detach(connection); connection.disconnect(); }
    }
    private static byte[] bytes(InputStream input, int limit) throws Exception { return bytes(input, limit, null); }
    private static byte[] bytes(InputStream input, int limit, Request operation) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream(); byte[] buffer = new byte[16384]; int count;
        while ((count = input.read(buffer)) != -1) { if (operation != null) operation.check(); if (body.size() + count > limit) throw new ImportFailure(operation != null && operation.mediaDownload ? "File exceeds the 20 MB Telegram download limit." : "Input exceeds the safe size limit."); body.write(buffer, 0, count);
            if(operation!=null && operation.byteProgress!=null) operation.byteProgress.accept((long)body.size(),operation.downloadLength);
            if (operation != null && operation.importJob != null && operation.mediaDownload) operation.importJob.bytes(body.size(), operation.downloadLength);
        }
        return body.toByteArray();
    }
}
