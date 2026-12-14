package com.negzero.monogram.xmpp;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Exercise the real Smack IQ path without real accounts or network traffic. */
class PqOmemoSendLatencyTest {
    @Test void localRatchetTimings() throws Exception {
        PqOmemoNativeTest.Pair p = new PqOmemoNativeTest.Pair();
        long start = System.nanoTime();
        org.jivesoftware.smack.packet.Message first = p.send(p.alice,p.bob,p.bobBundle,"initial");
        long initial = System.nanoTime()-start;
        assertEquals("initial",p.receive(p.bob,p.alice,first).getBody());
        assertEquals("reply",p.receive(p.alice,p.bob,p.send(p.bob,p.alice,p.aliceBundle,"reply")).getBody());
        long[] times = new long[200];
        java.lang.management.ThreadMXBean cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        long cpuStart=cpu.getCurrentThreadCpuTime();
        for (int n=0;n<times.length;n++) {
            start=System.nanoTime();
            org.jivesoftware.smack.packet.Message message=p.send(p.alice,p.bob,p.bobBundle,"warm " + n);
            times[n]=System.nanoTime()-start;
            assertEquals("warm " + n,p.receive(p.bob,p.alice,message).getBody());
        }
        java.util.Arrays.sort(times);
        System.out.printf("PQ local encryption: initial %.2f ms; warm median %.2f ms, max %.2f ms; send+receive CPU %.2f ms%n",initial/1e6,times[times.length/2]/1e6,times[times.length-1]/1e6,(cpu.getCurrentThreadCpuTime()-cpuStart)/1e6);
    }
    private static void ready(XmppPqOmemo service) throws Exception {
        java.lang.reflect.Field ready=XmppPqOmemo.class.getDeclaredField("ready");ready.setAccessible(true);ready.setBoolean(service,true);
    }
    @Test void backgroundDiscoveryDoesNotBlockEstablishedSend() throws Exception {
        PqOmemoNativeTest.Pair pair=new PqOmemoNativeTest.Pair();
        java.util.concurrent.CountDownLatch entered=new java.util.concurrent.CountDownLatch(1),release=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean slow=new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.ExecutorService tasks=java.util.concurrent.Executors.newFixedThreadPool(2);
        try(MixTestConnection connection=new MixTestConnection();XmppPqOmemo service=new XmppPqOmemo(connection,pair.alice,peer -> {})) {
            ready(service);
            connection.response=iq -> {
                String xml=XmppXml.string(iq);
                if(xml.contains("<items")) {
                    boolean devices=xml.contains(PqOmemoPep.DEVICES);
                    if(!devices && slow.get()) {
                        entered.countDown();
                        try { if(!release.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("fixture release timed out"); }
                        catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                    }
                    boolean own=iq.getTo()==null || iq.getTo().asBareJid().toString().equals(pair.alice.jid);
                    String node=devices ? PqOmemoPep.DEVICES : PqOmemoPep.BUNDLES;
                    String id=devices ? "current" : Integer.toString(pair.bob.id);
                    String value=devices ? "<devices xmlns='"+XmppPqOmemo.NS+"'><device id='"+(own ? pair.alice.id : pair.bob.id)+"'/></devices>" : pair.bobBundle.xml().toXML().toString();
                    return "<pubsub xmlns='http://jabber.org/protocol/pubsub'><items node='"+node+"'><item id='"+id+"'>"+value+"</item></items></pubsub>";
                }
                return connection.standard(iq);
            };
            org.jivesoftware.smack.packet.Message plain=new org.jivesoftware.smack.packet.Message(org.jxmpp.jid.impl.JidCreate.entityBareFrom(pair.bob.jid),org.jivesoftware.smack.packet.Message.Type.chat);
            plain.setFrom(connection.getUser());plain.setStanzaId("warm");plain.setBody("warm");
            service.encrypt(plain);
            slow.set(true);
            // A normal lookup now hits the hourly cache. Exercise a real,
            // explicitly requested refresh while the warm send runs.
            java.util.concurrent.Future<?> review=tasks.submit(() -> {try {service.discover(pair.bob.jid,null,true);}catch(Exception e){throw new RuntimeException(e);}});
            assertTrue(entered.await(2,java.util.concurrent.TimeUnit.SECONDS));
            long start=System.nanoTime();
            java.util.concurrent.Future<org.jivesoftware.smack.packet.Message> send=tasks.submit(() -> service.encrypt(plain));
            try {
                org.jivesoftware.smack.packet.Message wire=send.get(350,java.util.concurrent.TimeUnit.MILLISECONDS);
                System.out.printf("Send while key discovery is stalled: %.2f ms%n",(System.nanoTime()-start)/1e6);
                assertEquals("warm",pair.receive(pair.bob,pair.alice,wire).getBody());
            } finally {release.countDown();}
            review.get(2,java.util.concurrent.TimeUnit.SECONDS);
        } finally {release.countDown();tasks.shutdownNow();}
    }
    private static void primeDeviceLists(PqOmemoNativeTest.Pair pair) throws Exception {
        try(MixTestConnection connection=new MixTestConnection();XmppPqOmemo service=new XmppPqOmemo(connection,pair.alice,peer->{})) {
            ready(service);
            connection.response=iq->{
                if(XmppXml.string(iq).contains("<items")) {
                    boolean own=iq.getTo()==null || iq.getTo().asBareJid().toString().equals(pair.alice.jid);
                    return "<pubsub xmlns='http://jabber.org/protocol/pubsub'><items node='"+PqOmemoPep.DEVICES+"'><item id='current'><devices xmlns='"+XmppPqOmemo.NS+"'><device id='"+(own?pair.alice.id:pair.bob.id)+"'/></devices></item></items></pubsub>";
                }
                return connection.standard(iq);
            };
            Method lists=XmppPqOmemo.class.getDeclaredMethod("devices",String.class,boolean.class);lists.setAccessible(true);
            lists.invoke(service,pair.alice.jid,true);lists.invoke(service,pair.bob.jid,true);
        }
    }
    @Test void firstSendAfterServiceRestartUsesPinnedSessionWithoutWaitingForDiscovery() throws Exception {
        firstSendWithBundleNotification(null);
    }
    @Test void bundleNotificationsDoNotBlockTextOrMediaWithExistingSessions() throws Exception {
        firstSendWithBundleNotification(PqOmemoPep.BUNDLES);
    }
    @Test void unchangedDeviceListNotificationDoesNotBlockPinnedSessions() throws Exception {
        firstSendWithBundleNotification(PqOmemoPep.DEVICES);
    }
    private void firstSendWithBundleNotification(String node) throws Exception {
        PqOmemoNativeTest.Pair pair=new PqOmemoNativeTest.Pair();
        assertEquals("initial",pair.receive(pair.bob,pair.alice,pair.send(pair.alice,pair.bob,pair.bobBundle,"initial")).getBody());
        assertEquals("reply",pair.receive(pair.alice,pair.bob,pair.send(pair.bob,pair.alice,pair.aliceBundle,"reply")).getBody());
        primeDeviceLists(pair);
        java.util.concurrent.CountDownLatch release=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Thread> sending=new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.ExecutorService task=java.util.concurrent.Executors.newSingleThreadExecutor();
        try(MixTestConnection connection=new MixTestConnection();XmppPqOmemo service=new XmppPqOmemo(connection,pair.alice,peer->{})) {
            ready(service); // A fresh service: all in-memory lists and bundles are empty.
            connection.response=iq->{
                if(XmppXml.string(iq).contains("<items")) {
                    assertNotEquals(sending.get(),Thread.currentThread(),"first send performed blocking key discovery");
                    try {release.await(3,java.util.concurrent.TimeUnit.SECONDS);}catch(InterruptedException stopped){Thread.currentThread().interrupt();}
                    return "<pubsub xmlns='http://jabber.org/protocol/pubsub'><items node='"+PqOmemoPep.DEVICES+"'/></pubsub>";
                }
                return connection.standard(iq);
            };
            org.jivesoftware.smack.packet.Message plain=new org.jivesoftware.smack.packet.Message(org.jxmpp.jid.impl.JidCreate.entityBareFrom(pair.bob.jid),org.jivesoftware.smack.packet.Message.Type.chat);
            plain.setFrom(connection.getUser());plain.setStanzaId("first-after-restart");plain.setBody("first after restart");
            if(node!=null) {
                java.lang.reflect.Field field=XmppPqOmemo.class.getDeclaredField("listener");field.setAccessible(true);
                org.jivesoftware.smackx.pep.PepListener listener=(org.jivesoftware.smackx.pep.PepListener)field.get(service);
                for(String peer:new String[]{pair.alice.jid,pair.bob.jid}) {
                    java.util.List<? extends org.jivesoftware.smack.packet.NamedElement> items=java.util.Collections.emptyList();
                    if(PqOmemoPep.DEVICES.equals(node)) {
                        org.jivesoftware.smack.packet.StandardExtensionElement devices=org.jivesoftware.smack.packet.StandardExtensionElement.builder("devices",XmppPqOmemo.NS)
                            .addElement(org.jivesoftware.smack.packet.StandardExtensionElement.builder("device",XmppPqOmemo.NS).addAttribute("id",Integer.toString(peer.equals(pair.alice.jid)?pair.alice.id:pair.bob.id)).build()).build();
                        items=java.util.Collections.singletonList(new org.jivesoftware.smackx.pubsub.PayloadItem<>("current",devices));
                    }
                    org.jivesoftware.smackx.pubsub.EventElement event=new org.jivesoftware.smackx.pubsub.EventElement(org.jivesoftware.smackx.pubsub.EventElementType.items,
                        new org.jivesoftware.smackx.pubsub.ItemsExtension(org.jivesoftware.smackx.pubsub.ItemsExtension.ItemsElementType.items,node,items));
                    listener.eventReceived(org.jxmpp.jid.impl.JidCreate.entityBareFrom(peer),event,new org.jivesoftware.smack.packet.Message());
                }
            }
            long start=System.nanoTime();
            java.util.concurrent.Future<org.jivesoftware.smack.packet.Message> send=task.submit(()->{sending.set(Thread.currentThread());return service.encrypt(plain);});
            org.jivesoftware.smack.packet.Message wire=send.get(350,java.util.concurrent.TimeUnit.MILLISECONDS);
            System.out.printf("First send with persisted session and no memory cache: %.2f ms%n",(System.nanoTime()-start)/1e6);
            assertEquals("first after restart",pair.receive(pair.bob,pair.alice,wire).getBody());
            if(node!=null) {
                java.io.File image=java.io.File.createTempFile("ratchet-media", ".png");
                try {
                    java.nio.file.Files.write(image.toPath(),new byte[]{1,2,3});
                    FileShare sharing=FileShare.describe(FileLink.parse("aesgcm://files.example.org/photo#"+String.join("",java.util.Collections.nCopies(88,"a"))),image,"photo.png","image/png");
                    plain.setStanzaId("media-after-notification");plain.setBody(sharing.body(""));sharing.addTo(plain,plain.getBody());
                    org.jivesoftware.smack.packet.Message media=task.submit(()->service.encrypt(plain)).get(350,java.util.concurrent.TimeUnit.MILLISECONDS);
                    FileShare received=FileShare.from(pair.receive(pair.bob,pair.alice,media));
                    assertNotNull(received);assertTrue(received.link.encrypted());assertEquals("photo.png",received.name);
                } finally {image.delete();}
            }
        } finally {release.countDown();task.shutdownNow();}
    }
    @Test void closingDuringDiscoveryCannotRepopulateTheCache() throws Exception {
        java.util.concurrent.CountDownLatch entered=new java.util.concurrent.CountDownLatch(1),release=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService task=java.util.concurrent.Executors.newSingleThreadExecutor();
        try(MixTestConnection connection=new MixTestConnection();XmppPqOmemo service=new XmppPqOmemo(connection,new PqOmemoDevice("alice@example.org",new PqOmemoNativeTest.Database()),peer -> {})) {
            ready(service);
            connection.response=iq -> {
                if(XmppXml.string(iq).contains("<items")) {
                    entered.countDown();
                    try {if(!release.await(3,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("fixture timed out");}
                    catch(InterruptedException e){throw new AssertionError(e);}
                    return "<pubsub xmlns='http://jabber.org/protocol/pubsub'><items node='"+PqOmemoPep.BUNDLES+"'/></pubsub>";
                }
                return connection.standard(iq);
            };
            Method bundle=XmppPqOmemo.class.getDeclaredMethod("bundle",String.class,int.class,boolean.class,String.class);bundle.setAccessible(true);
            java.util.concurrent.Future<?> pending=task.submit(() -> bundle.invoke(service,"bob@example.org",17,true,null));
            assertTrue(entered.await(2,java.util.concurrent.TimeUnit.SECONDS));
            service.close();release.countDown();
            java.util.concurrent.ExecutionException error=assertThrows(java.util.concurrent.ExecutionException.class,()->pending.get(2,java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(error.getCause().getCause() instanceof IllegalStateException);
        } finally {release.countDown();task.shutdownNow();}
    }
    @Test void repeatedSendsDoNotRefetchAConfirmedAbsentBundle() throws Exception {
        try (MixTestConnection connection = new MixTestConnection()) {
            AtomicInteger requests = new AtomicInteger();
            connection.response = iq -> {
                String xml = XmppXml.string(iq);
                if (xml.contains("<items") && xml.contains(PqOmemoPep.BUNDLES)) {
                    requests.incrementAndGet();
                    try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return "<pubsub xmlns='http://jabber.org/protocol/pubsub'><items node='" + PqOmemoPep.BUNDLES + "'/></pubsub>";
                }
                return connection.standard(iq);
            };
            PqOmemoDevice device = new PqOmemoDevice("alice@example.org", new PqOmemoNativeTest.Database());
            try (XmppPqOmemo service = new XmppPqOmemo(connection, device, peer -> {})) {
                ready(service);
                Method bundle = XmppPqOmemo.class.getDeclaredMethod("bundle",String.class,int.class,boolean.class,String.class);
                bundle.setAccessible(true);
                long start = System.nanoTime();
                assertNull(bundle.invoke(service,"bob@example.org",17,false,"bob@example.org"));
                long cold = System.nanoTime() - start;
                start = System.nanoTime();
                for (int i = 0; i < 3; i++) assertNull(bundle.invoke(service,"bob@example.org",17,false,"bob@example.org"));
                long warm = System.nanoTime() - start;
                System.out.printf("Absent PQ bundle: cold %.1f ms, three warm checks %.1f ms, %d IQ requests%n",cold/1e6,warm/1e6,requests.get());
                assertEquals(1,requests.get(),"a stale device must not add a server round trip to every send");
                assertNull(bundle.invoke(service,"bob@example.org",17,true,"bob@example.org"));
                assertEquals(2,requests.get(),"explicit device refresh must bypass cached absence");
            }
        }
    }
}
