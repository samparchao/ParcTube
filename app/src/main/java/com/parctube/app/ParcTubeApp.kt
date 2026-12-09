package com.parctube.app

import android.app.Application
import com.liskovsoft.sharedutils.prefs.GlobalPreferences

class ParcTubeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // MediaServiceCore reads its settings and stored accounts through GlobalPreferences;
        // initialising it here also restores the signed-in account.
        GlobalPreferences.instance(this)
    }
}
