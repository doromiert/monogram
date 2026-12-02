/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.DynamicDrawableSpan;
import android.text.style.ImageSpan;
import android.util.Log;
import android.util.SparseIntArray;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.AnimatedEmojiSpan;
import org.telegram.ui.Components.ColoredImageSpan;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;

public class Emoji {

    private final static HashMap<CharSequence, DrawableInfo> rects = new HashMap<>();
    public static int drawImgSize;
    public static int bigImgSize;
    private static boolean inited = false;
    public static Paint placeholderPaint;
    private final static int[] emojiCounts = new int[]{
        EmojiData.data[0].length,
        EmojiData.data[1].length,
        EmojiData.data[2].length,
        EmojiData.data[3].length,
        EmojiData.data[4].length,
        EmojiData.data[5].length,
        EmojiData.data[6].length,
        EmojiData.data[7].length
    };
    private static Bitmap[][] emojiBmp = new Bitmap[8][];
    public static final int LOAD_PREFETCH=0, LOAD_VISIBLE=1, LOAD_QUICK_REACTION=2;
    private static class Decoder {
        static final DispatchQueue thread=new DispatchQueue("emojiDecode");
        static final EmojiLoadQueue requests=new EmojiLoadQueue(thread::postRunnable);
    }

    public final static HashMap<String, Integer> emojiUseHistory = new HashMap<>();
    public final static ArrayList<String> recentEmoji = new ArrayList<>();
    public final static HashMap<String, String> emojiColor = new HashMap<>();
    private static boolean recentEmojiLoaded;
    public final static Runnable invalidateUiRunnable = () -> NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.emojiLoaded);
    public static float emojiDrawingYOffset;
    public static boolean emojiDrawingUseAlpha = true;

    private final static String[] DEFAULT_RECENT = new String[]{
        "\uD83D\uDE02", "\uD83D\uDE18", "\u2764", "\uD83D\uDE0D", "\uD83D\uDE0A", "\uD83D\uDE01",
        "\uD83D\uDC4D", "\u263A", "\uD83D\uDE14", "\uD83D\uDE04", "\uD83D\uDE2D", "\uD83D\uDC8B",
        "\uD83D\uDE12", "\uD83D\uDE33", "\uD83D\uDE1C", "\uD83D\uDE48", "\uD83D\uDE09", "\uD83D\uDE03",
        "\uD83D\uDE22", "\uD83D\uDE1D", "\uD83D\uDE31", "\uD83D\uDE21", "\uD83D\uDE0F", "\uD83D\uDE1E",
        "\uD83D\uDE05", "\uD83D\uDE1A", "\uD83D\uDE4A", "\uD83D\uDE0C", "\uD83D\uDE00", "\uD83D\uDE0B",
        "\uD83D\uDE06", "\uD83D\uDC4C", "\uD83D\uDE10", "\uD83D\uDE15"
    };

    private final static int MAX_RECENT_EMOJI_COUNT = 48;

    static {
        drawImgSize = AndroidUtilities.dp(20);
        bigImgSize = AndroidUtilities.dp(AndroidUtilities.isTablet() ? 40 : 34);
        for (int a = 0; a < emojiBmp.length; a++) {
            emojiBmp[a] = new Bitmap[emojiCounts[a]];
        }

        for (int j = 0; j < EmojiData.data.length; j++) {
            int position;
            for (int i = 0; i < EmojiData.data[j].length; i++) {
                rects.put(EmojiData.data[j][i], new DrawableInfo((byte) j, (short) i, i));
            }
        }
        placeholderPaint = new Paint();
        placeholderPaint.setColor(0x00000000);
    }

    public static void preloadEmoji(CharSequence code) {
        preloadEmoji(code,LOAD_PREFETCH);
    }
    public static void preloadEmoji(CharSequence code,int priority) {
        if (SharedConfig.useSystemEmoji) return;
        final DrawableInfo info = getDrawableInfo(code);
        if (info != null) {
            loadEmoji(info.page, info.page2,priority);
        }
    }
    public static void preloadVisibleEmojis(java.util.List<String> codes) {
        if (SharedConfig.useSystemEmoji) return;
        java.util.ArrayList<Integer> keys=new java.util.ArrayList<>();
        for(String code:codes) {
            DrawableInfo info=getDrawableInfo(code);
            if(info==null) continue;
            keys.add(info.page*4096+info.page2);
            loadEmoji(info.page,info.page2,LOAD_VISIBLE);
        }
        Decoder.requests.visibleWindow(keys);
    }

    private static int memoryUsage;

    private static void loadEmoji(final byte page, final short page2) {
        loadEmoji(page,page2,LOAD_VISIBLE);
    }
    private static void loadEmoji(final byte page, final short page2,int priority) {
        if (emojiBmp[page][page2] == null) {
            Decoder.requests.submit(page*4096+page2,priority,() -> {
                if(emojiBmp[page][page2]!=null) return;
                Bitmap bitmap = null;
                try {
                    final EmojiPack emojiPack = EmojiPack.getInstance();
                    bitmap = emojiPack.getEmoji(page, page2);
                } catch (Exception e) {
                    FileLog.e(e);
                }
                if (bitmap != null) {
                    emojiBmp[page][page2] = bitmap;
                    AndroidUtilities.cancelRunOnUIThread(invalidateUiRunnable);
                    AndroidUtilities.runOnUIThread(invalidateUiRunnable);
                }
            });
        }
    }

    public static Bitmap loadBitmap(String path) {
        try {
            int imageResize;
            if (AndroidUtilities.density <= 1.0f) {
                imageResize = 2;
            } else {
                imageResize = 1;
            }

            Bitmap bitmap = null;
            try {
                InputStream is = ApplicationLoader.applicationContext.getAssets().open(path);
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = imageResize;
                bitmap = BitmapFactory.decodeStream(is, null, opts);
                is.close();
            } catch (Throwable e) {
                FileLog.e(e);
            }
            return bitmap;
        } catch (Throwable x) {
            if (BuildVars.LOGS_ENABLED) {
                FileLog.e("Error loading emoji", x);
            }
        }
        return null;
    }

    public static void invalidateAll(View view) {
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                invalidateAll(g.getChildAt(i));
            }
        } else if (view instanceof TextView) {
            view.invalidate();
        }
    }

    public static String fixEmoji(String emoji) {
        char ch;
        int length = emoji.length();
        for (int a = 0; a < length; a++) {
            ch = emoji.charAt(a);
            if (ch >= 0xD83C && ch <= 0xD83E) {
                if (ch == 0xD83C && a < length - 1) {
                    ch = emoji.charAt(a + 1);
                    if (ch == 0xDE2F || ch == 0xDC04 || ch == 0xDE1A || ch == 0xDD7F) {
                        emoji = emoji.substring(0, a + 2) + "\uFE0F" + emoji.substring(a + 2);
                        length++;
                        a += 2;
                    } else {
                        a++;
                    }
                } else {
                    a++;
                }
            } else if (ch == 0x20E3) {
                return emoji;
            } else if (ch >= 0x203C && ch <= 0x3299) {
                if (EmojiData.emojiToFE0FMap.containsKey(ch)) {
                    emoji = emoji.substring(0, a + 1) + "\uFE0F" + emoji.substring(a + 1);
                    length++;
                    a++;
                }
            }
        }
        return emoji;
    }

    /** Adds presentation selectors only for drawing; stored and sent text stays untouched. */
    static String systemEmojiCode(String emoji) {
        int length = emoji.length();
        for (int i = 0; i < length; i++) {
            int codePoint = Character.codePointAt(emoji, i);
            int codePointLength = Character.charCount(codePoint);
            if (codePoint == 0x20E3) {
                return emoji;
            } else if (needsSystemEmojiPresentation(emoji, i, codePoint, codePointLength)) {
                int insertion = i + codePointLength;
                emoji = emoji.substring(0, insertion) + "\uFE0F" + emoji.substring(insertion);
                length++;
                i = insertion;
            } else {
                i += codePointLength - 1;
            }
        }
        return emoji;
    }

    private static boolean isSystemEmojiPresentationBase(int codePoint) {
        if (codePoint <= Character.MAX_VALUE) {
            return Arrays.binarySearch(EmojiData.emojiVariationBasesBmp, codePoint) >= 0;
        }
        return Arrays.binarySearch(EmojiData.emojiVariationBasesSupplementary, codePoint) >= 0;
    }

    private static boolean needsSystemEmojiPresentation(CharSequence text, int index, int codePoint, int codePointLength) {
        if (!isSystemEmojiPresentationBase(codePoint)) return false;
        int next = index + codePointLength;
        if (next < text.length() && (text.charAt(next) == '\uFE0E' || text.charAt(next) == '\uFE0F')) return false;
        int nextCodePoint = next < text.length() ? Character.codePointAt(text, next) : -1;
        int previousCodePoint = index > 0 ? Character.codePointBefore(text, index) : -1;
        if (previousCodePoint == 0x200D || nextCodePoint == 0x200D || nextCodePoint >= 0x1F3FB && nextCodePoint <= 0x1F3FF) return false;
        boolean keycapBase = codePoint == '#' || codePoint == '*' || codePoint >= '0' && codePoint <= '9';
        return !keycapBase || nextCodePoint == 0x20E3;
    }

    private static boolean hasMissingSystemEmojiPresentation(CharSequence text) {
        for (int i = 0; i < text.length(); i++) {
            int codePoint = Character.codePointAt(text, i);
            int codePointLength = Character.charCount(codePoint);
            if (needsSystemEmojiPresentation(text, i, codePoint, codePointLength)) {
                return true;
            }
            i += codePointLength - 1;
        }
        return false;
    }

    public static EmojiDrawable getEmojiDrawable(CharSequence code) {
        if (SharedConfig.useSystemEmoji && code != null && (getDrawableInfo(code) != null || CompoundEmoji.isHandshake(code.toString()) != null)) {
            SystemEmojiDrawable drawable = new SystemEmojiDrawable(systemEmojiCode(code.toString()));
            drawable.setBounds(0, 0, drawImgSize, drawImgSize);
            return drawable;
        }
        DrawableInfo info = getDrawableInfo(code);
        if (info == null) {
            if (code != null) {
                CompoundEmoji.CompoundEmojiDrawable compoundEmojiDrawable = CompoundEmoji.getCompoundEmojiDrawable(code.toString());
                if (compoundEmojiDrawable != null) {
                    compoundEmojiDrawable.setBounds(0, 0, drawImgSize, drawImgSize);
                    return compoundEmojiDrawable;
                }
            }
            return null;
        }
        EmojiDrawable ed = new SimpleEmojiDrawable(info, endsWithRightArrow(code));
        ed.systemCode = code.toString();
        ed.setBounds(0, 0, drawImgSize, drawImgSize);
        return ed;
    }

    public static boolean endsWithRightArrow(CharSequence code) {
        return code != null && code.length() > 2 &&
            code.charAt(code.length() - 2) == '‍' &&
            code.charAt(code.length() - 1) == '➡';
    }

    private static DrawableInfo getDrawableInfo(CharSequence code) {
        if (endsWithRightArrow(code)) {
            code = code.subSequence(0, code.length() - 2);
        }
        DrawableInfo info = rects.get(code);
        if (info == null && code != null) info = rects.get(code.toString().replace("\ufe0f", ""));
        if (info == null) {
            CharSequence newCode = EmojiData.emojiAliasMap.get(code);
            if (newCode != null) {
                info = Emoji.rects.get(newCode);
            }
        }
        return info;
    }

    public static boolean isValidEmoji(CharSequence code) {
        if (TextUtils.isEmpty(code)) {
            return false;
        }
        DrawableInfo info = rects.get(code);
        if (info == null) {
            CharSequence newCode = EmojiData.emojiAliasMap.get(code);
            if (newCode != null) {
                info = Emoji.rects.get(newCode);
            }
        }
        return info != null;
    }

    public static Drawable getEmojiBigDrawable(String code) {
        if (SharedConfig.useSystemEmoji) {
            EmojiDrawable system = getEmojiDrawable(code);
            if (system != null) { system.setBounds(0, 0, bigImgSize, bigImgSize); system.fullSize = true; }
            return system;
        }
        EmojiDrawable ed = null;
        CompoundEmoji.CompoundEmojiDrawable compoundEmojiDrawable = CompoundEmoji.getCompoundEmojiDrawable(code);
        if (compoundEmojiDrawable != null) {
            compoundEmojiDrawable.setBounds(0, 0, drawImgSize, drawImgSize);
            ed = compoundEmojiDrawable;
        }
        if (ed == null) {
            ed = getEmojiDrawable(code);
        }
        if (ed == null) {
            CharSequence newCode = EmojiData.emojiAliasMap.get(code);
            if (newCode != null) {
                ed = Emoji.getEmojiDrawable(newCode);
            }
        }
        if (ed == null) {
            return null;
        }
        ed.setBounds(0, 0, bigImgSize, bigImgSize);
        ed.fullSize = true;
        return ed;
    }

    public static abstract class EmojiDrawable extends Drawable {
        String systemCode;
        protected boolean drawSystem(Canvas canvas) {
            if (!SharedConfig.useSystemEmoji || systemCode == null) return false;
            SystemEmojiDrawable.draw(canvas, systemCode, getBounds(), getAlpha());
            return true;
        }
        public boolean fullSize = false;
        int placeholderColor = 0x10000000;

        public boolean isLoaded() {
            return false;
        }
        public void preload() {}
    }

    /** Draws the device's emoji font, including complete ZWJ/skin-tone sequences. */
    public static final class SystemEmojiDrawable extends EmojiDrawable {
        private int alpha = 255;
        private static final ThreadLocal<Paint> paints = new ThreadLocal<Paint>() {
          @Override protected Paint initialValue() {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTypeface(android.graphics.Typeface.DEFAULT);
            paint.setTextAlign(Paint.Align.CENTER);
            return paint;
          }
        };
        SystemEmojiDrawable(String code) { systemCode = code; }
        static void draw(Canvas canvas, String code, Rect bounds, int alpha) {
            if (bounds.isEmpty()) return;
            Paint paint = paints.get();paint.setAlpha(alpha);paint.setTextSize(bounds.height() * .85f);
            float width = paint.measureText(code);
            if (width > bounds.width()) paint.setTextSize(paint.getTextSize() * bounds.width() / width);
            canvas.drawText(code, bounds.exactCenterX(), bounds.exactCenterY() - (paint.ascent() + paint.descent()) / 2, paint);
        }
        @Override public void draw(Canvas canvas) { draw(canvas, systemCode, getBounds(), alpha); }
        @Override public boolean isLoaded() { return true; }
        @Override public void setAlpha(int value) { alpha = value; }
        @Override public int getAlpha() { return alpha; }
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static class SimpleEmojiDrawable extends EmojiDrawable {
        private DrawableInfo info;
        private static Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private static Rect rect = new Rect();
        private boolean invert;

        public SimpleEmojiDrawable(DrawableInfo i, boolean invert) {
            info = i;
            this.invert = invert;
        }

        public DrawableInfo getDrawableInfo() {
            return info;
        }

        public Rect getDrawRect() {
            Rect original = getBounds();
            int cX = original.centerX(), cY = original.centerY();
            rect.left = cX - (fullSize ? bigImgSize : drawImgSize) / 2;
            rect.right = cX + (fullSize ? bigImgSize : drawImgSize) / 2;
            rect.top = cY - (fullSize ? bigImgSize : drawImgSize) / 2;
            rect.bottom = cY + (fullSize ? bigImgSize : drawImgSize) / 2;
            return rect;
        }

        @Override
        public void draw(Canvas canvas) {
            if (drawSystem(canvas)) return;
            if (!isLoaded()) {
                loadEmoji(info.page, info.page2);
                placeholderPaint.setColor(placeholderColor);
                Rect bounds = getBounds();
                canvas.drawCircle(bounds.centerX(), bounds.centerY(), bounds.width() * .4f, placeholderPaint);
                return;
            }

            Rect b;
            if (fullSize) {
                b = getDrawRect();
            } else {
                b = getBounds();
            }

            if (!canvas.quickReject(b.left, b.top, b.right, b.bottom, Canvas.EdgeType.AA)) {
                if (invert) {
                    canvas.save();
                    canvas.scale(-1, 1, b.centerX(), b.centerY());
                }
                canvas.drawBitmap(emojiBmp[info.page][info.page2], null, b, paint);
                if (invert) {
                    canvas.restore();
                }
            }
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSPARENT;
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {

        }

        @Override
        public boolean isLoaded() {
            if (SharedConfig.useSystemEmoji) return true;
            return emojiBmp[info.page][info.page2] != null;
        }

        @Override
        public void preload() {
            if (!isLoaded()) {
                loadEmoji(info.page, info.page2,LOAD_PREFETCH);
            }
        }
    }

    private static class DrawableInfo {
        public byte page;
        public short page2;
        public int emojiIndex;

        public DrawableInfo(byte p, short p2, int index) {
            page = p;
            page2 = p2;
            emojiIndex = index;
        }
    }

    public static class EmojiSpanRange {
        public EmojiSpanRange(int start, int end, CharSequence code) {
            this.start = start;
            this.end = end;
            this.code = code;
        }
        public int start;
        public int end;
        public CharSequence code;
    }

    public static boolean fullyConsistsOfEmojis(CharSequence cs) {
        int[] emojiOnly = new int[1];
        parseEmojis(cs, emojiOnly);
        return emojiOnly[0] > 0;
    }

    public static ArrayList<EmojiSpanRange> parseEmojis(CharSequence cs) {
        return parseEmojis(cs, null);
    }

    public static ArrayList<EmojiSpanRange> parseEmojis(CharSequence cs, int[] emojiOnly) {
        ArrayList<EmojiSpanRange> emojis = new ArrayList<>();
        if (cs == null || cs.length() <= 0) {
            return emojis;
        }
        long buf = 0;
        char c;
        int startIndex = -1;
        int startLength = 0;
        int previousGoodIndex = 0;
        StringBuilder emojiCode = new StringBuilder(16);
        final int length = cs.length();
        boolean doneEmoji = false;
        boolean notOnlyEmoji;
        boolean resetStartIndex = false;

        try {
            for (int i = 0; i < length; i++) {
                c = cs.charAt(i);
                notOnlyEmoji = false;
                if (c >= 0xD83C && c <= 0xD83E || (buf != 0 && (buf & 0xFFFFFFFF00000000L) == 0 && (buf & 0xFFFF) == 0xD83C && (c >= 0xDDE6 && c <= 0xDDFF))) {
                    if (startIndex == -1) {
                        startIndex = i;
                    } else if (resetStartIndex) {
                        startIndex = i;
                        startLength = 0;
                        resetStartIndex = false;
                    }
                    emojiCode.append(c);
                    startLength++;
                    buf <<= 16;
                    buf |= c;
                } else if (emojiCode.length() > 0 && (c == 0x2640 || c == 0x2642 || c == 0x2695) || buf > 0 && (c & 0xF000) == 0xD000) {
                    emojiCode.append(c);
                    startLength++;
                    buf = 0;
                    doneEmoji = true;
                } else if (c == 0x20E3) {
                    if (i > 0) {
                        char c2 = cs.charAt(previousGoodIndex);
                        if ((c2 >= '0' && c2 <= '9') || c2 == '#' || c2 == '*') {
                            startIndex = previousGoodIndex;
                            startLength = i - previousGoodIndex + 1;
                            emojiCode.append(c2);
                            emojiCode.append(c);
                            doneEmoji = true;
                            resetStartIndex = false;
                        }
                    }
                } else if ((c == 0x00A9 || c == 0x00AE || c >= 0x203C && c <= 0x3299) && EmojiData.dataCharsMap.containsKey(c)) {
                    if (startIndex == -1) {
                        startIndex = i;
                    } else if (resetStartIndex) {
                        startIndex = i;
                        startLength = 0;
                        resetStartIndex = false;
                    }
                    startLength++;
                    emojiCode.append(c);
                    doneEmoji = true;
                } else if (startIndex != -1) {
                    emojiCode.setLength(0);
                    startIndex = -1;
                    startLength = 0;
                    doneEmoji = false;
                    resetStartIndex = false;
                } else if (c != 0xfe0f && c != '\n' && c != ' ' && c != '\t') {
                    notOnlyEmoji = true;
                }
                if (doneEmoji && i + 2 < length) {
                    char next = cs.charAt(i + 1);
                    if (next == 0xD83C) {
                        next = cs.charAt(i + 2);
                        if (next >= 0xDFFB && next <= 0xDFFF) {
                            emojiCode.append(cs.subSequence(i + 1, i + 3));
                            startLength += 2;
                            i += 2;
                        }
                    } else if (emojiCode.length() >= 2 && emojiCode.charAt(0) == 0xD83C && emojiCode.charAt(1) == 0xDFF4 && next == 0xDB40) {
                        i++;
                        while (true) {
                            if (i < cs.length()) {
                                emojiCode.append(cs.charAt(i));
                            }
                            if (i + 1 < cs.length()) {
                                emojiCode.append(cs.charAt(i + 1));
                            }
                            startLength += 2;
                            i += 2;
                            if (i >= cs.length() || cs.charAt(i) != 0xDB40) {
                                i--;
                                break;
                            }
                        }
                    }
                }
                previousGoodIndex = i;
                char prevCh = c;
                for (int a = 0; a < 3; a++) {
                    if (i + 1 < length) {
                        c = cs.charAt(i + 1);
                        if (a == 1) {
                            if (c == 0x200D && emojiCode.length() > 0) {
                                notOnlyEmoji = false;
                                emojiCode.append(c);
                                i++;
                                startLength++;
                                doneEmoji = false;
                            }
                        } else if (prevCh == '*' || prevCh == '#' || prevCh >= '0' && prevCh <= '9') {
                            if (c >= 0xFE00 && c <= 0xFE0F) {
                                startIndex = previousGoodIndex;
                                resetStartIndex = true;
                                i++;
                                startLength++;
                                if (!doneEmoji) {
                                    doneEmoji = i + 1 >= length;
                                }
                            }
                        } else if (startIndex != -1) {
                            if (c >= 0xFE00 && c <= 0xFE0F) {
                                i++;
                                startLength++;
                                if (!doneEmoji) {
                                    doneEmoji = i + 1 >= length;
                                }
                            }
                        }
                    }
                }
                if (notOnlyEmoji && emojiOnly != null) {
                    emojiOnly[0] = 0;
                    emojiOnly = null;
                }
                if (doneEmoji && i + 2 < length && cs.charAt(i + 1) == 0xD83C) {
                    char next = cs.charAt(i + 2);
                    if (next >= 0xDFFB && next <= 0xDFFF) {
                        emojiCode.append(cs.subSequence(i + 1, i + 3));
                        startLength += 2;
                        i += 2;
                    }
                }
                if (doneEmoji) {
                    if (emojiOnly != null) {
                        emojiOnly[0]++;
                    }
                    if (startIndex >= 0 && startIndex + startLength <= length) {
                        emojis.add(new EmojiSpanRange(startIndex, startIndex + startLength, emojiCode.subSequence(0, emojiCode.length())));
                    }
                    startLength = 0;
                    startIndex = -1;
                    emojiCode.setLength(0);
                    doneEmoji = false;
                    resetStartIndex = false;
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        if (emojiOnly != null && emojiCode.length() != 0) {
            emojiOnly[0] = 0;
        }
        return emojis;
    }

    private static CharSequence systemText(CharSequence text, boolean copy) {
        if (!(text instanceof Spanned)) return text;
        EmojiSpan[] spans = ((Spanned) text).getSpans(0, text.length(), EmojiSpan.class);
        AnimatedEmojiSpan[] animated = ((Spanned) text).getSpans(0, text.length(), AnimatedEmojiSpan.class);
        boolean automatic = false;for (AnimatedEmojiSpan span : animated) automatic |= span.standard;
        if (spans.length == 0 && !automatic) return text;
        Spannable clean = !copy && text instanceof Spannable ? (Spannable) text : new android.text.SpannableString(text);
        for (EmojiSpan span : spans) clean.removeSpan(span);
        for (AnimatedEmojiSpan span : animated) if (span.standard) clean.removeSpan(span);
        return clean;
    }

    public static CharSequence replaceEmoji(CharSequence cs, Paint.FontMetricsInt fontMetrics, boolean createNew) {
        return replaceEmoji(cs, fontMetrics, createNew, null);
    }

    public static CharSequence replaceEmoji(CharSequence cs, Paint.FontMetricsInt fontMetrics, boolean createNew, float scale) {
        return replaceEmoji(cs, fontMetrics, createNew, null, DynamicDrawableSpan.ALIGN_BOTTOM, scale, 0);
    }

    public static CharSequence replaceEmoji(CharSequence cs, Paint.FontMetricsInt fontMetrics, boolean createNew, int[] emojiOnly) {
        return replaceEmoji(cs, fontMetrics, createNew, emojiOnly, DynamicDrawableSpan.ALIGN_BOTTOM);
    }

    public static CharSequence replaceEmoji(CharSequence cs, Paint.FontMetricsInt fontMetrics, boolean createNew, int[] emojiOnly, int alignment) {
        return replaceEmoji(cs, fontMetrics, createNew, emojiOnly, alignment, 1.0f, 0);
    }

    public static CharSequence replaceEmoji(CharSequence cs, Paint.FontMetricsInt fontMetrics, boolean createNew, int[] emojiOnly, int alignment, float scale, int minusLimit) {
        if (cs == null || cs.length() == 0) return cs;
        ArrayList<EmojiSpanRange> emojis = null;
        if (SharedConfig.useSystemEmoji) {
            cs = systemText(cs, createNew);
            if (emojiOnly == null && !hasMissingSystemEmojiPresentation(cs)) return cs;
            emojis = parseEmojis(cs, emojiOnly);
            for (int i = 0; i < emojis.size(); ++i) {
                EmojiSpanRange range = emojis.get(i);
                range.code = cs.subSequence(range.start, range.end);
            }
            if (emojiOnly == null || emojiOnly[0] == 0) {
                for (int i = emojis.size() - 1; i >= 0; --i) {
                    EmojiSpanRange range = emojis.get(i);
                    if (systemEmojiCode(range.code.toString()).contentEquals(range.code)) {
                        emojis.remove(i);
                    }
                }
                if (emojis.isEmpty()) return cs;
            }
            // Emoji-only messages need resizable spans too; getEmojiDrawable still uses the device font.
        }
        Spannable s;
        if (!createNew && cs instanceof Spannable) {
            s = (Spannable) cs;
        } else {
            s = Spannable.Factory.getInstance().newSpannable(cs);
        }
        if (emojis == null) emojis = parseEmojis(s, emojiOnly);
        if (emojis.isEmpty()) {
            return cs;
        }

        AnimatedEmojiSpan[] animatedEmojiSpans = s.getSpans(0, s.length(), AnimatedEmojiSpan.class);
        ColoredImageSpan[] imageSpans = s.getSpans(0, s.length(), ColoredImageSpan.class);
        EmojiSpan span;
        Drawable drawable;
        int limitCount = (SharedConfig.getDevicePerformanceClass() >= SharedConfig.PERFORMANCE_CLASS_HIGH ? 100 : 50) - minusLimit;
        for (int i = 0; i < emojis.size(); ++i) {
            try {
                EmojiSpanRange emojiRange = emojis.get(i);
                if (animatedEmojiSpans != null && animatedEmojiSpans.length > 0) {
                    boolean hasAnimated = false;
                    for (int j = 0; j < animatedEmojiSpans.length; ++j) {
                        AnimatedEmojiSpan animatedSpan = animatedEmojiSpans[j];
                        if (animatedSpan != null && s.getSpanStart(animatedSpan) == emojiRange.start && s.getSpanEnd(animatedSpan) == emojiRange.end) {
                            hasAnimated = true;
                            break;
                        }
                    }
                    if (hasAnimated) {
                        continue;
                    }
                }
                if (imageSpans != null && imageSpans.length > 0) {
                    boolean hasImage = false;
                    for (int j = 0; j < imageSpans.length; ++j) {
                        ColoredImageSpan imageSpan = imageSpans[j];
                        if (imageSpan != null && s.getSpanStart(imageSpan) == emojiRange.start && s.getSpanEnd(imageSpan) == emojiRange.end) {
                            hasImage = true;
                            break;
                        }
                    }
                    if (hasImage) {
                        continue;
                    }
                }
                drawable = Emoji.getEmojiDrawable(emojiRange.code);
                if (drawable != null) {
                    span = new EmojiSpan(drawable, alignment, fontMetrics);
                    span.emoji = emojiRange.code == null ? null : emojiRange.code.toString();
                    span.scale = scale;
                    s.setSpan(span, emojiRange.start, emojiRange.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            if ((Build.VERSION.SDK_INT < 23 || Build.VERSION.SDK_INT >= 29)/* && !BuildVars.DEBUG_PRIVATE_VERSION*/ && (i + 1) >= limitCount) {
                break;
            }
        }
        return s;
    }

    public static CharSequence replaceWithRestrictedEmoji(CharSequence cs, TextView textView, Runnable update) {
        return replaceWithRestrictedEmoji(cs, textView.getPaint().getFontMetricsInt(), update);
    }

    public static CharSequence replaceWithRestrictedEmoji(CharSequence cs, Paint.FontMetricsInt fontMetrics, Runnable update) {
        return replaceWithRestrictedEmoji(cs, fontMetrics, AnimatedEmojiDrawable.CACHE_TYPE_STANDARD_EMOJI, update);
    }

    public static CharSequence replaceWithRestrictedEmoji(CharSequence cs, Paint.FontMetricsInt fontMetrics, int cacheType, Runnable update) {
        if (cs == null || cs.length() == 0) return cs;
        if (SharedConfig.useSystemEmoji) return systemText(cs, false);

        final int currentAccount = UserConfig.selectedAccount;
        TLRPC.InputStickerSet inputStickerSet = new TLRPC.TL_inputStickerSetShortName();
        inputStickerSet.short_name = "RestrictedEmoji";
        TLRPC.TL_messages_stickerSet set = MediaDataController.getInstance(currentAccount).getStickerSet(inputStickerSet, 0, false, true, update == null ? null : s -> update.run());

        Spannable s;
        if (cs instanceof Spannable) {
            s = (Spannable) cs;
        } else {
            s = Spannable.Factory.getInstance().newSpannable(cs.toString());
        }
        ArrayList<EmojiSpanRange> emojis = parseEmojis(s, null);
        if (emojis.isEmpty()) {
            return cs;
        }

        AnimatedEmojiSpan[] animatedEmojiSpans = s.getSpans(0, s.length(), AnimatedEmojiSpan.class);
        EmojiSpan span;
        Drawable drawable;
        int limitCount = SharedConfig.getDevicePerformanceClass() >= SharedConfig.PERFORMANCE_CLASS_HIGH ? 100 : 50;
        for (int i = 0; i < emojis.size(); ++i) {
            try {
                EmojiSpanRange emojiRange = emojis.get(i);
                if (animatedEmojiSpans != null) {
                    boolean hasAnimated = false;
                    for (int j = 0; j < animatedEmojiSpans.length; ++j) {
                        AnimatedEmojiSpan animatedSpan = animatedEmojiSpans[j];
                        if (animatedSpan != null && s.getSpanStart(animatedSpan) == emojiRange.start && s.getSpanEnd(animatedSpan) == emojiRange.end) {
                            hasAnimated = true;
                            break;
                        }
                    }
                    if (hasAnimated) {
                        continue;
                    }
                }
                TLRPC.Document document = null;
                if (set != null) {
                    for (TLRPC.Document d : set.documents) {
                        if (MessageObject.findAnimatedEmojiEmoticon(d, null).contains(emojiRange.code)) {
                            document = d;
                            break;
                        }
                    }
                }
                AnimatedEmojiSpan animatedSpan;
                if (document != null) {
                    animatedSpan = new AnimatedEmojiSpan(document, fontMetrics);
                } else {
                    animatedSpan = new AnimatedEmojiSpan(0, fontMetrics);
                }
                animatedSpan.emoji = (emojiRange.code).toString();
                animatedSpan.cacheType = cacheType;
                s.setSpan(animatedSpan, emojiRange.start, emojiRange.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } catch (Exception e) {
                FileLog.e(e);
            }
            if ((Build.VERSION.SDK_INT < 23 || Build.VERSION.SDK_INT >= 29)/* && !BuildVars.DEBUG_PRIVATE_VERSION*/ && (i + 1) >= limitCount) {
                break;
            }
        }
        return s;
    }

    public static class EmojiSpan extends ImageSpan {
        public Paint.FontMetricsInt fontMetrics;
        public float scale = 1f;
        public int size = AndroidUtilities.dp(20);
        public String emoji;
        private boolean preserveFontMetrics;
        private int minimumLineHeight;

        public EmojiSpan(Drawable d, int verticalAlignment, Paint.FontMetricsInt original) {
            super(d, verticalAlignment);
            fontMetrics = original;
            if (original != null) {
                size = Math.abs(fontMetrics.descent) + Math.abs(fontMetrics.ascent);
                if (size == 0) {
                    size = AndroidUtilities.dp(20);
                }
            }
        }

        public void replaceFontMetrics(Paint.FontMetricsInt newMetrics, int newSize) {
            fontMetrics = newMetrics;
            size = newSize;
        }

        public void replaceFontMetrics(Paint.FontMetricsInt newMetrics) {
            fontMetrics = newMetrics;
            if (fontMetrics != null) {
                size = Math.abs(fontMetrics.descent) + Math.abs(fontMetrics.ascent);
                if (size == 0) {
                    size = AndroidUtilities.dp(20);
                }
            }
        }

        public EmojiSpan setPreserveFontMetrics(boolean preserveFontMetrics) {
            this.preserveFontMetrics = preserveFontMetrics;
            return this;
        }

        public EmojiSpan setMinimumLineHeight(int minimumLineHeight) {
            this.minimumLineHeight = minimumLineHeight;
            return this;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            final boolean preserveMetrics = preserveFontMetrics && fm != null;
            final int originalTop = preserveMetrics ? fm.top : 0;
            final int originalAscent = preserveMetrics ? fm.ascent : 0;
            final int originalDescent = preserveMetrics ? fm.descent : 0;
            final int originalBottom = preserveMetrics ? fm.bottom : 0;
            final int originalLeading = preserveMetrics ? fm.leading : 0;
            if (fm == null) {
                fm = new Paint.FontMetricsInt();
            }

            int scaledSize = (int) (scale * size);
            if (fontMetrics == null) {
                int sz = super.getSize(paint, text, start, end, fm);

                int offset = AndroidUtilities.dp(8);
                int w = AndroidUtilities.dp(10);
                fm.top = -w - offset;
                fm.bottom = w - offset;
                fm.ascent = -w - offset;
                fm.leading = 0;
                fm.descent = w - offset;

                if (preserveMetrics) {
                    fm.top = originalTop;
                    fm.ascent = originalAscent;
                    fm.descent = originalDescent;
                    fm.bottom = originalBottom;
                    fm.leading = originalLeading;
                    expandFontMetrics(fm, minimumLineHeight);
                }
                return sz;
            } else {
                if (fm != null) {
                    fm.ascent = fontMetrics.ascent;
                    fm.descent = fontMetrics.descent;

                    fm.top = fontMetrics.top;
                    fm.bottom = fontMetrics.bottom;
                }
                if (getDrawable() != null) {
                    getDrawable().setBounds(0, 0, scaledSize, scaledSize);
                }
                if (preserveMetrics) {
                    fm.top = originalTop;
                    fm.ascent = originalAscent;
                    fm.descent = originalDescent;
                    fm.bottom = originalBottom;
                    fm.leading = originalLeading;
                    expandFontMetrics(fm, minimumLineHeight);
                }
                return scaledSize;
            }
        }

        private static void expandFontMetrics(Paint.FontMetricsInt fm, int minimumHeight) {
            final int currentHeight = fm.descent - fm.ascent;
            if (minimumHeight <= currentHeight) {
                return;
            }
            final int extra = minimumHeight - currentHeight;
            final int above = (extra + 1) / 2;
            final int below = extra - above;
            fm.ascent -= above;
            fm.descent += below;
            fm.top = Math.min(fm.top, fm.ascent);
            fm.bottom = Math.max(fm.bottom, fm.descent);
        }

        public boolean drawn;
        public float lastDrawX, lastDrawY;

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            lastDrawX = x + scale * size / 2f;
            lastDrawY = top + (bottom - top) / 2f;
            drawn = true;

            boolean restoreAlpha = false;
            if (paint.getAlpha() != 255 && emojiDrawingUseAlpha) {
                restoreAlpha = true;
                getDrawable().setAlpha(paint.getAlpha());
            }
            boolean needRestore = false;
            float ty = emojiDrawingYOffset - (size - scale * size) / 2;
            if (ty != 0) {
                needRestore = true;
                canvas.save();
                canvas.translate(0, ty);
            }
            super.draw(canvas, text, start, end, x, top, y, bottom, paint);
            if (needRestore) {
                canvas.restore();
            }
            if (restoreAlpha) {
                getDrawable().setAlpha(255);
            }
        }

        @Override
        public void updateDrawState(TextPaint ds) {
            if (getDrawable() instanceof EmojiDrawable) {
                ((EmojiDrawable) getDrawable()).placeholderColor = 0x10ffffff & ds.getColor();
            }
            super.updateDrawState(ds);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            EmojiSpan emojiSpan = (EmojiSpan) o;
            return Float.compare(scale, emojiSpan.scale) == 0 && size == emojiSpan.size && Objects.equals(emoji, emojiSpan.emoji);
        }
    }

    public static ArrayList<String> getFavoriteEmoji() {
        ArrayList<String> result = new ArrayList<>();
        String saved = MessagesController.getGlobalEmojiSettings().getString("monogram_favorite_emoji", "");
        for (String code : saved.split("\n")) {
            if(!code.startsWith("animated_"))code = fixEmoji(code.replace("\ufe0f", ""));
            if (validFavorite(code) && !result.contains(code)) result.add(code);
        }
        return result;
    }

    private static boolean validFavorite(String code){return code!=null&&(code.matches("animated_[0-9]{1,19}")||isValidEmoji(code)||isValidEmoji(code.replace("\ufe0f","")));}
    public static void reorderFavoriteEmoji(java.util.List<String> order){
        ArrayList<String> current=getFavoriteEmoji(),result=new ArrayList<>();for(String code:order)if(current.contains(code)&&!result.contains(code))result.add(code);for(String code:current)if(!result.contains(code))result.add(code);
        MessagesController.getGlobalEmojiSettings().edit().putString("monogram_favorite_emoji",TextUtils.join("\n",result)).apply();if(!result.equals(current))org.telegram.messenger.xmpp.MonogramPickerVersion.changedSelected();
    }
    public static void applySyncedLibrary(java.util.List<String> favorites,java.util.List<String> recent){
        ArrayList<String> favoriteValues=new ArrayList<>();for(String code:favorites)if(validFavorite(code)){code=code.startsWith("animated_")?code:fixEmoji(code.replace("\ufe0f",""));if(!favoriteValues.contains(code))favoriteValues.add(code);}
        recentEmojiLoaded=true;emojiUseHistory.clear();recentEmoji.clear();StringBuilder serialized=new StringBuilder();int rank=Math.min(MAX_RECENT_EMOJI_COUNT,recent.size());
        for(String code:recent){if(!validFavorite(code)||recentEmoji.size()>=MAX_RECENT_EMOJI_COUNT)continue;code=code.startsWith("animated_")?code:fixEmoji(code.replace("\ufe0f",""));if(recentEmoji.contains(code))continue;recentEmoji.add(code);emojiUseHistory.put(code,rank--);if(serialized.length()>0)serialized.append(',');serialized.append(code).append('=').append(emojiUseHistory.get(code));}
        MessagesController.getGlobalEmojiSettings().edit().putString("monogram_favorite_emoji",TextUtils.join("\n",favoriteValues)).putString("emojis2",serialized.toString()).putBoolean("filled_default",true).apply();
    }
    public static void setFavoriteEmoji(String code, boolean favorite) {
        if (!validFavorite(code)) return;
        if(!code.startsWith("animated_"))code = fixEmoji(code.replace("\ufe0f", ""));
        ArrayList<String> favorites = getFavoriteEmoji();ArrayList<String> previous=new ArrayList<>(favorites);
        if (favorite && !favorites.contains(code)) favorites.add(code);
        else if (!favorite) favorites.remove(code);
        MessagesController.getGlobalEmojiSettings().edit().putString("monogram_favorite_emoji", TextUtils.join("\n", favorites)).apply();if(!favorites.equals(previous))org.telegram.messenger.xmpp.MonogramPickerVersion.changedSelected();
    }

    public static ArrayList<String> getRecentEmojiWithFavorites(boolean animated) {
        ArrayList<String> result = getFavoriteEmoji();
        if(!animated)result.removeIf(code->code.startsWith("animated_"));
        for (String code : recentEmoji) {
            if (!code.startsWith("animated_")) code = fixEmoji(code.replace("\ufe0f", ""));
            if ((animated || !code.startsWith("animated_")) && !result.contains(code)) result.add(code);
        }
        return result;
    }

    public static boolean isFavoriteEmoji(String code) {
        return code != null && getFavoriteEmoji().contains(code.startsWith("animated_")?code:fixEmoji(code.replace("\ufe0f", "")));
    }

    public static void addRecentEmoji(String code) {
        Integer count = emojiUseHistory.get(code);
        if (count == null) {
            count = 0;
        }
        if (count == 0 && emojiUseHistory.size() >= MAX_RECENT_EMOJI_COUNT) {
            String emoji = recentEmoji.get(recentEmoji.size() - 1);
            emojiUseHistory.remove(emoji);
            recentEmoji.set(recentEmoji.size() - 1, code);
        }
        emojiUseHistory.put(code, ++count);
        org.telegram.messenger.xmpp.MonogramPickerVersion.changedSelected();
    }

    public static void removeRecentEmoji(String code) {
        emojiUseHistory.remove(code);
        recentEmoji.remove(code);org.telegram.messenger.xmpp.MonogramPickerVersion.changedSelected();
        if (emojiUseHistory.isEmpty() || recentEmoji.isEmpty()) {
            addRecentEmoji(DEFAULT_RECENT[0]);
        }
    }

    public static void sortEmoji() {
        recentEmoji.clear();
        for (HashMap.Entry<String, Integer> entry : emojiUseHistory.entrySet()) {
            recentEmoji.add(entry.getKey());
        }
        Collections.sort(recentEmoji, (lhs, rhs) -> {
            Integer count1 = emojiUseHistory.get(lhs);
            Integer count2 = emojiUseHistory.get(rhs);
            if (count1 == null) {
                count1 = 0;
            }
            if (count2 == null) {
                count2 = 0;
            }
            if (count1 > count2) {
                return -1;
            } else if (count1 < count2) {
                return 1;
            }
            return 0;
        });
        while (recentEmoji.size() > MAX_RECENT_EMOJI_COUNT) {
            recentEmoji.remove(recentEmoji.size() - 1);
        }
    }

    /** Defaults shown before first use must not replace another device's actual history. */
    public static boolean hasUsedRecentEmoji() {
        if (emojiUseHistory.size() != DEFAULT_RECENT.length) return true;
        for (int i=0;i<DEFAULT_RECENT.length;i++) if (!Integer.valueOf(DEFAULT_RECENT.length-i).equals(emojiUseHistory.get(DEFAULT_RECENT[i]))) return true;
        return false;
    }

    public static void saveRecentEmoji() {
        SharedPreferences preferences = MessagesController.getGlobalEmojiSettings();
        StringBuilder stringBuilder = new StringBuilder();
        for (HashMap.Entry<String, Integer> entry : emojiUseHistory.entrySet()) {
            if (stringBuilder.length() != 0) {
                stringBuilder.append(",");
            }
            stringBuilder.append(entry.getKey());
            stringBuilder.append("=");
            stringBuilder.append(entry.getValue());
        }
        preferences.edit().putString("emojis2", stringBuilder.toString()).commit();
    }

    public static void clearRecentEmoji() {
        SharedPreferences preferences = MessagesController.getGlobalEmojiSettings();
        preferences.edit().putBoolean("filled_default", true).commit();
        emojiUseHistory.clear();
        recentEmoji.clear();
        saveRecentEmoji();org.telegram.messenger.xmpp.MonogramPickerVersion.changedSelected();
    }

    public static void loadRecentEmoji() {
        if (recentEmojiLoaded) {
            return;
        }
        recentEmojiLoaded = true;
        SharedPreferences preferences = MessagesController.getGlobalEmojiSettings();

        String str;
        try {
            emojiUseHistory.clear();
            if (preferences.contains("emojis")) {
                str = preferences.getString("emojis", "");
                if (str != null && str.length() > 0) {
                    String[] args = str.split(",");
                    for (String arg : args) {
                        String[] args2 = arg.split("=");
                        long value = Utilities.parseLong(args2[0]);
                        StringBuilder string = new StringBuilder();
                        for (int a = 0; a < 4; a++) {
                            char ch = (char) value;
                            string.insert(0, ch);
                            value >>= 16;
                            if (value == 0) {
                                break;
                            }
                        }
                        if (string.length() > 0) {
                            emojiUseHistory.put(string.toString(), Utilities.parseInt(args2[1]));
                        }
                    }
                }
                preferences.edit().remove("emojis").commit();
                saveRecentEmoji();
            } else {
                str = preferences.getString("emojis2", "");
                if (str != null && str.length() > 0) {
                    String[] args = str.split(",");
                    for (String arg : args) {
                        String[] args2 = arg.split("=");
                        emojiUseHistory.put(args2[0], Utilities.parseInt(args2[1]));
                    }
                }
            }
            if (emojiUseHistory.isEmpty()) {
                if (!preferences.getBoolean("filled_default", false)) {
                    for (int i = 0; i < DEFAULT_RECENT.length; i++) {
                        emojiUseHistory.put(DEFAULT_RECENT[i], DEFAULT_RECENT.length - i);
                    }
                    preferences.edit().putBoolean("filled_default", true).commit();
                    saveRecentEmoji();
                }
            }
            sortEmoji();
        } catch (Exception e) {
            FileLog.e(e);
        }

        try {
            str = preferences.getString("color", "");
            if (str != null && str.length() > 0) {
                String[] args = str.split(",");
                for (int a = 0; a < args.length; a++) {
                    String arg = args[a];
                    String[] args2 = arg.split("=");
                    emojiColor.put(args2[0], args2[1]);
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    public static void saveEmojiColors() {
        SharedPreferences preferences = MessagesController.getGlobalEmojiSettings();
        StringBuilder stringBuilder = new StringBuilder();
        for (HashMap.Entry<String, String> entry : emojiColor.entrySet()) {
            if (stringBuilder.length() != 0) {
                stringBuilder.append(",");
            }
            stringBuilder.append(entry.getKey());
            stringBuilder.append("=");
            stringBuilder.append(entry.getValue());
        }
        preferences.edit().putString("color", stringBuilder.toString()).commit();
    }
}
