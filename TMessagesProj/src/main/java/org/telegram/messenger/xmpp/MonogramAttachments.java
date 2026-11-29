// SPDX-License-Identifier: GPL-3.0-or-later
package org.telegram.messenger.xmpp;

import android.content.Context;
import android.graphics.BitmapFactory;
import com.negzero.monogram.xmpp.FileLink;
import java.io.File;
import java.security.MessageDigest;
import java.util.HashMap;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

public final class MonogramAttachments {
    public static final long PHOTO_VOLUME = Long.MIN_VALUE + 100;
    public static final String PARAM = "monogramAttachment";
    private MonogramAttachments() {}
    /** Only downloaded media, never arbitrary private app files, may be explicitly exported. */
    public static boolean isCachedFile(Context context,File file) {
        if(context==null || file==null || !file.isFile()) return false;
        try {
            File root=new File(context.getFilesDir(),"monogram-attachments").getCanonicalFile();
            File resolved=file.getCanonicalFile(),parent=resolved.getParentFile();
            boolean original=resolved.getName().matches("[a-f0-9]{64}");
            boolean motion=resolved.getName().matches("[a-f0-9]{64}\\.motion\\.mp4")
                    && new File(parent,resolved.getName().substring(0,64)).isFile();
            return (original || motion) && parent!=null && root.equals(parent.getParentFile());
        } catch(java.io.IOException unavailable) { return false; }
    }
    /** Cache filenames are URL hashes; gallery MIME/extension must come from the media bytes. */
    public static String mediaExtension(File file) throws java.io.IOException {
        byte[] h=new byte[32];int n;
        try(java.io.InputStream input=new java.io.FileInputStream(file)) { n=input.read(h); }
        if(n>=8 && (h[0]&255)==137 && h[1]=='P' && h[2]=='N' && h[3]=='G') return "png";
        if(n>=3 && (h[0]&255)==255 && (h[1]&255)==216 && (h[2]&255)==255) return "jpg";
        if(n>=6 && h[0]=='G' && h[1]=='I' && h[2]=='F' && h[3]=='8') return "gif";
        if(n>=12 && h[0]=='R' && h[1]=='I' && h[2]=='F' && h[3]=='F' && h[8]=='W' && h[9]=='E' && h[10]=='B' && h[11]=='P') return "webp";
        if(n>=4 && (h[0]&255)==26 && h[1]==69 && (h[2]&255)==223 && (h[3]&255)==163) return "webm";
        if(n>=12 && h[4]=='f' && h[5]=='t' && h[6]=='y' && h[7]=='p') {
            String brand=new String(h,8,4,java.nio.charset.StandardCharsets.US_ASCII);
            if(brand.equals("avif") || brand.equals("avis")) return "avif";
            if(brand.matches("he(ic|ix|vc|vx)|m(if|sf)1")) return "heic";
            if(brand.equals("qt  ")) return "mov";
            if(brand.startsWith("3g")) return "3gp";
            return "mp4";
        }
        throw new java.io.IOException("Unrecognized gallery media");
    }
    public static void copyTo(Context context, File source, android.net.Uri destination, com.negzero.monogram.xmpp.FileTransfer.Job job) throws java.io.IOException {
        job.check();
        if (!isCachedFile(context, source)) throw new java.io.IOException("Download the file again before saving.");
        try (java.io.InputStream input = new java.io.FileInputStream(source);
             java.io.OutputStream output = context.getContentResolver().openOutputStream(destination, "wt")) {
            if (output == null) throw new java.io.IOException("Choose another save location.");
            byte[] buffer = new byte[65536]; int count;
            while ((count = input.read(buffer)) != -1) { job.check(); output.write(buffer, 0, count); }
        }
        job.check();
    }
    public static boolean isMedia(TLRPC.MessageMedia media) {
        if (media == null) return false;
        if (media.photo != null) return true;
        if (media.document == null) return false;
        String mime = media.document.mime_type == null ? "" : media.document.mime_type;
        return mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/")
                || "application/x-tgsticker".equals(mime) || MessageObject.isStickerDocument(media.document);
    }
    public static boolean has(TLRPC.Message message) {
        return message != null && message.params != null && message.params.containsKey(PARAM);
    }
    /** Android may otherwise linkify the host/fragment of an aesgcm URI as a browser URL. */
    public static void suppressEncryptedLinks(CharSequence text) {
        if (!(text instanceof android.text.Spannable)) return;
        android.text.Spannable spans = (android.text.Spannable) text;
        java.util.regex.Matcher links = java.util.regex.Pattern.compile("(?i)aesgcm://\\S+").matcher(text);
        while (links.find()) {
            for (android.text.style.URLSpan link : spans.getSpans(links.start(), links.end(), android.text.style.URLSpan.class)) spans.removeSpan(link);
        }
    }
    static File cache(Context context, String database, String url) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes("UTF-8"));
        StringBuilder name = new StringBuilder();
        for (byte b : hash) name.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return new File(context.getFilesDir(), "monogram-attachments/" + database + "/" + name);
    }
    static void apply(TLRPC.Message message, FileLink link, File file, TLRPC.MessageMedia saved, String caption, String name) {
        if (message.params == null) message.params = new HashMap<>();
        message.params.put(PARAM, link.wireUrl); message.message = caption == null ? "" : caption; message.entities.clear();
        message.flags &= ~TLRPC.MESSAGE_FLAG_HAS_ENTITIES;
        message.attachPath = file.getAbsolutePath();
        message.media = saved != null && !(saved.photo != null && isGif(file)) ? saved : media(message.id, message.date, file, name);
        if (message.media.document != null && file.isFile()) {
            if (message.media.live_photo) {
                message.media.document.localPath = MonogramMotionPhotos.videoFile(file).getAbsolutePath();
                message.attachPath = message.media.document.localPath;
                message.params.put(MonogramMotionPhotos.SOURCE, file.getAbsolutePath());
                message.params.remove(MonogramMotionPhotos.REBUILD);
            } else {
                message.media.document.localPath = file.getAbsolutePath();
                message.media.document.size = file.length();
            }
            markRoundVideo(message.media.document,name);
            markAnimatedMp4(message.media.document,name);
        }
        message.flags |= TLRPC.MESSAGE_FLAG_HAS_MEDIA;
    }
    static TLRPC.MessageMedia media(int id, int date, File file, String name) {
        BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
        if (file.isFile()) BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        boolean gif = isGif(file);
        if (!gif && bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth <= 12000 && bounds.outHeight <= 12000
                && (long) bounds.outWidth * bounds.outHeight <= 50000000) {
            return photo(id, date, bounds.outWidth, bounds.outHeight, file.length());
        }
        TLRPC.TL_messageMediaDocument media = new TLRPC.TL_messageMediaDocument(); media.flags = 1;
        TLRPC.TL_document document = new TLRPC.TL_document(); document.id = id; document.date = date;
        document.dc_id = Integer.MIN_VALUE; document.file_reference = new byte[0];
        document.mime_type = gif ? "image/gif" : file.isFile() ? java.net.URLConnection.guessContentTypeFromName(name) : null;
        if (document.mime_type == null) document.mime_type = "application/octet-stream";
        document.size = file.isFile() ? file.length() : 0;
        TLRPC.TL_documentAttributeFilename filename = new TLRPC.TL_documentAttributeFilename(); filename.file_name = name;
        document.attributes.add(filename);
        if (gif) {
            TLRPC.TL_documentAttributeImageSize dimensions = new TLRPC.TL_documentAttributeImageSize();
            dimensions.w = Math.max(1, bounds.outWidth); dimensions.h = Math.max(1, bounds.outHeight);
            document.attributes.add(dimensions); document.attributes.add(new TLRPC.TL_documentAttributeAnimated());
        }
        media.document = document;
        return media;
    }
    static boolean needsMediaInfo(TLRPC.Message message) {
        return message.media!=null && needsMediaInfo(message.media.document);
    }
    static boolean needsMediaRefresh(TLRPC.Message message) {
        if (needsMediaInfo(message)) return true;
        if (message.media != null && message.media.live_photo && message.media.document != null)
            return message.media.document.localPath == null || !new File(message.media.document.localPath).isFile();
        if (message.media != null && message.media.photo != null && !message.media.live_photo) return true;
        TLRPC.Document document = message.media == null ? null : message.media.document;
        return document != null && (MessageObject.isVideoDocument(document) || MessageObject.isRoundVideoDocument(document) || isAnimatedMp4(document))
                && !hasThumbnail(document);
    }
    private static boolean hasThumbnail(TLRPC.Document document) {
        for (TLRPC.PhotoSize thumb : document.thumbs) {
            if (thumb instanceof TLRPC.TL_photoStrippedSize || thumb instanceof TLRPC.TL_photoCachedSize) {
                if (thumb.bytes != null && thumb.bytes.length > 0) return true;
                continue;
            }
            String name = org.telegram.messenger.FileLoader.getAttachFileName(thumb);
            if (name.isEmpty()) continue;
            for (int type : new int[]{org.telegram.messenger.FileLoader.MEDIA_DIR_CACHE, org.telegram.messenger.FileLoader.MEDIA_DIR_IMAGE}) {
                File directory = org.telegram.messenger.FileLoader.getDirectory(type);
                if (directory == null) continue;
                File file = new File(directory, name);
                if (file.isFile() && file.length() > 0) return true;
            }
        }
        return false;
    }
    static boolean needsMediaInfo(TLRPC.Document document) {
        if(document==null) return false;
        boolean animated=false;
        for(TLRPC.DocumentAttribute attribute:document.attributes) {
            if(attribute instanceof TLRPC.TL_documentAttributeAudio && (attribute.voice || attribute.duration>0)) return false;
            if(attribute instanceof TLRPC.TL_documentAttributeVideo && attribute.w>0 && attribute.h>0) return false;
            if(attribute instanceof TLRPC.TL_documentAttributeAnimated) animated=true;
        }
        if(animated && !"video/mp4".equals(document.mime_type)) return false;
        return probeMediaType(document.mime_type);
    }
    private static boolean probeMediaType(String mime) {
        return mime==null || mime.isEmpty() || mime.startsWith("audio/") || mime.startsWith("video/")
                || mime.equals("application/octet-stream") || mime.equals("binary/octet-stream") || mime.equals("application/ogg");
    }
    /** Only call on a file-I/O executor after the file's transport/integrity checks have completed. */
    static TLRPC.MessageMedia decodedMedia(int id,int date,File file,String name,String contentType) {
        TLRPC.MessageMedia media=media(id,date,file,name);
        if (media.photo != null && file.isFile()) {
            MonogramMotionPhotos.Clip clip = MonogramMotionPhotos.inspect(file);
            if (clip != null) try {
                File video = MonogramMotionPhotos.extract(file, clip);
                TLRPC.TL_document document = new TLRPC.TL_document(); document.id=id;document.date=date;
                document.dc_id=Integer.MIN_VALUE;document.file_reference=new byte[0];document.mime_type="video/mp4";
                document.size=clip.length;document.localPath=video.getAbsolutePath();
                TLRPC.TL_documentAttributeVideo attribute=new TLRPC.TL_documentAttributeVideo();
                org.telegram.messenger.SendMessagesHelper.fillVideoAttribute(video.getAbsolutePath(),attribute,null);
                if(attribute.w<=0 || attribute.h<=0) { attribute.w=media.photo.sizes.get(0).w;attribute.h=media.photo.sizes.get(0).h; }
                document.attributes.add(attribute);
                TLRPC.TL_documentAttributeFilename filename=new TLRPC.TL_documentAttributeFilename();filename.file_name="motion.mp4";document.attributes.add(filename);
                media.live_photo=true;media.document=document;media.flags|=16;
            } catch(java.io.IOException unavailable) { /* The original still remains usable; retry extraction on the next open. */ }
        }
        if(media.document==null || media.live_photo || "image/gif".equals(media.document.mime_type) || !file.isFile()) return media;
        TLRPC.Document document=media.document;
        document.mime_type=mimeType(name,contentType);
        markAnimatedMp4(document,name);
        if(!probeMediaType(document.mime_type)) return media;
        android.media.MediaMetadataRetriever metadata=null;
        boolean video=document.mime_type.startsWith("video/");
        try {
            metadata=new android.media.MediaMetadataRetriever(); metadata.setDataSource(file.getAbsolutePath());
            String actual=metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
            if(actual!=null && (actual.startsWith("audio/") || actual.startsWith("video/") || actual.equals("application/ogg"))) document.mime_type=actual;
            video="yes".equals(metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO));
            boolean audio="yes".equals(metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
            if(!video && (audio || document.mime_type.startsWith("audio/"))) {
                TLRPC.TL_documentAttributeAudio attribute=new TLRPC.TL_documentAttributeAudio();
                String duration=metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
                if(duration!=null) attribute.duration=(int)Math.min(Integer.MAX_VALUE,Math.max(0,Math.ceil(Long.parseLong(duration)/1000.0)));
                attribute.title=metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE);
                attribute.performer=metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST);
                if(attribute.title!=null && !attribute.title.isEmpty()) { attribute.title=attribute.title.substring(0,Math.min(512,attribute.title.length())); attribute.flags|=1; }
                if(attribute.performer!=null && !attribute.performer.isEmpty()) { attribute.performer=attribute.performer.substring(0,Math.min(512,attribute.performer.length())); attribute.flags|=2; }
                document.attributes.add(attribute);
            }
        } catch(Exception unsupported) { /* Leave unsupported/corrupt formats available as ordinary documents. */ }
        finally { if(metadata!=null) try { metadata.release(); } catch(Exception ignored) { } }
        if(video) {
            TLRPC.TL_documentAttributeVideo attribute=new TLRPC.TL_documentAttributeVideo();
            org.telegram.messenger.SendMessagesHelper.fillVideoAttribute(file.getAbsolutePath(),attribute,null);
            if(attribute.w>0 && attribute.h>0 && attribute.duration>=0) document.attributes.add(attribute);
            markRoundVideo(document,name);
            android.graphics.Bitmap frame = org.telegram.messenger.SendMessagesHelper.createVideoThumbnail(
                    file.getAbsolutePath(), android.provider.MediaStore.Video.Thumbnails.MINI_KIND);
            if (frame != null) {
                try {
                    TLRPC.PhotoSize thumb = org.telegram.messenger.ImageLoader.scaleAndSaveImage(null, frame, 320, 320, 80, false, true);
                    if (thumb != null) { document.thumbs.add(thumb); document.flags |= 1; }
                } finally { frame.recycle(); }
            }
        }
        return media;
    }
    static void preserveMediaAttributes(TLRPC.MessageMedia previous,TLRPC.MessageMedia decoded) {
        if (previous != null && decoded != null) MonogramStickers.preserveAttributes(previous.document, decoded.document);
        if(previous==null || previous.document==null || decoded.document==null) return;
        for(TLRPC.DocumentAttribute old:previous.document.attributes) {
            if(!(old instanceof TLRPC.TL_documentAttributeAudio) && !(old instanceof TLRPC.TL_documentAttributeVideo)
                    && !(old instanceof TLRPC.TL_documentAttributeAnimated)) continue;
            TLRPC.DocumentAttribute found=null;
            for(TLRPC.DocumentAttribute current:decoded.document.attributes) {
                if(old instanceof TLRPC.TL_documentAttributeAudio && current instanceof TLRPC.TL_documentAttributeAudio
                        || old instanceof TLRPC.TL_documentAttributeVideo && current instanceof TLRPC.TL_documentAttributeVideo
                        || old instanceof TLRPC.TL_documentAttributeAnimated && current instanceof TLRPC.TL_documentAttributeAnimated) { found=current; break; }
            }
            if(found==null) {
                // Remote placeholders have no verified duration/dimensions to preserve.
                if(old instanceof TLRPC.TL_documentAttributeAudio && !old.voice && old.duration<=0) continue;
                if(old instanceof TLRPC.TL_documentAttributeVideo && !old.round_message && (old.w<=0 || old.h<=0)) continue;
                decoded.document.attributes.add(old);
            } else if(old instanceof TLRPC.TL_documentAttributeAudio) {
                found.voice=old.voice;
                if(old.waveform!=null) { found.waveform=old.waveform.clone(); found.flags|=4; }
            } else if(old instanceof TLRPC.TL_documentAttributeVideo) found.round_message |= old.round_message;
        }
    }
    private static void markRoundVideo(TLRPC.Document document,String name) {
        if(name==null || !name.toLowerCase(java.util.Locale.ROOT).startsWith("round_video_")
                || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".mp4") || document.mime_type==null
                || !document.mime_type.startsWith("video/")) return;
        for(TLRPC.DocumentAttribute attribute:document.attributes)
            if(attribute instanceof TLRPC.TL_documentAttributeVideo && attribute.w>0 && attribute.w==attribute.h
                    && attribute.duration>0) attribute.round_message=true;
    }
    private static boolean isAnimatedMp4(String name,String mime) {
        return "animation.gif".equals(name) && "video/mp4".equals(mime);
    }
    private static boolean isAnimatedMp4(TLRPC.Document document) {
        if(document==null || !"video/mp4".equals(document.mime_type)) return false;
        for(TLRPC.DocumentAttribute attribute:document.attributes)
            if(attribute instanceof TLRPC.TL_documentAttributeAnimated) return true;
        return false;
    }
    private static void markAnimatedMp4(TLRPC.Document document,String name) {
        if(!isAnimatedMp4(name,document.mime_type) || isAnimatedMp4(document)) return;
        document.attributes.add(new TLRPC.TL_documentAttributeAnimated());
    }
    public static boolean isGif(File file) {
        if (!file.isFile()) return false;
        try (java.io.InputStream input = new java.io.FileInputStream(file)) {
            byte[] header = new byte[6];
            return input.read(header) == 6 && header[0] == 'G' && header[1] == 'I' && header[2] == 'F'
                    && header[3] == '8' && (header[4] == '7' || header[4] == '9') && header[5] == 'a';
        } catch (java.io.IOException unavailable) { return false; }
    }
    private static TLRPC.MessageMedia photo(int id, int date, int width, int height, long length) {
        TLRPC.TL_messageMediaPhoto media = new TLRPC.TL_messageMediaPhoto(); media.flags = 1;
        TLRPC.TL_photo photo = new TLRPC.TL_photo(); photo.id = id; photo.date = date; photo.file_reference = new byte[0];
        TLRPC.TL_photoSize_layer127 size = new TLRPC.TL_photoSize_layer127();
        size.type = "x"; size.w = width; size.h = height; size.size = (int) Math.min(Integer.MAX_VALUE, Math.max(0, length));
        size.location = new TLRPC.TL_fileLocationToBeDeprecated();
        size.location.volume_id = PHOTO_VOLUME; size.location.local_id = id; size.location.dc_id = Integer.MIN_VALUE;
        size.location.file_reference = new byte[0]; photo.sizes.add(size); media.photo = photo;
        return media;
    }
    private static String mimeType(String name,String contentType) {
        String mime = contentType == null ? "application/octet-stream" : contentType.split(";", 2)[0].trim().toLowerCase(java.util.Locale.ROOT);
        if (mime.equals("application/octet-stream") || mime.equals("binary/octet-stream")) {
            int dot = name.lastIndexOf('.');
            String inferred = dot < 0 ? null : android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT));
            if (inferred != null) mime = inferred;
        }
        return mime;
    }
    /** Native remote placeholders and DownloadController metadata; image pixels require verified local bytes. */
    public static TLRPC.MessageMedia remoteMedia(int id, String name, String contentType, long size) {
        String mime = mimeType(name,contentType);
        if (mime.startsWith("image/") && !mime.equals("image/gif")) return photo(id, 0, 1, 1, size);
        TLRPC.TL_messageMediaDocument media = new TLRPC.TL_messageMediaDocument(); media.flags = 1;
        media.document = new TLRPC.TL_document(); media.document.id = id; media.document.mime_type = mime; media.document.size = Math.max(0, size);
        media.document.dc_id = Integer.MIN_VALUE; media.document.file_reference = new byte[0];
        TLRPC.TL_documentAttributeFilename filename = new TLRPC.TL_documentAttributeFilename(); filename.file_name = name;
        media.document.attributes.add(filename);
        if (mime.equals("image/gif")) media.document.attributes.add(new TLRPC.TL_documentAttributeAnimated());
        else if (mime.startsWith("video/")) {
            TLRPC.TL_documentAttributeVideo video = new TLRPC.TL_documentAttributeVideo();
            // This is an authenticated presentation hint; the decoded file replaces placeholder dimensions.
            if (name != null && name.toLowerCase(java.util.Locale.ROOT).startsWith("round_video_")
                    && name.toLowerCase(java.util.Locale.ROOT).endsWith(".mp4")) {
                video.round_message = true; video.w = video.h = 512;
            }
            media.document.attributes.add(video);
            markAnimatedMp4(media.document,name);
        }
        else if (mime.startsWith("audio/")) media.document.attributes.add(new TLRPC.TL_documentAttributeAudio());
        return media;
    }
}
