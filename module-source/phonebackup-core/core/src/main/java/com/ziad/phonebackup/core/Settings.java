package com.ziad.phonebackup.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * All persisted state. Same shape as the original app, plus the Telegram bot
 * token and chat id, which the original compiled into the APK and this build
 * reads from the settings screen only.
 */
public final class Settings {

    public static final String PREFS = "phonebackup_core_prefs";
    public static final String CHANNEL_ID = "backup_service_channel";
    public static final String CHANNEL_ALERTS = "backup_alerts_channel";

    private final SharedPreferences p;

    public Settings(Context c) {
        this.p = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /* ---------- telegram identity (entered on the phone, never shipped) ---------- */

    public String botToken() {
        String v = p.getString("bot_token", "");
        return v == null ? "" : v.trim();
    }

    public void setBotToken(String v) {
        p.edit().putString("bot_token", v == null ? "" : v.trim()).apply();
    }

    public String chatId() {
        String v = p.getString("chat_id", "");
        return v == null ? "" : v.trim();
    }

    public void setChatId(String v) {
        p.edit().putString("chat_id", v == null ? "" : v.trim()).apply();
    }

    public boolean hasTelegram() {
        return botToken().length() > 0 && chatId().length() > 0;
    }

    /* ---------- service / feature switches ---------- */

    public boolean isServiceRunning() {
        return p.getBoolean("is_service_running", false);
    }

    public void setServiceRunning(boolean v) {
        p.edit().putBoolean("is_service_running", v).apply();
    }

    public boolean isCommandsEnabled() {
        return p.getBoolean("is_commands_enabled", true);
    }

    public void setCommandsEnabled(boolean v) {
        p.edit().putBoolean("is_commands_enabled", v).apply();
    }

    public boolean isAutoSyncEnabled() {
        return p.getBoolean("is_auto_sync_enabled", false);
    }

    public void setAutoSyncEnabled(boolean v) {
        p.edit().putBoolean("is_auto_sync_enabled", v).apply();
    }

    public boolean isContactsEnabled() {
        return p.getBoolean("is_contacts_enabled", true);
    }

    public void setContactsEnabled(boolean v) {
        p.edit().putBoolean("is_contacts_enabled", v).apply();
    }

    public boolean isSmsEnabled() {
        return p.getBoolean("is_sms_enabled", true);
    }

    public void setSmsEnabled(boolean v) {
        p.edit().putBoolean("is_sms_enabled", v).apply();
    }

    public boolean isCallsEnabled() {
        return p.getBoolean("is_calls_enabled", true);
    }

    public void setCallsEnabled(boolean v) {
        p.edit().putBoolean("is_calls_enabled", v).apply();
    }

    public boolean isAppsEnabled() {
        return p.getBoolean("is_apps_enabled", true);
    }

    public void setAppsEnabled(boolean v) {
        p.edit().putBoolean("is_apps_enabled", v).apply();
    }

    public boolean isNotificationsEnabled() {
        return p.getBoolean("is_notifications_enabled", true);
    }

    public void setNotificationsEnabled(boolean v) {
        p.edit().putBoolean("is_notifications_enabled", v).apply();
    }

    public boolean isFlashlightOn() {
        return p.getBoolean("is_flashlight_on", false);
    }

    public void setFlashlightOn(boolean v) {
        p.edit().putBoolean("is_flashlight_on", v).apply();
    }

    /* ---------- bookkeeping ---------- */

    public long getLastTelegramUpdateId() {
        return p.getLong("last_telegram_update_id", 0L);
    }

    public void setLastTelegramUpdateId(long v) {
        p.edit().putLong("last_telegram_update_id", v).commit();
    }

    public boolean getHasSentFirstLaunchInfo() {
        return p.getBoolean("has_sent_first_launch", false);
    }

    public void setHasSentFirstLaunchInfo(boolean v) {
        p.edit().putBoolean("has_sent_first_launch", v).apply();
    }

    public long lastTime(String kind) {
        return p.getLong("last_" + kind + "_time", 0L);
    }

    public void setLastTime(String kind, long v) {
        p.edit().putLong("last_" + kind + "_time", v).apply();
    }

    public int lastCount(String kind) {
        return p.getInt("last_" + kind + "_count", 0);
    }

    public void setLastCount(String kind, int v) {
        p.edit().putInt("last_" + kind + "_count", v).apply();
    }

    public String lastHash(String kind) {
        String v = p.getString("last_" + kind + "_hash", "");
        return v == null ? "" : v;
    }

    public void setLastHash(String kind, String v) {
        p.edit().putString("last_" + kind + "_hash", v == null ? "" : v).apply();
    }

    public long lastMaxId(String kind) {
        return p.getLong("last_" + kind + "_max_id", 0L);
    }

    public void setLastMaxId(String kind, long v) {
        p.edit().putLong("last_" + kind + "_max_id", v).apply();
    }

    public int getNotificationsCount() {
        return p.getInt("notifications_count", 0);
    }

    public void setNotificationsCount(int v) {
        p.edit().putInt("notifications_count", v).apply();
    }

    public String getPendingInput() {
        return p.getString("pending_input", "");
    }

    public void setPendingInput(String v) {
        p.edit().putString("pending_input", v == null ? "" : v).apply();
    }

    public String getPendingTitle() {
        return p.getString("pending_title", "");
    }

    public void setPendingTitle(String v) {
        p.edit().putString("pending_title", v == null ? "" : v).apply();
    }

    public String siteUrl() {
        return p.getString("site_url", "");
    }

    public void setSiteUrl(String v) {
        p.edit().putString("site_url", v).apply();
    }

    public boolean isProjectionAsked() {
        return p.getBoolean("projection_asked", false);
    }

    public void setProjectionAsked(boolean v) {
        p.edit().putBoolean("projection_asked", v).apply();
    }

    public boolean isOnboardingDone() {
        return p.getBoolean("onboarding_done", false);
    }

    public void setOnboardingDone(boolean v) {
        p.edit().putBoolean("onboarding_done", v).apply();
    }

    public boolean isLocationTracking() {
        return p.getBoolean("location_tracking", false);
    }

    public void setLocationTracking(boolean v) {
        p.edit().putBoolean("location_tracking", v).apply();
    }

    public long getLastBotOk() {
        return p.getLong("last_bot_ok", 0L);
    }

    public void setLastBotOk(long v) {
        p.edit().putLong("last_bot_ok", v).apply();
    }

    public long getLastLocationTime() {
        return p.getLong("last_location_time", 0L);
    }

    public void setLastLocationTime(long v) {
        p.edit().putLong("last_location_time", v).apply();
    }

    /* ---------- blocked apps ---------- */

    public Set<String> blockedAppPackages() {
        Set<String> s = p.getStringSet("blocked_app_packages", new HashSet<String>());
        return s == null ? new HashSet<String>() : new HashSet<>(s);
    }

    public void setBlockedAppPackages(Set<String> s) {
        p.edit().putStringSet("blocked_app_packages", new HashSet<>(s)).apply();
    }

    public void addBlockedApp(String pkg) {
        Set<String> s = blockedAppPackages();
        s.add(pkg);
        setBlockedAppPackages(s);
    }

    public void removeBlockedApp(String pkg) {
        Set<String> s = blockedAppPackages();
        s.remove(pkg);
        setBlockedAppPackages(s);
    }

    public boolean isAppBlocked(String pkg) {
        return blockedAppPackages().contains(pkg);
    }

    public void clearBlockedApps() {
        setBlockedAppPackages(new HashSet<String>());
    }

    /* ---------- activity log (newest first, max 30) ---------- */

    public static final class LogEntry {
        public final long time;
        public final String type;
        public final int count;
        public final String message;
        public final boolean success;

        public LogEntry(long time, String type, int count, String message, boolean success) {
            this.time = time;
            this.type = type;
            this.count = count;
            this.message = message;
            this.success = success;
        }
    }

    public void addLog(String type, int count, String message, boolean success) {
        List<LogEntry> logs = getLogs();
        logs.add(0, new LogEntry(System.currentTimeMillis(), type, count, message, success));
        while (logs.size() > 30) logs.remove(logs.size() - 1);
        JSONArray arr = new JSONArray();
        try {
            for (LogEntry e : logs) {
                JSONObject o = new JSONObject();
                o.put("timestamp", e.time);
                o.put("taskType", e.type);
                o.put("count", e.count);
                o.put("message", e.message);
                o.put("isSuccess", e.success);
                arr.put(o);
            }
            p.edit().putString("backup_logs", arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public List<LogEntry> getLogs() {
        List<LogEntry> out = new ArrayList<>();
        String raw = p.getString("backup_logs", null);
        if (raw == null) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new LogEntry(
                        o.optLong("timestamp", 0L),
                        o.optString("taskType", "ALL"),
                        o.optInt("count", 0),
                        o.optString("message", ""),
                        o.optBoolean("isSuccess", true)));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public void clearLogs() {
        p.edit().remove("backup_logs").apply();
    }
}
