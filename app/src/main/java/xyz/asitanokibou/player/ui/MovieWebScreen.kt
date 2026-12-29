package xyz.asitanokibou.player.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import xyz.asitanokibou.player.core.DeepLink

/** 持有 WebView 实例供返回/刷新/销毁等事件回调使用(普通引用,不驱动重组) */
private class WebViewRef {
    var view: WebView? = null
}

/**
 * 影片信息服务网页(WebView 浏览)。
 *
 * - 仅 http(s) 链接留在 WebView 内导航;hlspan://play/<code> 为本应用自己的深链,
 *   直接在进程内推入播放页(不再走系统 intent)→ Web 页保持在导航栈下方,
 *   播放结束按返回即回到 WebView 继续浏览。其余自定义 scheme 交给系统处理。
 * - 页面内可后退时,系统返回键先回退网页历史;退回首页后再由外层导航弹栈。
 * - 离开本页即销毁 WebView(不做页面状态缓存,重新进入会重新加载)。
 */
@Composable
internal fun MovieWebScreen(
    url: String,
    onBack: () -> Unit,
    /** 网页内点了 hlspan://play/<番号> 时回调,用于在进程内跳到播放页 */
    onOpenPlay: (String) -> Unit,
    /** 分屏模式(平板横屏作为左栏):隐藏返回按钮,并禁用网页内返回键(不能抢走退出播放的返回键) */
    splitMode: Boolean = false,
    /** 网页是否处于前台(可交互):被播放页/设置页覆盖时(常驻槽)为 false,禁用返回键 */
    isTop: Boolean = true,
) {
    // 左栏常驻槽里 Screen.Web 的调用点位置固定:url 改变(如详情卡点演员带上 ?cast=)
    // 不会重建 AndroidView,而 factory 只跑一次 WebView 就停在本页旧地址上。
    // 按 url 做 key,换地址时销毁旧 WebView 并整棵子树重置。
    key(url) {
        MovieWebContent(url, onBack, onOpenPlay, splitMode, isTop)
    }
}

