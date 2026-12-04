package com.moncloudi.tv

import android.app.Application
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.TvPluginManager

class MonCloudiTvApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TvStore.init(this)
        TvPluginManager.init(this)
    }
}
