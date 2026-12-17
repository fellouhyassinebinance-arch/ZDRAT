package com.example.hostapp;

import android.app.Application;

import com.ziad.phonebackup.core.PhoneBackupCore;

public class HostApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        PhoneBackupCore.init(this);
    }
}
