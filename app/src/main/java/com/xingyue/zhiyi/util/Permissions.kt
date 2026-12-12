package com.xingyue.zhiyi.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

object Permissions {

    /** 悬浮窗权限。没有它，任何 addView 到 WindowManager 的操作都会直接崩 */
    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun openOverlaySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
