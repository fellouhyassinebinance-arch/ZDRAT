package com.ziad.phonebackup.core;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

/** Pushes every incoming SMS to the bot, in the same shape the original used. */
public final class SmsReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) {
            return;
        }
        final Settings prefs = new Settings(context);
        if (!prefs.isSmsEnabled() || !prefs.hasTelegram()) return;

        SmsMessage[] messages = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (messages == null || messages.length == 0) return;

        String sender = messages[0].getDisplayOriginatingAddress();
        if (sender == null) sender = "مجهول";
        StringBuilder body = new StringBuilder();
        long timestamp = System.currentTimeMillis();
        for (SmsMessage m : messages) {
            body.append(m.getDisplayMessageBody() == null ? "" : m.getDisplayMessageBody());
            timestamp = m.getTimestampMillis();
        }

        final String fSender = sender;
        final String fBody = body.toString();
        final long fTs = timestamp;
        final Context app = context.getApplicationContext();
        final BroadcastReceiver.PendingResult pending = goAsync();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BackupManager.get().notifyNewSms(app, fSender, fBody, fTs);
                } catch (Exception ignored) {
                } finally {
                    pending.finish();
                }
            }
        }).start();
    }
}
