package com.haos.ctl

/** 由 [MainActivity] 实现：页面可以让宿主隐藏顶部栏与底栏，进入「全屏」阅读。 */
interface FullscreenHost {
    fun setChromeVisible(visible: Boolean)
}
