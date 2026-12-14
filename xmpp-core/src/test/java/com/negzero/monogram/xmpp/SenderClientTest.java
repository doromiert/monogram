// SPDX-License-Identifier: GPL-3.0-or-later
package com.negzero.monogram.xmpp;

import java.util.Date;
import org.jivesoftware.smack.packet.Message;
import org.jivesoftware.smack.util.PacketParserUtils;
import org.jxmpp.jid.impl.JidCreate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SenderClientTest {
    private static final String DESKTOP="<client xmlns='urn:monogram:client:0' platform='desktop' version='0.3.0' os='ZenOS 26.11' device='1234'/>";
    private static final String ENCRYPTED="<encrypted xmlns='urn:xmpp:omemo:2'><header sid='1234'/><payload>AA==</payload></encrypted>";
    private Message outer(String extra, boolean group) throws Exception {
        return PacketParserUtils.parseStanza("<message xmlns='jabber:client' from='"+(group?"room@conference.example.org/Bob":"bob@example.org/desktop")
                +"' to='alice@example.org' type='"+(group?"groupchat":"chat")+"' id='wire-1'>"+extra+"</message>");
    }
    @Test void persistsAcrossFailedDecryptionAndThenRecovery() throws Exception {
        Message wire=outer(ENCRYPTED+DESKTOP,false);
        XmppMessage unavailable=XmppMessage.modern(wire,null,JidCreate.entityBareFrom("alice@example.org"),"mam-1",new Date(1000));
        assertFalse(unavailable.readable);
        assertEquals(1234,unavailable.senderClient.device);
        Message clear=outer("<body>hello</body>"+DESKTOP.replace("0.3.0","9.9.9"),false);
        XmppMessage readable=XmppMessage.modern(wire,clear,JidCreate.entityBareFrom("alice@example.org"),null,null).withSenderFingerprint("fixture");
        assertEquals("hello",readable.body);
        assertEquals("0.3.0",readable.senderClient.version);
        assertEquals("ZenOS 26.11",SenderClient.restore(readable.senderClient.stored()).os);
        assertEquals("desktop",readable.senderClient.platform);
        assertFalse(readable.ids.containsValue("1234"));
    }
    @Test void roomProjectionUsesTheOuterStanza() throws Exception {
        Message wire=outer(ENCRYPTED+DESKTOP,true);
        XmppRoomMessage pending=XmppRoomMessage.archived(wire,JidCreate.entityBareFrom("room@conference.example.org"),
                JidCreate.entityBareFrom("alice@example.org"),"Alice",null,true,false,"archived",new Date(1000));
        assertEquals(1234,pending.senderClient.device);
        XmppRoomMessage readable=XmppRoomMessage.protectedContent(wire,outer("<body>hello</body>",true),
                JidCreate.entityBareFrom("alice@example.org"),"Alice",XmppMessage.Encryption.PQ_OMEMO,"archived",new Date(1000));
        assertEquals(pending.senderClient.stored(),readable.withOccupantId("occupant").senderClient.stored());
    }
    @Test void roundTripMobilePlaintextAndOldClients() throws Exception {
        Message wire=outer("<body>hello</body>",false);
        assertNull(SenderClient.from(wire));
        SenderClient.mobile("0.2.271","16",2345).addTo(wire);
        Message restored=PacketParserUtils.parseStanza(wire.toXML().toString());
        assertEquals("hello",restored.getBody());
        SenderClient client=SenderClient.from(restored);
        assertEquals("mobile",client.platform);
        assertEquals(2345,client.device);
        assertEquals("Android 16",client.os);
        assertNull(SenderClient.restore("desktop\n0.3.0\nInjected\nline\n2345"));
    }
    @Test void invalidDiagnosticsNeverInvalidateTheMessage() throws Exception {
        for(String bad:new String[]{"",DESKTOP+DESKTOP,DESKTOP.replace("1234","2147483648"),DESKTOP.replace("1234","0"),
                DESKTOP.replace("desktop","unknown"),DESKTOP.replace("0.3.0","&lt;fake&gt;"),DESKTOP.replace("ZenOS 26.11","line&#10;break"),
                DESKTOP.replace("/>","><invalid/></client>")}) {
            Message wire=outer("<body>hello</body>"+bad,false);
            XmppMessage message=XmppMessage.from(wire,JidCreate.entityBareFrom("alice@example.org"),"hello",false,true,null,null);
            assertEquals("hello",message.body);
            assertNull(message.senderClient,bad);
        }
        assertNull(SenderClient.from(outer(ENCRYPTED+DESKTOP.replace("1234","1235"),false)));
    }
}
