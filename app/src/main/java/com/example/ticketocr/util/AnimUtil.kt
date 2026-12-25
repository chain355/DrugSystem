package com.example.ticketocr.util

import android.app.Activity
import com.example.ticketocr.R

/**
 * 页面转场：除主拍照页外，每个子页面从右侧飞入；返回时向右飞出。
 */
object AnimUtil {

    /** 跳转子页面后的入场动画：新页自右飞入，旧页向左微退。 */
    fun enterForward(activity: Activity) {
        activity.overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
    }

    /** 返回主页面后的退场动画：返回页自左滑入，结束页向右飞出。 */
    fun exitBack(activity: Activity) {
        activity.overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
    }
}
