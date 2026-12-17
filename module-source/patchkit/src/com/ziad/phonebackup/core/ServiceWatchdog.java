package com.ziad.phonebackup.core;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;

/** Runs every 15 minutes: if the owner left the service on and it is gone, start it again. */
public final class ServiceWatchdog extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        try {
            Context c = getApplicationContext();
            Settings s = new Settings(c);
            if (s.isServiceRunning()) {
                boolean frozen = BackupService.alive
                        && BackupService.lastTick > 0
                        && System.currentTimeMillis() - BackupService.lastTick > 10L * 60L * 1000L;
                if (!BackupService.alive || frozen) {
                    BackupService.startService(c);
                }
            }
            Watchdog.schedule(c);
        } catch (Throwable ignored) {
        }
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
