// SPDX-License-Identifier: GPL-3.0-or-later
package com.negzero.monogram.xmpp;

import java.util.List;
import java.util.regex.Pattern;
import org.jivesoftware.smack.packet.ExtensionElement;
import org.jivesoftware.smack.packet.Message;
import org.jivesoftware.smack.packet.StandardExtensionElement;
import org.jivesoftware.smackx.omemo.element.OmemoElement;

/** Optional, self-reported diagnostics from the outer stanza. Never a source of trust or routing. */
public final class SenderClient {
    public static final String NS = "urn:monogram:client:0";
    private static final Pattern VERSION = Pattern.compile("[0-9][A-Za-z0-9.+_-]{0,31}");
    private static final Pattern OS = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 ._+/(),'\\-]{0,79}");
    private static final Pattern NUMBER = Pattern.compile("[1-9][0-9]{0,9}");
    public final String platform,version,os;
    /** Zero means there was no established local device number for a plaintext send. */
    public final int device;

    private SenderClient(String platform,String version,String os,int device) {
        this.platform=platform;this.version=version;this.os=os;this.device=device;
    }
    public static SenderClient mobile(String version,String release,int device) {
        String os="Android "+release;
        if(!OS.matcher(os).matches() || release==null || release.isEmpty()) os="Android";
        return version!=null && VERSION.matcher(version).matches() && device>0
                ? new SenderClient("mobile",version,os,device) : null;
    }
    SenderClient withDevice(int id) {
        return id==device ? this : new SenderClient(platform,version,os,id);
    }
    void addTo(Message wire) {
        StandardExtensionElement.Builder builder=StandardExtensionElement.builder("client",NS)
                .addAttribute("platform",platform).addAttribute("version",version).addAttribute("os",os);
        if(device>0) builder.addAttribute("device",Integer.toString(device));
        wire.addExtension(builder.build());
    }
    private static SenderClient validated(String platform,String version,String os,String number) {
        if(!("mobile".equals(platform) || "desktop".equals(platform))
                || version==null || !VERSION.matcher(version).matches()
                || os==null || !OS.matcher(os).matches()) return null;
        int device=0;
        if(number!=null) {
            if(!NUMBER.matcher(number).matches()) return null;
            try { device=Integer.parseInt(number); } catch(NumberFormatException invalid) { return null; }
        }
        return new SenderClient(platform,version,os,device);
    }
    static SenderClient from(Message outer) {
        List<ExtensionElement> extensions=outer.getExtensions("client",NS);
        if(extensions.size()!=1 || !(extensions.get(0) instanceof StandardExtensionElement)) return null;
        StandardExtensionElement client=(StandardExtensionElement)extensions.get(0);
        if(!client.getElements().isEmpty() || (client.getText()!=null && !client.getText().isEmpty())) return null;
        SenderClient result=validated(client.getAttributeValue("platform"),client.getAttributeValue("version"),
                client.getAttributeValue("os"),client.getAttributeValue("device"));
        if(result==null) return null;
        for(ExtensionElement item:outer.getExtensions()) {
            if(!"encrypted".equals(item.getElementName())) continue;
            if(item instanceof OmemoElement) {
                OmemoElement legacy=(OmemoElement)item;
                if(legacy.getHeader()==null || result.device<=0 || result.device!=legacy.getHeader().getSid()) return null;
            } else if(XmppOmemo2.NS.equals(item.getNamespace()) || XmppPqOmemo.NS.equals(item.getNamespace())
                    || "eu.siacs.conversations.axolotl".equals(item.getNamespace())) {
                if(!(item instanceof StandardExtensionElement) || result.device<=0) return null;
                StandardExtensionElement header=((StandardExtensionElement)item).getFirstElement("header",item.getNamespace());
                if(header==null || !Integer.toString(result.device).equals(header.getAttributeValue("sid"))) return null;
            }
        }
        return result;
    }

    // The validation above excludes newlines. Keep this out of stanza identifiers and message bodies.
    public String stored() { return platform+"\n"+version+"\n"+os+"\n"+(device>0 ? Integer.toString(device) : ""); }
    public static SenderClient restore(String stored) {
        if(stored==null || stored.length()>140) return null;
        String[] parts=stored.split("\n",-1);
        return parts.length==4 ? validated(parts[0],parts[1],parts[2],parts[3].isEmpty()?null:parts[3]) : null;
    }
}
