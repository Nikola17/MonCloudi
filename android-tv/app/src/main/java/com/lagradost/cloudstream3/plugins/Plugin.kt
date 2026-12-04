package com.lagradost.cloudstream3.plugins

import android.content.Context
import android.content.res.Resources

/** Android bridge for CloudStream plugins that subclass `Plugin` instead of `BasePlugin`. */
abstract class Plugin : BasePlugin() {
    @Throws(Throwable::class)
    open fun load(context: Context) {
        load()
    }

    var resources: Resources? = null
    var openSettings: ((context: Context) -> Unit)? = null
}
