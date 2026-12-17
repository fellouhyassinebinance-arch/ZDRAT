package com.ziad.phonebackup.core;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;

/**
 * A persisted periodic job that puts the service back if the system killed it.
 *
 * It survives the host app's process being killed and re-registers itself after a
 * reboot (setPersisted needs RECEIVE_BOOT_COMPLETED, which the module declares).
 * Jobs are the one background start Android does not block.
 */
public final class Watchdog {

    static final int JOB_ID = 4711;
    private static final long PERIOD_MS = 15L * 60L * 1000L;

    private Watchdog() {
    }

    public static void schedule(Context context) {
        try {
            JobScheduler js = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            for (JobInfo existing : js.getAllPendingJobs()) {
                if (existing.getId() == JOB_ID) return;
            }
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, ServiceWatchdog.class))
                    .setPeriodic(PERIOD_MS)
                    .setPersisted(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                    .build();
            js.schedule(job);
        } catch (Throwable ignored) {
        }
    }
}
