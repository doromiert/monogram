// SPDX-License-Identifier: GPL-3.0-or-later
package org.telegram.messenger.xmpp;

import com.negzero.monogram.xmpp.FileShare;
import java.io.File;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

/** Explicit sender intent; codecs and filenames never identify voice notes. */
public final class MonogramVoiceMessages {
    private MonogramVoiceMessages() {}
    public static FileShare description(TLRPC.Message message,FileShare sharing) throws Exception {
        if(!MessageObject.isVoiceMessage(message))return sharing;
        long duration=0;
        for(TLRPC.DocumentAttribute attribute:message.media.document.attributes)
            if(attribute instanceof TLRPC.TL_documentAttributeAudio && attribute.voice && !Double.isNaN(attribute.duration) && !Double.isInfinite(attribute.duration))duration=Math.round(Math.max(0,attribute.duration)*1000);
        return sharing.asVoice(duration);
    }
    public static void apply(TLRPC.Message message,FileShare sharing) { apply(message.media,sharing); }
    static void apply(TLRPC.MessageMedia media,FileShare sharing) {
        if(sharing==null || !sharing.voice || media==null || media.document==null)return;
        TLRPC.TL_documentAttributeAudio audio=null;
        for(TLRPC.DocumentAttribute attribute:media.document.attributes) {
            if(attribute instanceof TLRPC.TL_documentAttributeVideo)return;
            if(attribute instanceof TLRPC.TL_documentAttributeAudio)audio=(TLRPC.TL_documentAttributeAudio)attribute;
        }
        if(FileShare.audioMime(media.document.mime_type))media.document.mime_type=media.document.mime_type.split(";",2)[0].trim().toLowerCase(java.util.Locale.ROOT);
        if(audio==null){audio=new TLRPC.TL_documentAttributeAudio();media.document.attributes.add(audio);}
        audio.voice=true;audio.title=null;audio.performer=null;audio.flags&=~3;
        long millis=sharing.durationMillis();
        if(audio.duration<=0 && millis>0)audio.duration=(int)Math.min(Integer.MAX_VALUE,millis/1000+(millis%1000==0 ? 0 : 1));
    }
    /** Only call on verified bytes from the file worker, never while projecting history on the UI thread. */
    static void waveform(TLRPC.MessageMedia media,File file,FileShare sharing) {
        apply(media,sharing);
        if(sharing==null || !sharing.voice || media==null || media.document==null)return;
        for(TLRPC.DocumentAttribute attribute:media.document.attributes)
            if(attribute instanceof TLRPC.TL_documentAttributeAudio && attribute.voice && (attribute.waveform==null || attribute.waveform.length==0)) {
                try {
                    byte[] waveform=MediaController.getWaveform(file.getAbsolutePath());
                    if(waveform!=null && waveform.length>0){attribute.waveform=waveform;attribute.flags|=4;}
                } catch(Exception unsupported) { /* Formats unsupported by the native waveform reader retain the seek bar. */ }
            }
    }
}