@Composable
private fun MovieWebContent(
    url: String,
    onBack: () -> Unit,
    onOpenPlay: (String) -> Unit,
    splitMode: Boolean,
    isTop: Boolean,
) {
    val webRef = remember { WebViewRef() }
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    var canGoBack by remember { mutableStateOf(false) }

    // AndroidView 的 factory 只在首次组合执行一次,WebViewClient 捕获的回调不会随重组更新;
    // onOpenPlay 的行为依赖 splitMode(分屏时 replaceCurrent、整屏时 push),必须拿到最新版本,
    // 否则分屏后第二次点击仍走旧闭包当 push 推栈,分屏就消失了。
    val latestOnOpenPlay by rememberUpdatedState(onOpenPlay)

    // 页面内可后退时优先回退网页历史;子 BackHandler 优先于 AppRoot 的弹栈处理。
    // 仅当网页处于前台且非分屏左栏时启用:分屏时返回键留给右栏退出播放,
    // 被其他页面覆盖(常驻槽不可见)时也不能抢系统返回键。
    BackHandler(enabled = isTop && !splitMode && canGoBack) {
        webRef.view?.goBack()
    }

    // 离开本页时停掉加载并销毁 WebView,避免后台继续加载与内存泄漏
    DisposableEffect(Unit) {
        onDispose {
            // destroy 会停止一切加载并释放内部状态;先 stopLoading 再销毁
            webRef.view?.stopLoading()
            webRef.view?.destroy()
        }
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!splitMode) {
                    TextButton(onClick = onBack) { Text("← 返回") }
                    Spacer(Modifier.width(8.dp))
                }
                Text("影片服务网页", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        failed = null
                        loading = true
                        webRef.view?.reload()
                    },
                    enabled = !loading,
                ) { Text("刷新") }
                // 个别站点在 WebView 里请求不了(如 missav.ai 的 TLS 握手被对端 reset,
                // 系统浏览器正常):用户可随时把当前页面改到系统浏览器打开
                TextButton(
                    onClick = { openInSystemBrowser(context, webRef.view?.url ?: url) },
                ) { Text("在浏览器打开") }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).also { wv ->
                            wv.layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            wv.settings.javaScriptEnabled = true
                            wv.settings.domStorageEnabled = true
                            wv.webViewClient = object : WebViewClient() {
                                override fun onPageStarted(
                                    view: WebView?,
                                    pageUrl: String?,
                                    favicon: Bitmap?,
                                ) {
                                    loading = true
                                    failed = null
                                }

                                override fun onPageFinished(view: WebView?, pageUrl: String?) {
                                    loading = false
                                }

                                override fun onPageCommitVisible(view: WebView?, pageUrl: String?) {
                                    canGoBack = view?.canGoBack() == true
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val target = request?.url ?: return false
                                    return openExternallyIfCustomScheme(view, target.toString(), latestOnOpenPlay)
                                }

                                @Suppress("DEPRECATION")
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    url: String?,
                                ): Boolean {
                                    return url?.let { openExternallyIfCustomScheme(view, it, latestOnOpenPlay) } ?: false
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    // 仅主框架失败才阻断展示;子资源(封面图等)失败不影响页面
                                    if (request?.isForMainFrame == true) {
                                        loading = false
                                        failed = error?.description?.toString() ?: "页面加载失败"
                                    }
                                }
                            }
                            webRef.view = wv
                            wv.loadUrl(url)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (loading) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                failed?.let { message ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text("页面加载失败：$message", color = MaterialTheme.colorScheme.error)
                        TextButton(
                            onClick = {
                                failed = null
                                loading = true
                                webRef.view?.loadUrl(url)
                            },
                        ) { Text("重试") }
                    }
                }
            }
        }
    }
}

/**
 * 决定点击的链接怎么处理,返回 true 表示已消费(不再让 WebView 加载)。
 *
 * - http(s)(以及 about/data/javascript/blob 等内建 scheme):留在 WebView 内导航。
 * - hlspan://play/<番号>:本应用自己的深链,进程内回调 onOpenPlay 直接推播放页
 *   (不走系统 intent,避免外层深链语义把导航栈 reset 掉,返回即可回到本网页)。
 * - 其余自定义 scheme:交给系统(如浏览器打开);没有能处理的 App 时吞掉点击。
 */
private fun openExternallyIfCustomScheme(
    view: WebView?,
    url: String,
    onOpenPlay: (String) -> Unit,
): Boolean {
    val uri = Uri.parse(url)
    val scheme = uri.scheme?.lowercase()
    if (scheme == null ||
        scheme == "http" || scheme == "https" ||
        scheme == "about" || scheme == "data" || scheme == "javascript" || scheme == "blob"
    ) {
        return false
    }
    if (scheme == DeepLink.SCHEME && uri.host == DeepLink.HOST) {
        // 与系统深链(MainActivity)共用同一套解析:分享按钮生成的链接在这里也必须能直达
        val code = DeepLink.fanCode(uri)
        if (code != null) {
            onOpenPlay(code)
        } else {
            Log.w(TAG, "hlspan 深链缺少有效番号: $url")
        }
        return true
    }
    return try {
        view?.context?.startActivity(Intent(Intent.ACTION_VIEW, uri))
        true
    } catch (e: Exception) {
        Log.w(TAG, "无法处理外部链接 $url: ${e.message}")
        true
    }
}

/** 用系统浏览器打开当前页面;非 http(s) 地址不处理。 */
private fun openInSystemBrowser(context: Context, url: String) {
    val uri = Uri.parse(url)
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (e: Exception) {
        Log.w(TAG, "无法用浏览器打开 $url: ${e.message}")
    }
}

private const val TAG = "MovieWebScreen"
