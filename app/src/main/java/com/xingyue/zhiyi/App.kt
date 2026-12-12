package com.xingyue.zhiyi

import android.app.Application
import com.xingyue.zhiyi.core.SettingsStore

class App : Application() {

    /** 全局唯一的配置存储。Service 和 Activity 都从这里读，保证看到同一份配置 */
    lateinit var settings: SettingsStore
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
    }
}
