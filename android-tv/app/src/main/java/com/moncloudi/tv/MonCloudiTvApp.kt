package com.moncloudi.tv

import android.app.Application
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.plugins.TvPluginManager
import com.moncloudi.tv.ui.TvI18n

class MonCloudiTvApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TvStore.init(this)
        TvI18n.init(this)
        TvPluginManager.init(this)
        com.moncloudi.tv.providers.TvNuvioEngine.init(this)
    }
}
