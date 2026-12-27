package com.kurotv.app

import android.app.Application
import com.kurotv.app.data.AnimeAv1Api
import com.kurotv.app.data.Prefs
import com.kurotv.app.util.ImageLoader

class KuroApp : Application() {

    lateinit var prefs: Prefs
        private set
    lateinit var api: AnimeAv1Api
        private set
    lateinit var imageLoader: ImageLoader
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        api = AnimeAv1Api(prefs)
        imageLoader = ImageLoader(this, prefs)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        imageLoader.clearMemory()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE) {
            imageLoader.clearMemory()
        }
    }

    companion object {
        lateinit var instance: KuroApp
            private set
    }
}
