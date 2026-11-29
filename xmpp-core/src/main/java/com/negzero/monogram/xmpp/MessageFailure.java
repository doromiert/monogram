// SPDX-License-Identifier: GPL-3.0-or-later
package com.negzero.monogram.xmpp;

/** Durable diagnostic labels, never raw server text, URLs, stanza XML or key material. */
public final class MessageFailure {
    private MessageFailure() {}
    public static String describe(String stage,Throwable error) {
        StringBuilder out=new StringBuilder("Stage: ").append(stage.matches("[a-z-]{1,50}") ? stage : "unknown");
        java.util.Set<Throwable> seen=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for(int depth=0;error!=null && depth<8 && seen.add(error);depth++,error=error.getCause()) {
            out.append("\nCause: ").append(error.getClass().getSimpleName());
            if(error instanceof FileTransfer.Failure) {
                String code=((FileTransfer.Failure)error).reason;
                if(code.matches("[A-Z][A-Z0-9_]{0,80}"))out.append("\nTransfer code: ").append(code);
            } else if(error instanceof org.jivesoftware.smack.XMPPException.XMPPErrorException) {
                org.jivesoftware.smack.packet.StanzaError stanza=((org.jivesoftware.smack.XMPPException.XMPPErrorException)error).getStanzaError();
                out.append("\nXMPP condition: ").append(stanza.getCondition()).append("\nXMPP type: ").append(stanza.getType());
            } else if(error instanceof OmemoSendException) {
                out.append("\nEncryption reason: ").append(((OmemoSendException)error).reason.name());
            } else if(error instanceof Omemo2Native.Failure) {
                out.append("\nRatchet code: ").append(((Omemo2Native.Failure)error).code);
            } else if(error instanceof java.security.GeneralSecurityException) {
                String reason=XmppRequestException.describe(error);
                if(!reason.equals(error.getClass().getSimpleName()))out.append("\nEncryption reason: ").append(reason);
            }
        }
        return out.toString();
    }
    public static String local(String stage,int code,String reason) {
        String token=reason==null ? "UNKNOWN" : reason.split("[|: ]",2)[0];
        if(!token.matches("MONOGRAM_[A-Z0-9_]{1,100}"))token="UNKNOWN";
        return "Stage: "+stage+"\nLocal error code: "+code+"\nReason: "+token;
    }
}
