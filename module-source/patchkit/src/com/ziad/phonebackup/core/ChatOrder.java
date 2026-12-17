package com.ziad.phonebackup.core;

/**
 * The ordering rule of the chat, on its own so it can be proven instead of assumed.
 *
 * A Telegram message id grows with every message in the chat, so comparing our
 * message id with the newest id known in the chat answers one question: is this
 * line still the last thing he sees? If it is, a running task may keep updating it
 * in place. If anything newer arrived since - his own tap, a notice, a result -
 * editing it would put the update above what he is looking at, so the progress has
 * to be a new message at the bottom.
 *
 * No Android here on purpose: this class runs on a plain JVM in the proof harness.
 */
public final class ChatOrder {

    private ChatOrder() {
    }

    /** true when that message is still the newest one, so editing it in place is visible */
    public static boolean mayEditInPlace(long messageId, long newestId) {
        return messageId != 0 && messageId >= newestId;
    }

    /** the newest id after seeing one more message */
    public static long newest(long known, long seen) {
        return Math.max(known, seen);
    }
}
