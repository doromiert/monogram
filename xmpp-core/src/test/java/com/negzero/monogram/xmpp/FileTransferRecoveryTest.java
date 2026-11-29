package com.negzero.monogram.xmpp;

import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Bounded reconnection at the production HTTP boundary, with no external service. */
class FileTransferRecoveryTest extends FileTransferHeadersTest {
    static class Sequence extends Http {
        final List<Http> attempts;
        int opened;
        Sequence(Http... attempts) throws Exception { this.attempts=Arrays.asList(attempts); }
        @Override URL transport() throws Exception {
            return new URL(null,url.toExternalForm(),new URLStreamHandler() {
                @Override protected URLConnection openConnection(URL url) {
                    assertTrue(opened<attempts.size(),"Recovery must remain bounded");
                    return attempts.get(opened++);
                }
            });
        }
    }
    Http timeout() throws Exception { return new Http() {
        @Override public int getResponseCode() throws SocketTimeoutException { throw new SocketTimeoutException(); }
    }; }
    Http ready() throws Exception { Http http=new Http();http.response=new byte[]{1,2,3};http.length="3";return http; }
    @Test void twoHeaderFailuresReconnectThenKeepNormalBodyTimeout() throws Exception {
        Http a=timeout(),b=timeout(),c=ready();Sequence sequence=new Sequence(a,b,c);
        File target=new File(directory,"reconnected");int[] updates={0};
        assertTrue(FileTransfer.download(transport(FileLink.parse("https://uploads.example.org/file"),sequence),target,
                new FileTransfer.Job(),(bytes,total)->{if(bytes==0&&total==-1)updates[0]++;},null));
        assertEquals(3,sequence.opened);assertEquals(2,updates[0]);
        assertEquals(30000,c.getReadTimeout());assertArrayEquals(c.response,Files.readAllBytes(target.toPath()));
        assertTrue(a.disconnected&&b.disconnected&&c.disconnected);
    }
    @Test void headerDeadlineActuallyDisconnectsAndRecovers() throws Exception {
        CountDownLatch released=new CountDownLatch(1);
        Http stalled=new Http() {
            @Override public int getResponseCode() throws IOException {
                try { assertTrue(released.await(5,TimeUnit.SECONDS)); }
                catch(InterruptedException e){throw new InterruptedIOException();}
                throw new SocketException("Disconnected");
            }
            @Override public void disconnect(){super.disconnect();released.countDown();}
        };
        Sequence sequence=new Sequence(stalled,ready());
        assertTrue(FileTransfer.download(transport(FileLink.parse("https://uploads.example.org/file"),sequence),
                new File(directory,"deadline"),new FileTransfer.Job(),null,null));
        assertEquals(2,sequence.opened);
    }
    @Test void httpRefusalAndCancellationNeverReconnect() throws Exception {
        Http denied=new Http();denied.status=403;Sequence refusal=new Sequence(denied);
        assertEquals("DOWNLOAD_HTTP_403",assertThrows(FileTransfer.Failure.class,()->FileTransfer.download(
                transport(FileLink.parse("https://uploads.example.org/file"),refusal),new File(directory,"denied"),new FileTransfer.Job(),null,null)).reason);
        FileTransfer.Job job=new FileTransfer.Job();Http cancelled=new Http(){
            @Override public int getResponseCode() throws SocketException {job.cancel();throw new SocketException();}
        };Sequence cancellation=new Sequence(cancelled);
        assertThrows(InterruptedIOException.class,()->FileTransfer.download(transport(FileLink.parse("https://uploads.example.org/file"),cancellation),
                new File(directory,"cancelled"),job,null,null));
        assertEquals(1,refusal.opened);assertEquals(1,cancellation.opened);
    }
    @Test void exhaustedDownloadsAndTlsFailuresDoNotLoop() throws Exception {
        Sequence failures=new Sequence(timeout(),timeout(),timeout());
        assertThrows(SocketTimeoutException.class,()->FileTransfer.download(transport(FileLink.parse("https://uploads.example.org/file"),failures),
                new File(directory,"exhausted"),new FileTransfer.Job(),null,null));assertEquals(3,failures.opened);
        Http tls=new Http(){@Override public int getResponseCode() throws javax.net.ssl.SSLHandshakeException {throw new javax.net.ssl.SSLHandshakeException("invalid fixture certificate");}};
        Sequence insecure=new Sequence(tls);
        assertThrows(javax.net.ssl.SSLHandshakeException.class,()->FileTransfer.download(transport(FileLink.parse("https://uploads.example.org/file"),insecure),
                new File(directory,"tls"),new FileTransfer.Job(),null,null));assertEquals(1,insecure.opened);
    }
    @Test void redirectBudgetAndBodyFailuresCannotBecomeReconnectLoops() throws Exception {
        Http[] redirects=new Http[6];
        for(int i=0;i<redirects.length;i++) redirects[i]=new Http(){
            @Override public String getHeaderField(String name){return "Location".equals(name) ? "/next" : super.getHeaderField(name);}
            @Override public int getResponseCode(){return 302;}
        };
        Sequence sequence=new Sequence(redirects);
        assertEquals("DOWNLOAD_REDIRECT",assertThrows(FileTransfer.Failure.class,()->FileTransfer.download(
                transport(FileLink.parse("https://uploads.example.org/file"),sequence),new File(directory,"redirects"),new FileTransfer.Job(),null,null)).reason);
        assertEquals(6,sequence.opened);
        Http body=new Http(){@Override public InputStream getInputStream(){return new InputStream(){
            @Override public int read() throws IOException {throw new SocketTimeoutException();}
        };}};body.length="3";Sequence partial=new Sequence(body,body,body);
        assertThrows(SocketTimeoutException.class,()->FileTransfer.download(transport(FileLink.parse("https://uploads.example.org/file"),partial),
                new File(directory,"body"),new FileTransfer.Job(),null,null));assertEquals(3,partial.opened);
    }
    @Test void lostResponsesConfirmTheOriginalObjectAfterOneFreshRetry() throws Exception {
        Http head=ready();head.length="19";Http missing=new Http();missing.status=404;Http headTimeout=timeout();
        Http first=timeout(),second=timeout();int[] headCalls={0};
        Sequence sequence=new Sequence(first,second){
            @Override URL downloadTransport()throws Exception{return new URL(null,url.toExternalForm(),new URLStreamHandler(){
                @Override protected URLConnection openConnection(URL url)throws IOException {
                    if(url.getQuery().contains("slot=1"))return head;
                    if(headCalls[0]++==0)return headTimeout;
                    return missing;
                }
            });}
        };
        File source=new File(directory,"accepted-sticker.webp");Files.write(source.toPath(),new byte[]{1,2,3});Connection connection=new Connection(sequence);
        FileLink link=FileTransfer.upload(connection,source,"image/webp",true,new FileTransfer.Job(),null);
        assertEquals(2,connection.slotRequests);assertEquals(3,headCalls[0]);assertTrue(link.downloadUrl.getQuery().contains("slot=1"));
        assertEquals("HEAD",head.getRequestMethod());assertFalse(head.bodyOpened);
        assertArrayEquals(first.uploaded.toByteArray(),second.uploaded.toByteArray());
        assertArrayEquals(new byte[]{1,2,3},crypt(first.uploaded.toByteArray(),link,Cipher.DECRYPT_MODE));
    }
    @Test void confirmationAllowsColdHeadersAfterFastFirstProbe() throws Exception {
        Http first=timeout(),second=timeout();int[] probes={0};
        Sequence sequence=new Sequence(first,second){
            @Override URL downloadTransport()throws Exception{return new URL(null,url.toExternalForm(),new URLStreamHandler(){
                @Override protected URLConnection openConnection(URL url)throws IOException {
                    probes[0]++;
                    try {return new Http(){
                        {length="19";}
                        @Override public int getResponseCode()throws IOException {
                            long end=System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(1300);
                            while(System.nanoTime()<end) {if(disconnected)throw new SocketException("header probe deadline");try{Thread.sleep(10);}catch(InterruptedException e){throw new IOException(e);}}
                            return 200;
                        }
                    };}catch(Exception error){throw new IOException(error);}
                }
            });}
        };
        File source=new File(directory,"slow-confirmation.webp");Files.write(source.toPath(),new byte[]{1,2,3});Connection connection=new Connection(sequence);
        FileLink link=FileTransfer.upload(connection,source,"image/webp",true,new FileTransfer.Job(),null);
        assertNotNull(link);assertEquals(2,connection.slotRequests);assertEquals(2,probes[0]);
    }
    @Test void lostResponsesCanConfirmExactCiphertextWithoutHeadSupport() throws Exception {
        Http first=timeout(),second=timeout();int[] gets={0};
        Sequence sequence=new Sequence(first,second) {
            @Override URL downloadTransport()throws Exception{return new URL(null,url.toExternalForm(),new URLStreamHandler(){
                @Override protected URLConnection openConnection(URL url)throws IOException {
                    try{return new Http(){
                        @Override public int getResponseCode(){return "HEAD".equals(getRequestMethod()) ? 405 : 200;}
                        @Override public String getHeaderField(String name){return null;}
                        @Override public InputStream getInputStream(){gets[0]++;return new ByteArrayInputStream(first.uploaded.toByteArray());}
                    };}catch(Exception e){throw new IOException(e);}
                }
            });}
        };
        File source=new File(directory,"video.mp4");Files.write(source.toPath(),new byte[]{1,2,3});
        FileTransfer.Job job=new FileTransfer.Job();job.context(0,-42,XmppMessage.Encryption.LEGACY_OMEMO,false);
        FileLink link=FileTransfer.upload(new Connection(sequence),source,"video/mp4",true,job,null);
        assertEquals(1,gets[0]);assertTrue(link.encrypted());
        assertTrue(job.diagnostic(null).contains("GET status=200 bytes=19 matched=true"));
        assertTrue(job.diagnostic(null).contains("message=-42 mode=LEGACY_OMEMO"));
    }
    @Test void readbackRecoveryRejectsSameLengthWrongCiphertext() throws Exception {
        Http first=timeout(),second=timeout();
        Sequence sequence=new Sequence(first,second) {
            @Override URL downloadTransport()throws Exception{return new URL(null,url.toExternalForm(),new URLStreamHandler(){
                @Override protected URLConnection openConnection(URL url)throws IOException {
                    try{return new Http(){
                        @Override public int getResponseCode(){return "HEAD".equals(getRequestMethod()) ? 405 : 200;}
                        @Override public String getHeaderField(String name){return null;}
                        @Override public InputStream getInputStream(){byte[] bytes=first.uploaded.toByteArray();bytes[0]^=1;return new ByteArrayInputStream(bytes);}
                    };}catch(Exception e){throw new IOException(e);}
                }
            });}
        };
        File source=new File(directory,"video.mp4");Files.write(source.toPath(),new byte[]{1,2,3});FileTransfer.Job job=new FileTransfer.Job();
        assertThrows(SocketTimeoutException.class,()->FileTransfer.upload(new Connection(sequence),source,"video/mp4",true,job,null));
        assertTrue(job.diagnostic(null).contains("matched=false"));
    }
    @Test void pendingUploadStaysOpenPastOldDeadlinesWhileServerCommits() throws Exception {
        Http pending=new Http(){
            @Override public int getResponseCode()throws IOException {
                try{Thread.sleep(6200);}catch(InterruptedException e){throw new InterruptedIOException();}
                assertFalse(disconnected,"Do not abort a server still committing its upload");return 201;
            }
        };
        Sequence sequence=new Sequence(pending){
            @Override URL downloadTransport()throws Exception {
                Http unavailable=new Http();unavailable.status=410;return unavailable.transport();
            }
        };
        File source=new File(directory,"motion.jpg");Files.write(source.toPath(),new byte[12825015]);Connection connection=new Connection(sequence);
        FileLink link=FileTransfer.upload(connection,source,"image/jpeg",true,new FileTransfer.Job(),null);
        assertTrue(link.encrypted());assertEquals(1,connection.slotRequests);assertEquals(1,sequence.opened);
    }
    @Test void closingAFullyFlushedBodyCanFinishWithoutAbortingThePut() throws Exception {
        Http pending=new Http(){
            @Override public OutputStream getOutputStream(){return new FilterOutputStream(uploaded){
                @Override public void close()throws IOException {
                    try{Thread.sleep(6200);}catch(InterruptedException e){throw new InterruptedIOException();}
                    assertFalse(disconnected,"Stream close can still wait for server acceptance");
                }
            };}
        };pending.status=201;
        File source=new File(directory,"close.ogg");Files.write(source.toPath(),new byte[]{1,2,3});Connection connection=new Connection(new Sequence(pending));
        FileTransfer.upload(connection,source,"audio/ogg",true,new FileTransfer.Job(),null);
        assertEquals(1,connection.slotRequests);
    }
    @Test void missingAcknowledgementConfirmsStoredBytesWithoutAbortingOrReplayingPut() throws Exception {
        CountDownLatch released=new CountDownLatch(1);int[] probes={0};
        Http pending=new Http(){
            @Override public int getResponseCode()throws IOException {
                try{assertTrue(released.await(5,TimeUnit.SECONDS));}catch(InterruptedException e){throw new InterruptedIOException();}
                throw new SocketException();
            }
            @Override public void disconnect(){super.disconnect();released.countDown();}
        };
        Sequence sequence=new Sequence(pending){
            @Override URL downloadTransport()throws Exception{return new URL(null,url.toExternalForm(),new URLStreamHandler(){
                @Override protected URLConnection openConnection(URL url)throws IOException {
                    assertFalse(pending.disconnected,"Readback must run with the original PUT alive");probes[0]++;
                    try{return new Http(){
                        @Override public int getResponseCode(){return "HEAD".equals(getRequestMethod())?405:200;}
                        @Override public InputStream getInputStream(){return new ByteArrayInputStream(pending.uploaded.toByteArray());}
                    };}catch(Exception e){throw new IOException(e);}
                }
            });}
        };
        File source=new File(directory,"no-ack.ogg");Files.write(source.toPath(),new byte[]{1,2,3});Connection connection=new Connection(sequence);long start=System.nanoTime();
        FileTransfer.Job job=new FileTransfer.Job();FileLink link=FileTransfer.upload(connection,source,"audio/ogg",true,job,null);
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<2500);assertEquals(1,connection.slotRequests);
        assertEquals(2,probes[0]);assertTrue(job.diagnostic(null).contains("matched=true"));
        assertArrayEquals(new byte[]{1,2,3},crypt(pending.uploaded.toByteArray(),link,Cipher.DECRYPT_MODE));
    }
    @Test void delayedCommitDoesNotBackOffConfirmationWhileAcknowledgementIsMissing() throws Exception {
        long started=System.nanoTime();CountDownLatch released=new CountDownLatch(1);
        Http pending=new Http(){
            @Override public int getResponseCode()throws IOException {
                try {released.await(10,TimeUnit.SECONDS);}catch(InterruptedException stop){throw new InterruptedIOException();}
                throw new SocketException();
            }
            @Override public void disconnect(){super.disconnect();released.countDown();}
        };
        Sequence sequence=new Sequence(pending){
            @Override URL downloadTransport()throws Exception{return new URL(null,url.toExternalForm(),new URLStreamHandler(){
                @Override protected URLConnection openConnection(URL url)throws IOException {
                    assertFalse(pending.disconnected,"PUT must remain alive until the stored object is confirmed");
                    try{return new Http(){
                        @Override public int getResponseCode(){return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)>=3300?200:404;}
                        @Override public String getHeaderField(String key){return "Content-Length".equalsIgnoreCase(key)?Integer.toString(pending.uploaded.size()):null;}
                    };}catch(Exception error){throw new IOException(error);}
                }
            });}
        };
        File source=new File(directory,"delayed-commit.ogg");Files.write(source.toPath(),new byte[]{1,2,3});
        Connection connection=new Connection(sequence);FileTransfer.Job job=new FileTransfer.Job();
        FileLink result=FileTransfer.upload(connection,source,"audio/ogg",true,job,null);
        long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
        System.out.println("Stored upload completion with missing ACK: "+elapsed+"ms");
        assertTrue(elapsed<5000,"Confirmed upload waited through an unnecessary backoff: "+elapsed);
        assertEquals(1,connection.slotRequests);assertArrayEquals(new byte[]{1,2,3},crypt(pending.uploaded.toByteArray(),result,Cipher.DECRYPT_MODE));
    }
    @Test void cancellationClosesPendingPutAndReadbackWithoutPublishingOrRetrying() throws Exception {
        FileTransfer.Job job=new FileTransfer.Job();CountDownLatch released=new CountDownLatch(1);Http[] probe={null};
        Http pending=new Http(){
            @Override public int getResponseCode()throws IOException {
                try{assertTrue(released.await(5,TimeUnit.SECONDS));}catch(InterruptedException e){throw new InterruptedIOException();}throw new SocketException();
            }
            @Override public void disconnect(){super.disconnect();released.countDown();}
        };
        Sequence sequence=new Sequence(pending){
            @Override URL downloadTransport()throws Exception {
                probe[0]=new Http(){@Override public int getResponseCode(){job.cancel();return 200;}};probe[0].length="19";return probe[0].transport();
            }
        };
        File source=new File(directory,"cancel.ogg");Files.write(source.toPath(),new byte[]{1,2,3});Connection connection=new Connection(sequence);
        assertThrows(InterruptedIOException.class,()->FileTransfer.upload(connection,source,"audio/ogg",true,job,null));
        assertTrue(pending.disconnected);assertTrue(probe[0].disconnected);assertEquals(1,connection.slotRequests);
    }
    @Test void idleDownloadBodyDisconnectsAndRetriesWithoutUserAction() throws Exception {
        CountDownLatch released=new CountDownLatch(1);
        Http stalled=new Http(){
            @Override public InputStream getInputStream(){return new InputStream(){public int read()throws IOException{try{assertTrue(released.await(7,TimeUnit.SECONDS));}catch(InterruptedException e){throw new InterruptedIOException();}throw new SocketException("Disconnected");}};}
            @Override public void disconnect(){super.disconnect();released.countDown();}
        };stalled.length="3";
        Sequence attempts=new Sequence(stalled,ready());long started=System.nanoTime();File target=new File(directory,"body-recovery");
        assertTrue(FileTransfer.download(transport(FileLink.parse("https://uploads.example.org/file"),attempts),target,new FileTransfer.Job(),null,null));
        assertEquals(2,attempts.opened);assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)<6500);assertArrayEquals(new byte[]{1,2,3},Files.readAllBytes(target.toPath()));
    }
    @Test void idleUploadWriteUsesAFreshSlotAndIdenticalEncryptedBytes() throws Exception {
        CountDownLatch released=new CountDownLatch(1);File source=new File(directory,"sticker.webp");Files.write(source.toPath(),new byte[]{9,8,7});
        Http stalled=new Http(){
            @Override public OutputStream getOutputStream(){return new OutputStream(){public void write(int value)throws IOException{try{assertTrue(released.await(7,TimeUnit.SECONDS));}catch(InterruptedException e){throw new InterruptedIOException();}throw new SocketException("Disconnected");}};}
            @Override public void disconnect(){super.disconnect();released.countDown();}
        };Http fresh=new Http();fresh.status=201;Connection connection=new Connection(new Sequence(stalled,fresh));long started=System.nanoTime();
        FileLink link=FileTransfer.upload(connection,source,"image/webp",true,new FileTransfer.Job(),null);
        assertEquals(2,connection.slotRequests);assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)<6500);assertArrayEquals(new byte[]{9,8,7},crypt(fresh.uploaded.toByteArray(),link,Cipher.DECRYPT_MODE));
    }
    @Test void encryptedPutReplaysIdenticalBytesAfterSourceMutation() throws Exception {
        byte[] original={1,3,5,7,9};File source=new File(directory,"original");Files.write(source.toPath(),original);
        Http first=new Http(){@Override public int getResponseCode() throws IOException {
            Files.write(source.toPath(),new byte[]{2,4,6,8,0});throw new SocketTimeoutException();
        }};
        Http second=new Http();second.status=201;Sequence sequence=new Sequence(first,second);
        FileLink link=FileTransfer.upload(new Connection(sequence),source,"original.bin","application/octet-stream",true,new FileTransfer.Job(),null);
        assertEquals(2,sequence.opened);assertArrayEquals(first.uploaded.toByteArray(),second.uploaded.toByteArray());
        assertArrayEquals(original,crypt(second.uploaded.toByteArray(),link,Cipher.DECRYPT_MODE));
        assertEquals(first.getRequestProperties(),second.getRequestProperties());
        assertEquals(0,Arrays.stream(directory.listFiles()).filter(f->f.getName().startsWith("monogram-wire-")).count());
    }
    @Test void voiceSocketFailureRetainsPhaseAttemptsAndSafeStack() throws Exception {
        String secret="https://private.invalid/voice.ogg?token=DO_NOT_LOG";
        File source=new File(directory,"voice.ogg");Files.write(source.toPath(),new byte[]{'O','g','g','S',1,2,3});
        Http first=new Http(){@Override public OutputStream getOutputStream() throws IOException {throw new SocketException(secret);}};
        Http second=new Http(){@Override public OutputStream getOutputStream() throws IOException {throw new SocketException(secret);}};
        FileTransfer.Job job=new FileTransfer.Job();Connection connection=new Connection(new Sequence(first,second));
        SocketException error=assertThrows(SocketException.class,()->FileTransfer.upload(connection,source,"audio/ogg",true,job,null));
        String diagnostic=job.diagnostic(error);
        assertTrue(diagnostic.contains("phase=upload-connect attempt=2"),diagnostic);
        assertTrue(diagnostic.contains("java.net.SocketException"),diagnostic);
        assertTrue(diagnostic.contains("at com.negzero.monogram.xmpp.FileTransfer"),diagnostic);
        assertTrue(diagnostic.contains("Previous recovery: phase=upload-connect"),diagnostic);
        assertFalse(diagnostic.contains("DO_NOT_LOG"));assertFalse(diagnostic.contains("private.invalid"));
        assertEquals(2,connection.slotRequests);
    }
    @Test void diagnosticBoundsAndRedactsCauseChains() {
        IOException first=new IOException("secret account@private.invalid"),second=new IOException("secret signed URL");
        first.initCause(second);second.initCause(first);
        StackTraceElement[] frames=new StackTraceElement[1000];Arrays.fill(frames,new StackTraceElement("fixture.Transfer","upload","Transfer.java",7));
        first.setStackTrace(frames);second.setStackTrace(frames);
        String diagnostic=new FileTransfer.Job().diagnostic(first);
        assertTrue(diagnostic.length()<4096);assertFalse(diagnostic.contains("secret"));
        assertEquals(24,diagnostic.split("at fixture.Transfer",-1).length-1);
    }
    @Test void occupiedSingleUseSlotGetsFreshSlotWithoutReencrypting() throws Exception {
        File source=new File(directory,"issue.mp4");String fixture=System.getenv("MONOGRAM_UPLOAD_FIXTURE");byte[] original=fixture==null?new byte[8522645]:Files.readAllBytes(java.nio.file.Paths.get(fixture));if(fixture==null)new Random(19).nextBytes(original);Files.write(source.toPath(),original);
        Http occupied=new Http();occupied.status=409;Http fresh=new Http();fresh.status=201;Connection connection=new Connection(new Sequence(occupied,fresh));
        FileLink link=FileTransfer.upload(connection,source,"issue.mp4","video/mp4",true,new FileTransfer.Job(),null);
        assertEquals(2,connection.slotRequests);assertTrue(link.downloadUrl.getQuery().contains("slot=2"));
        assertArrayEquals(occupied.uploaded.toByteArray(),fresh.uploaded.toByteArray());assertArrayEquals(original,crypt(fresh.uploaded.toByteArray(),link,Cipher.DECRYPT_MODE));
    }
    @Test void freshRetryAllowsASlowAcknowledgementWithoutAnotherReplay() throws Exception {
        File source=new File(directory,"accepted.mp4");Files.write(source.toPath(),new byte[]{1,2,3});Http accepted=new Http(){
            @Override public int getResponseCode() throws IOException {try{Thread.sleep(3300);}catch(InterruptedException e){throw new InterruptedIOException();}assertFalse(disconnected,"Accepted upload was cut off before acknowledgement");return 201;}
        };Connection connection=new Connection(new Sequence(timeout(),accepted));FileTransfer.upload(connection,source,"video/mp4",true,new FileTransfer.Job(),null);assertEquals(2,connection.slotRequests);
    }
    @Test void putRefusalCancellationAndRepeatedBlackholesStayBounded() throws Exception {
        File source=new File(directory,"put");Files.write(source.toPath(),new byte[]{1,2,3});
        Http denied=new Http();denied.status=403;Sequence refusal=new Sequence(denied);
        assertEquals("UPLOAD_HTTP_403",assertThrows(FileTransfer.Failure.class,()->FileTransfer.upload(new Connection(refusal),source,"image/jpeg",true,new FileTransfer.Job(),null)).reason);
        Http invalidTls=new Http(){@Override public int getResponseCode()throws IOException{throw new javax.net.ssl.SSLHandshakeException("invalid fixture certificate");}};
        Connection tls=new Connection(new Sequence(invalidTls));
        assertThrows(javax.net.ssl.SSLHandshakeException.class,()->FileTransfer.upload(tls,source,"image/jpeg",true,new FileTransfer.Job(),null));assertEquals(1,tls.slotRequests);
        Sequence failures=new Sequence(timeout(),timeout());
        assertThrows(SocketTimeoutException.class,()->FileTransfer.upload(new Connection(failures),source,"image/jpeg",true,new FileTransfer.Job(),null));
        FileTransfer.Job job=new FileTransfer.Job();Http cancelled=new Http(){@Override public int getResponseCode() throws SocketException {job.cancel();throw new SocketException();}};
        Sequence cancellation=new Sequence(cancelled);
        assertThrows(InterruptedIOException.class,()->FileTransfer.upload(new Connection(cancellation),source,"image/jpeg",true,job,null));
        assertEquals(1,refusal.opened);assertEquals(2,failures.opened);assertEquals(1,cancellation.opened);
    }
    @Test void uploadBodyTimeDoesNotStartAcknowledgementDeadline() throws Exception {
        File source=new File(directory,"slow");Files.write(source.toPath(),new byte[]{1,2,3});
        Http slow=new Http(){
            @Override public OutputStream getOutputStream(){return new ByteArrayOutputStream(){
                @Override public synchronized void write(byte[] bytes,int offset,int length){
                    try {Thread.sleep(3200);}catch(InterruptedException e){throw new AssertionError(e);}
                    assertFalse(disconnected,"A healthy body write must not be cut off by the header deadline");super.write(bytes,offset,length);
                }
            };}
        };slow.status=201;
        FileTransfer.upload(new Connection(new Sequence(slow)),source,"image/jpeg",false,new FileTransfer.Job(),null);
    }
    @Test void existingUploadsRequireCorrectHeadLengthAndNeverDownloadBytesForTheProbe() throws Exception {
        Http found=new Http();found.length="19";
        FileLink secret=transport(FileLink.parse("aesgcm://uploads.example.org/file#"+"a".repeat(88)),found);
        assertTrue(FileTransfer.available(secret,3,new FileTransfer.Job()));assertFalse(found.bodyOpened);
        assertEquals("HEAD",found.getRequestMethod());assertEquals(0,found.uploaded.size());
        Http missing=new Http();missing.status=404;
        assertFalse(FileTransfer.available(transport(FileLink.parse("https://uploads.example.org/file"),missing),3,new FileTransfer.Job()));
        Http wrong=new Http();wrong.length="3";
        assertFalse(FileTransfer.available(transport(FileLink.parse("aesgcm://uploads.example.org/file#"+"a".repeat(88)),wrong),3,new FileTransfer.Job()));
        FileTransfer.Job cancelled=new FileTransfer.Job();cancelled.cancel();
        assertThrows(InterruptedIOException.class,()->FileTransfer.available(secret,3,cancelled));
    }
}
