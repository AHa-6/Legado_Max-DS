package io.legado.app.utils

import android.annotation.SuppressLint
import android.os.Build
import android.webkit.WebSettings
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import io.legado.app.help.config.AppConfig

/**
 * 设置是否夜间模式
 */
@SuppressLint("RequiresFeature")
fun WebSettings.setDarkeningAllowed(allow: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        kotlin.runCatching {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(this, allow)
            return
        }.onFailure {
            it.printOnDebug()
        }
    }
    if (allow) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
            @Suppress("DEPRECATION")
            WebSettingsCompat.setForceDarkStrategy(
                this,
                WebSettingsCompat.DARK_STRATEGY_PREFER_WEB_THEME_OVER_USER_AGENT_DARKENING
            )
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            @Suppress("DEPRECATION")
            WebSettingsCompat.setForceDark(
                this,
                WebSettingsCompat.FORCE_DARK_ON
            )
        }
    } else {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            @Suppress("DEPRECATION")
            WebSettingsCompat.setForceDark(
                this,
                WebSettingsCompat.FORCE_DARK_OFF
            )
        }
    }
}

/**
 * 配置 WebView 是否允许自行加载网络资源。
 *
 * 评论快照抓取需要**完全接管**页面资源：抓取层会自己用 okhttp 下载 CSS、字体、
 * 图片并内联进 HTML，再交给 WebView 渲染。若 WebView 同时自行联网，会出现两类问题：
 *
 * 1. 同一份资源被下载两次（一次抓取层内联、一次 WebView 直连），流量与耗时翻倍；
 * 2. WebView 直连的资源**不在快照里**，离线回看时变成裂图，而这正是快照要避免的。
 *
 * 所以抓取阶段必须传 `false` 关掉，让所有资源都经由抓取层内联，
 * 保证落盘的 HTML 自包含。
 *
 * @param allow true = 允许 WebView 常规联网加载；false = 只允许加载已内联的内容
 */
@SuppressLint("SetJavaScriptEnabled")
fun WebSettings.configureOfflineResourceLoading(allow: Boolean) {
    // 关键开关：关掉后 WebView 不会为 <img>/<link> 等发起自己的网络请求，
    // 只能渲染 data: 内联内容与抓取层注入的 review-resource:// 内容。
    blockNetworkLoads = !allow
    // 缓存策略要跟着走：允许联网时按网络优先，禁止时只能用已有内联内容。
    cacheMode = if (allow) {
        WebSettings.LOAD_DEFAULT
    } else {
        WebSettings.LOAD_CACHE_ONLY
    }
}