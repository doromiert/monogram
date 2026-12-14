// SPDX-License-Identifier: AGPL-3.0-only
package com.negzero.monogram.xmpp;

import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.jivesoftware.smack.XMPPConnection;
import org.jivesoftware.smack.packet.*;
import org.jivesoftware.smack.parsing.StandardExtensionElementProvider;
import org.jivesoftware.smack.provider.ProviderManager;
import org.jivesoftware.smackx.disco.ServiceDiscoveryManager;
import org.jivesoftware.smackx.pep.*;
import org.jxmpp.jid.impl.JidCreate;
import org.signal.libsignal.protocol.SignalProtocolAddress;

/** Independent hybrid profile with its own local key store. Blocking operations belong on the existing crypto worker. */
public final class XmppPqOmemo implements AutoCloseable {
    public static final String NS = PqOmemoBundle.NS;
    public final PqOmemoDevice device;
    private final XMPPConnection connection;
    private final PqOmemoPep pep;
    private final SecureRandom random = new SecureRandom();
    private final Map<String,PqOmemoBundle> bundles = new ConcurrentHashMap<>();
    private final Map<String,Long> refreshed = new ConcurrentHashMap<>();
    private final Map<String,Object> cacheEpochs = new HashMap<>();
    private final Map<String,Set<Integer>> deviceLists = new ConcurrentHashMap<>();
    private final Map<String,Long> listsRefreshed = new ConcurrentHashMap<>();
    private final java.util.concurrent.ExecutorService ownRepairs = java.util.concurrent.Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r,"PQ device announcement"); t.setDaemon(true); return t; });
    private final java.util.concurrent.atomic.AtomicBoolean repairPending = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile Exception lastError;
    private final PepListener listener;
    private final Consumer<String> changed;
    private volatile boolean ready, closed;

    public XmppPqOmemo(XMPPConnection connection,PqOmemoDevice device,Consumer<String> changed) {
        this.connection = connection; this.device = device; this.changed = changed; pep = new PqOmemoPep(connection,device);
        FileShare.initialize(); MessageCorrection.initialize(); MessageReactions.initialize(); MessageRetraction.initialize(); MessageMarkup.initialize();
        ProviderManager.addExtensionProvider("encrypted",NS,StandardExtensionElementProvider.INSTANCE);
        listener = (from,event,message) -> {
            String node = event.getEvent().getNode();
            if (closed || !PqOmemoPep.DEVICES.equals(node) && !PqOmemoPep.BUNDLES.equals(node)) return;
            String peer = from.toString();
            synchronized (XmppPqOmemo.this) {
                cacheEpochs.put(peer,new Object());
                try{markDiscovered(peer,0);}catch(Exception failure){lastError=failure;}
                // Prekey replenishment does not revoke an established ratchet or the active device list.
                if(PqOmemoPep.DEVICES.equals(node)) {
                    try {
                        org.jivesoftware.smackx.pubsub.NodeExtension update=event.getEvent();
                        if(update instanceof org.jivesoftware.smackx.pubsub.ItemsExtension) {
                            java.util.List<? extends NamedElement> items=((org.jivesoftware.smackx.pubsub.ItemsExtension)update).getItems();
                            if(items.size()==1 && items.get(0) instanceof org.jivesoftware.smackx.pubsub.PayloadItem) {
                                org.jivesoftware.smackx.pubsub.PayloadItem<?> item=(org.jivesoftware.smackx.pubsub.PayloadItem<?>)items.get(0);
                                if("current".equals(item.getId()) && item.getPayload()!=null) {
                                    StandardExtensionElement value=StandardExtensionElementProvider.INSTANCE.parse(org.jivesoftware.smack.util.PacketParserUtils.getParserFor(item.getPayload().toXML().toString()));
                                    Set<Integer> ids=Omemo2DeviceList.ids(value,NS);
                                    if(ids.size()>128)throw new java.security.GeneralSecurityException("Invalid PQ device list");
                                    rememberDevices(peer,ids);
                                }
                            } else if(items.size()==1 && items.get(0) instanceof org.jivesoftware.smackx.pubsub.RetractItem
                                    && "current".equals(((org.jivesoftware.smackx.pubsub.RetractItem)items.get(0)).getId())) {
                                rememberDevices(peer,Collections.emptySet());
                            }
                        } else if(event.getEventType()==org.jivesoftware.smackx.pubsub.EventElementType.delete || event.getEventType()==org.jivesoftware.smackx.pubsub.EventElementType.purge) {
                            rememberDevices(peer,Collections.emptySet());
                        }
                    } catch(Exception failure){lastError=failure;}
                }
                refreshed.keySet().removeIf(key -> key.startsWith(peer + "\n"));
                // Keep the last validated public bundle; notifications only expire discovery freshness.
            }
            if (ready && peer.equals(device.jid) && repairPending.compareAndSet(false,true)) {
                try { ownRepairs.execute(() -> {
                    try {
                        Object epoch;
                        synchronized(XmppPqOmemo.this){epoch=cacheEpochs.get(device.jid);}
                        if(ready()) {
                            Set<Integer> ids=pep.announce();
                            synchronized(XmppPqOmemo.this){if(ready() && cacheEpochs.get(device.jid)==epoch)rememberDevices(device.jid,ids);}
                        }
                    }
                    catch(Exception error) { lastError = error; }
                    finally { repairPending.set(false); }
                }); } catch(java.util.concurrent.RejectedExecutionException stopped) { repairPending.set(false); }
            }
            changed.accept(peer);
        };
        PepManager.getInstanceFor(connection).addPepListener(listener);
    }
    public boolean ready() { return ready && !closed; }
    public synchronized void initialize() throws Exception {
        if (closed) throw new IllegalStateException("PQ session closed");
        ready = false; cacheEpochs.clear(); bundles.clear(); refreshed.clear(); deviceLists.clear(); listsRefreshed.clear();
        rememberDevices(device.jid,pep.initialize(device.prepare()));
        ServiceDiscoveryManager disco = ServiceDiscoveryManager.getInstanceFor(connection);
        for (String feature : new String[]{NS,PqOmemoPep.DEVICES + "+notify",PqOmemoPep.BUNDLES + "+notify",NS + ":pqxdh",NS + ":spqr",NS + ":bundle-v4",NS + ":kex-auth"}) disco.addFeature(feature);
        ready = true; connection.sendStanza(new Presence(Presence.Type.available));
    }
    private PqOmemoBundle bundle(String peer,int id,boolean force,String conversation) throws Exception {
        String key = peer + "\n" + id; final Object epoch;
        synchronized (this) {
            requireReady(); epoch=cacheEpochs.computeIfAbsent(peer,k -> new Object());
            Long time=refreshed.get(key);
            if (!force && time != null && System.nanoTime()-time < java.util.concurrent.TimeUnit.HOURS.toNanos(1)) {
                PqOmemoBundle cached=bundles.get(key);
                if(cached!=null)device.trustAutomatically(peer,id,cached,conversation);
                return cached;
            }
        }
        // Network and signature validation must not hold the ratchet monitor.
        final PqOmemoBundle found;
        try {
            StandardExtensionElement xml=pep.item(peer,PqOmemoPep.BUNDLES,Integer.toString(id));
            found=xml==null ? null : PqOmemoBundle.parse(xml);
        } catch(Exception failure) {
            synchronized(this) {
                if(cacheEpochs.get(peer)==epoch) {refreshed.remove(key);}
            }
            throw failure;
        }
        synchronized (this) {
            requireReady();
            if(cacheEpochs.get(peer)!=epoch)throw new java.security.GeneralSecurityException("PQ keys changed during discovery; retry");
            if(found==null)bundles.remove(key);
            else {device.observe(peer,id,found,conversation);bundles.put(key,found);}
            // Cache only confirmed absence; transport/authentication failures never reach here.
            refreshed.put(key,System.nanoTime());return found;
        }
    }
    public List<PqOmemoDevice.Fingerprint> discover(String peer) throws Exception {
        return discover(peer,null);
    }
    public List<PqOmemoDevice.Fingerprint> discover(String peer,String conversation) throws Exception {return discover(peer,conversation,false);}
    public List<PqOmemoDevice.Fingerprint> discover(String peer,String conversation,boolean force) throws Exception {
        if (conversation != null) conversation = PqOmemoDevice.bare(conversation);
        requireReady(); peer = PqOmemoDevice.bare(peer);
        Set<Integer> remembered=force ? null : rememberedDevices(peer);
        Set<Integer> active;
        if(remembered!=null && discoveryFresh(peer))active=new LinkedHashSet<>(remembered);
        else {
            active=new LinkedHashSet<>(devices(peer,force));
            for(int id:new TreeSet<>(active))if(!peer.equals(device.jid) || id!=device.id) {
                if(bundle(peer,id,force,conversation)==null && !hasTrustedSession(peer,id))active.remove(id);
            }
            markDiscovered(peer,System.currentTimeMillis());
        }
        List<PqOmemoDevice.Fingerprint> result = new ArrayList<>();
        for (PqOmemoDevice.Fingerprint key : device.fingerprints(peer,conversation)) result.add(key.withActive(active.contains(key.device)));
        return result;
    }
    private static String discoveryKey(String peer){return "discovery/"+Base64.getUrlEncoder().withoutPadding().encodeToString(peer.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    private boolean discoveryFresh(String peer)throws Exception {
        try(PqOmemoRecords tx=device.records.begin()) {
            byte[] data=tx.get(discoveryKey(peer));if(data==null)return false;
            if(data.length!=8)throw new java.security.GeneralSecurityException("Invalid discovery timestamp");
            long time=java.nio.ByteBuffer.wrap(data).getLong(),age=System.currentTimeMillis()-time;
            return time>0 && age>=0 && age<java.util.concurrent.TimeUnit.HOURS.toMillis(1);
        }
    }
    private void markDiscovered(String peer,long time)throws Exception {
        try(PqOmemoRecords tx=device.records.begin()){tx.put(discoveryKey(peer),java.nio.ByteBuffer.allocate(8).putLong(time).array());tx.commit();}
    }
    private Set<Integer> devices(String peer,boolean force) throws Exception {
        final Object epoch;
        synchronized (this) {
            requireReady();epoch=cacheEpochs.computeIfAbsent(peer,k -> new Object());
            Long time=listsRefreshed.get(peer);Set<Integer> cached=deviceLists.get(peer);
            if(!force && cached!=null && time!=null && System.nanoTime()-time < java.util.concurrent.TimeUnit.HOURS.toNanos(1))return cached;
        }
        Set<Integer> found=new LinkedHashSet<>(pep.devices(peer));
        if(found.size()>128)throw new java.security.GeneralSecurityException("Experimental PQ device list exceeds its supported limit");
        synchronized (this) {
            requireReady();
            if(cacheEpochs.get(peer)!=epoch)throw new java.security.GeneralSecurityException("PQ devices changed during discovery; retry");
            rememberDevices(peer,found);return found;
        }
    }
    private void rememberDevices(String peer,Set<Integer> ids) throws Exception {
        try(PqOmemoRecords tx=device.records.begin()) {
            java.nio.ByteBuffer bytes=java.nio.ByteBuffer.allocate(4+4*ids.size());bytes.putInt(1);
            for(int id:new TreeSet<>(ids))bytes.putInt(id);byte[] encoded=bytes.array();
            String key = devicesKey(peer);
            if (tx.get(key + "/refresh") != null || !Arrays.equals(encoded,tx.get(key))) {
                tx.put(key,encoded);
                tx.put(key + "/refresh",null);
                tx.commit();
            }
        }
        deviceLists.put(peer,new LinkedHashSet<>(ids));listsRefreshed.put(peer,System.nanoTime());
    }
    private boolean hasTrustedSession(String peer,int id) throws Exception {
        SignalProtocolAddress address=PqOmemoDevice.remote(peer,id);
        try(PqOmemoRecords tx=device.records.begin()) {
            byte[] trusted=tx.get(PqOmemoSignalStore.trust(address)),observed=tx.get(PqOmemoSignalStore.observed(address));
            return trusted!=null && trusted.length==2625 && java.util.Arrays.equals(trusted,observed)
                    && tx.get("blocked/"+PqOmemoSignalStore.peer(address))==null && device.store(tx).containsSession(address);
        }
    }
    private static String devicesKey(String peer) {
        return "cached-devices/"+Base64.getUrlEncoder().withoutPadding().encodeToString(peer.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    private Set<Integer> rememberedDevices(String peer) throws Exception {
        try(PqOmemoRecords tx=device.records.begin()) {
            String key = devicesKey(peer);
            if (tx.get(key + "/refresh") != null) return null;
            byte[] encoded=tx.get(key);if(encoded==null)return null;
            if(encoded.length<4 || encoded.length>516 || encoded.length%4!=0)throw new java.security.GeneralSecurityException("Invalid cached PQ device list");
            java.nio.ByteBuffer bytes=java.nio.ByteBuffer.wrap(encoded);
            if(bytes.getInt()!=1)throw new java.security.GeneralSecurityException("Invalid cached PQ device list");
            Set<Integer> ids=new TreeSet<>();while(bytes.hasRemaining()){int id=bytes.getInt();if(id<=0 || !ids.add(id))throw new java.security.GeneralSecurityException("Invalid cached PQ device list");}
            return ids;
        }
    }
    private void authenticatedSender(String peer,int sender) throws Exception {
        Set<Integer> ids = deviceLists.get(peer);
        if (ids == null) ids = rememberedDevices(peer);
        if (ids == null || ids.contains(sender)) return;
        // Never add a device based on an incoming stanza. Reconcile against
        // the next authoritative list before using the fast send path again.
        cacheEpochs.put(peer,new Object());
        deviceLists.remove(peer);
        listsRefreshed.remove(peer);
        try (PqOmemoRecords tx = device.records.begin()) {
            tx.put(devicesKey(peer) + "/refresh",new byte[]{1});
            tx.put(discoveryKey(peer),null);
            tx.commit();
        }
    }
    private List<PqOmemoMessage.Target> sessionTargets(String peer,String conversation) throws Exception {
        Map<Integer,PqOmemoDevice.Fingerprint> known=new TreeMap<>();
        for(PqOmemoDevice.Fingerprint key:device.fingerprints(peer,conversation))known.put(key.device,key);
        Set<Integer> ids=deviceLists.get(peer);
        if(ids==null)ids=rememberedDevices(peer);
        if(ids==null)return null;
        List<PqOmemoMessage.Target> result=new ArrayList<>();
        for(int id:ids) {
            if(peer.equals(device.jid) && id==device.id)continue;
            PqOmemoDevice.Fingerprint key=known.get(id);
            if(key!=null && key.blocked)continue;
            if(key==null || !key.trusted || !hasTrustedSession(peer,id))return null;
            result.add(new PqOmemoMessage.Target(peer,id,null));
        }
        return result.isEmpty() && !peer.equals(device.jid) ? null : result;
    }
    private List<PqOmemoMessage.Target> targets(Collection<String> peers,String conversation,boolean cached) throws Exception {
        List<PqOmemoMessage.Target> result = new ArrayList<>();
        for (String peer : new LinkedHashSet<>(peers)) {
            peer = PqOmemoDevice.bare(peer); int count = 0,missing = 0;
            List<PqOmemoMessage.Target> sessions=cached ? sessionTargets(peer,conversation) : null;
            if(sessions!=null){result.addAll(sessions);continue;}
            for (int id : new TreeSet<>(devices(peer,false))) if (!peer.equals(device.jid) || id != device.id) {
                SignalProtocolAddress address = PqOmemoDevice.remote(peer,id);
                try (PqOmemoRecords tx = device.records.begin()) {
                    if (tx.get("blocked/" + PqOmemoSignalStore.peer(address)) != null) continue;
                }
                if(cached && hasTrustedSession(peer,id)) {result.add(new PqOmemoMessage.Target(peer,id,null));count++;continue;}
                // New sessions need fresh one-time prekeys, never a discovery snapshot.
                PqOmemoBundle keys=bundle(peer,id,true,conversation);
                // A confirmed absent bundle cannot start a session; an existing pinned ratchet needs no prekeys.
                if(keys==null && !hasTrustedSession(peer,id)) { missing++;continue; }
                result.add(new PqOmemoMessage.Target(peer,id,keys)); count++;
            }

            if (count == 0 && !peer.equals(device.jid)) throw new java.security.GeneralSecurityException(missing>0
                    ? "Recipient PQ encryption keys are unavailable; they need to reconnect and republish their keys"
                    : "Contact has no unblocked experimental PQ devices");
        }
        return result;
    }
    public synchronized void probe(String peer) throws Exception {
        requireReady(); peer=PqOmemoDevice.bare(peer);
        targets(Arrays.asList(peer,device.jid),peer,true);
    }
    public synchronized Message encrypt(Message plaintext) throws Exception {
        Omemo2Payload.direct(plaintext);
        return encrypt(plaintext,Arrays.asList(plaintext.getTo().asBareJid().toString(),device.jid));
    }
    synchronized Message encrypt(Message plaintext,Collection<String> recipients) throws Exception {
        requireReady();
        Message wire = new Message(plaintext.getTo(),plaintext.getType()); wire.setFrom(plaintext.getFrom()); wire.setStanzaId(plaintext.getStanzaId());
        String conversation=plaintext.getTo().asBareJid().toString();
        StandardExtensionElement encrypted;
        try {encrypted=PqOmemoMessage.encrypt(device,plaintext,targets(recipients,conversation,true),random);}
        catch(Exception failed) {
            if(!(failed instanceof java.security.GeneralSecurityException) && !failed.getClass().getName().startsWith("org.signal.libsignal.protocol."))throw failed;
            // No stanza was transmitted and the ratchet transaction rolled back: one fresh-key recovery.
            for(String peer:recipients) {
                cacheEpochs.put(peer,new Object());
                deviceLists.remove(peer);listsRefreshed.remove(peer);
                refreshed.keySet().removeIf(key->key.startsWith(peer+"\n"));
                bundles.keySet().removeIf(key->key.startsWith(peer+"\n"));
            }
            try {encrypted=PqOmemoMessage.encrypt(device,plaintext,targets(recipients,conversation,false),random);}
            catch(Exception retry){retry.addSuppressed(failed);throw retry;}
        }
        wire.addExtension(encrypted);
        wire.addExtension(StandardExtensionElement.builder("store","urn:xmpp:hints").build()); return wire;
    }
    public static final class Received {
        public final Message outer,content;
        public final String fingerprint,digest,archiveId;
        public final long timestamp;
        final RoomCryptoContext room;
        Received(PqOmemoJournal.Entry entry) {
            room=entry.room;outer = entry.outer; content = entry.content; fingerprint = entry.fingerprint;
            digest = entry.digest; timestamp = entry.timestamp; archiveId = entry.archive;
        }
    }
    public synchronized Received receive(Message outer,String sender,String destination,long timestamp,String archive) throws Exception {
        Omemo2Payload.direct(outer);
        return receive(outer,sender,destination,timestamp,archive,null);
    }
    synchronized Received receive(RoomCryptoContext route,String archive) throws Exception {
        return receive(route.outer,route.author,route.room,route.timestamp,archive,route);
    }
    private Received receive(Message outer,String sender,String destination,long timestamp,String archive,RoomCryptoContext room) throws Exception {
        // A PEP outage prevents publication, not use of existing local keys.
        if (closed) throw new IllegalStateException("PQ session closed");
        String digest = PqOmemoJournal.digest(outer,sender,destination);
        try (PqOmemoRecords tx = device.records.begin()) {
            PqOmemoJournal.Entry cached = PqOmemoJournal.find(tx,digest);
            if (cached != null) return new Received(cached);
        }
        final PqOmemoJournal.Entry[] saved = new PqOmemoJournal.Entry[1];
        PqOmemoMessage.decrypt(device,outer,sender,destination,timestamp,(tx,content) -> {
            StandardExtensionElement root = outer.getExtension("encrypted",NS), header = PqOmemoBundle.one(root,"header");
            int sid = Integer.parseInt(header.getAttributeValue("sid"));
            byte[] hybrid = tx.get(PqOmemoSignalStore.trust(PqOmemoDevice.remote(sender,sid)));
            if (hybrid == null || hybrid.length != 2625) throw PqOmemoBundle.invalid();
            String fingerprint = PqOmemoBundle.fingerprint(Arrays.copyOf(hybrid,33),Arrays.copyOfRange(hybrid,33,hybrid.length));
            saved[0] = new PqOmemoJournal.Entry(digest,fingerprint,outer,content,timestamp,archive,room);
            PqOmemoJournal.save(tx,saved[0]);
        });
        if (archive == null && (room == null || !room.archived)
                && org.jivesoftware.smackx.delay.DelayInformationManager.getDelayTimestamp(outer) == null) {
            try {
                StandardExtensionElement encrypted = outer.getExtension("encrypted", NS);
                int sid = Integer.parseInt(PqOmemoBundle.one(encrypted,"header").getAttributeValue("sid"));
                authenticatedSender(sender, sid);
            } catch (Exception metadataFailure) {
                // Receipt and durable plaintext already committed. Do not mask them with a cache error.
                lastError = metadataFailure;
            }
        }
        return new Received(saved[0]);
    }
    public synchronized List<Received> pending() throws Exception {
        List<Received> pending = new ArrayList<>();
        try (PqOmemoRecords tx = device.records.begin()) { for (PqOmemoJournal.Entry entry : PqOmemoJournal.pending(tx)) pending.add(new Received(entry)); }
        return pending;
    }
    /** Call only after durable message-store acceptance. Reconnects retain everything not accepted. */
    public synchronized void accepted(Received received) {
        if (received == null || !received.digest.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid PQ journal token");
        try (PqOmemoRecords tx = device.records.begin()) { tx.put("incoming/" + received.digest,null); tx.commit(); }
    }
    public String ownFingerprint() throws Exception {
        try (PqOmemoRecords tx = device.records.begin()) { return PqOmemoBundle.fingerprint(device.store(tx).getIdentityKeyPair().getPublicKey().serialize(),device.pq(tx).getPublicKey().serialize()); }
    }
    public void replenish() throws Exception {
        final PqOmemoBundle bundle;
        synchronized(this) {requireReady();bundle=device.prepare();}
        pep.publishBundle(bundle);
    }
    public void replenishIfNeeded() throws Exception {
        boolean shortfall;
        try (PqOmemoRecords tx = device.records.begin()) {
            int kem = 0; for (String key : tx.keys("kem/")) if (tx.get("last-resort/" + key.substring(4)) == null) kem++;
            shortfall = tx.keys("prekey/").size() < 16 || kem < 16;
        }
        if (shortfall) replenish();
    }
    private void requireReady() { if (!ready()) throw new IllegalStateException("Experimental PQ OMEMO is not initialized"); }
    @Override public synchronized void close() { closed = true; ready = false; ownRepairs.shutdownNow(); PepManager.getInstanceFor(connection).removePepListener(listener); cacheEpochs.clear(); bundles.clear(); refreshed.clear(); deviceLists.clear(); listsRefreshed.clear(); }
}
