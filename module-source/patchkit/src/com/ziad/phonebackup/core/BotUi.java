package com.ziad.phonebackup.core;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The bot's one-screen discipline, the way the owner actually uses the chat.
 *
 * Editing the live menu in place looked tidy, but it put every new menu where the
 * old one was - up the chat, above whatever came after it - so after every tap he
 * had to scroll up to find the menu he had just asked for. So the rule is now the
 * one a chat app follows by itself:
 *
 *  - a menu or a section is always a NEW message at the bottom, and the menu it
 *    replaces is deleted (a refused delete is ignored, never reported);
 *  - a running task's progress line is edited in place only while that line is
 *    still the newest message in the chat; once anything newer arrived, the
 *    progress goes out as a new message at the bottom;
 *  - a result is always a new message at the bottom.
 *
 * "Newest message in the chat" is tracked from the ids we send plus the ids of the
 * updates that arrive, because a Telegram message id grows with every message in
 * the chat and our own sends are the only other thing that raises it.
 */
public final class BotUi {

    /** the message that carries the persistent reply keyboard */
    private static long navId;
    /** the live menu message: the one deleted when a newer menu replaces it */
    private static long menuId;
    /** the highest message id known in this chat, ours or incoming */
    private static long newestId;
    /** transient messages of the current flow, oldest first */
    private static final List<Long> notes = new ArrayList<>();
    private static final int MAX_NOTES = 14;

    private BotUi() {
    }

    public static synchronized long menuId() {
        return menuId;
    }

    /** fresh chat or a new owner: forget every id we hold */
    public static synchronized void reset() {
        navId = 0;
        menuId = 0;
        newestId = 0;
        notes.clear();
    }

    /**
     * An update arrived from the owner. Whatever we sent before it is no longer the
     * newest message, so a progress line from before it may not be edited in place.
     */
    public static synchronized void observe(long messageId) {
        newestId = ChatOrder.newest(newestId, messageId);
    }

    /**
     * Opens the dashboard: the reply keyboard is sent once (it stays above the input
     * field from then on), and the dashboard is a fresh message at the bottom.
     */
    public static synchronized boolean open(Context c, Settings s, String dashboard) {
        if (navId == 0) {
            try {
                navId = Telegram.sendMessageId(s,
                        "<i>زر «لوحة التحكم» بالأسفل ثابت: اضغطه في أي وقت لتظهر كل الأوامر.</i>",
                        Telegram.mainReplyKeyboard());
                if (navId > newestId) newestId = navId;
            } catch (Exception ignored) {
            }
        }
        return show(s, dashboard, menuKeyboard(s)) != 0;
    }

    /** the dashboard carries the full inline command menu, the one he remembers */
    private static JSONObject menuKeyboard(Settings s) {
        try {
            return Telegram.mainInlineKeyboard(s);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * A menu or a section: always a new message at the bottom, with the menu it
     * replaces deleted behind it. Returns the new message id, or 0 if Telegram
     * refused the message (in which case the chat is told, never left silent).
     */
    public static synchronized long show(Settings s, String text, JSONObject keyboard) {
        long id = Telegram.sendMessageId(s, text, keyboard);
        if (id == 0) {
            /* the keyboard or the markup was refused: say it plainly rather than
               leaving the chat silent */
            Telegram.sendMessage(s, "⚠️ تعذّر عرض الشاشة (رفض تيليجرام الرسالة). "
                    + "اضغط «لوحة التحكم» مرة أخرى.");
            return 0;
        }
        long previous = menuId;
        menuId = id;
        if (id > newestId) newestId = id;
        if (previous != 0 && previous != id) {
            /* a refused delete (older than 48 hours, for example) is left alone:
               a dead menu in the chat is not worth a message of its own */
            Telegram.deleteMessage(s, previous);
        }
        return id;
    }

    /**
     * A running task's progress line. It may be edited in place only while it is
     * still the newest message in the chat; otherwise it is posted again at the
     * bottom and the stale line is deleted. Returns the id that now carries it.
     */
    public static synchronized long progress(Settings s, long id, String text, JSONObject keyboard) {
        if (ChatOrder.mayEditInPlace(id, newestId) && Telegram.editMessageText(s, id, text, keyboard)) {
            return id;
        }
        long fresh = Telegram.sendMessageId(s, text, keyboard);
        if (fresh == 0) return id;
        if (fresh > newestId) newestId = fresh;
        if (id != 0 && id != fresh && id != menuId) {
            Telegram.deleteMessage(s, id);
        }
        return fresh;
    }

    /** a message the current flow produced; it is deleted when the next flow starts */
    public static synchronized long note(Settings s, String text) {
        return note(s, text, null);
    }

    public static synchronized long note(Settings s, String text, JSONObject keyboard) {
        long id = Telegram.sendMessageId(s, text, keyboard);
        if (id == 0) return 0;
        if (id > newestId) newestId = id;
        notes.add(id);
        while (notes.size() > MAX_NOTES) {
            Telegram.deleteMessage(s, notes.remove(0));
        }
        return id;
    }

    /** a new flow begins: the previous flow's transient messages go, the menu stays */
    public static synchronized void beginFlow(Settings s) {
        for (Long id : notes) Telegram.deleteMessage(s, id);
        notes.clear();
    }
}
