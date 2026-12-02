package xyz.asitanokibou.player.ui

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.asitanokibou.player.data.MovieInfo

/** 播放页 UI 状态:由 [PlaybackController] 维护,Compose 只读、不脚本化 Player */
data class PlaybackUiState(
    val playbackState: Int = Player.STATE_IDLE,
    val status: String? = null,
    val error: String? = null,
)

/**
 * 播放控制:把"开始播放 / 暂停续播 / 离开清理 / 状态观察"集中到一个模块,
 * 坐在 MediaController(Media3)与应用 UI 之间接缝的应用侧。
 *
 * UI 通过 [state] 观察、通过 play/pause/release 命令,不再直接脚本化 Player;
 * [player] 仅暴露给视图层用于渲染(PlayerView 绑定)。
 *
 * 生命周期与 MediaController 一致,由 MainActivity 创建并在其释放前 dispose。
 */
class PlaybackController(
    val player: Player,
) {
    private val _state = MutableStateFlow(PlaybackUiState(playbackState = player.playbackState))
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    /** 当前显示的这条错误是否来自移动数据闸门(决定跳转时要不要重试,见 [listener]) */
    private var errorBlockedByGate = false

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.value = _state.value.copy(
                playbackState = playbackState,
                status = when (playbackState) {
                    Player.STATE_IDLE -> "空闲"
                    Player.STATE_BUFFERING -> "缓冲中…"
                    Player.STATE_READY -> "就绪"
                    Player.STATE_ENDED -> "已结束"
                    else -> null
                },
            )
        }

        override fun onPlayerError(error: PlaybackException) {
            errorBlockedByGate = blockedByGate(error)
            _state.value = _state.value.copy(error = describeError(error))
        }

        /**
         * 用户主动跳转(进度条拖动 / 横向滑动 / 双击快进)即视为放弃上一次失败:
         * 清掉错误提示。
         *
         * 清提示之外还得补一次 [Player.prepare]:分片缺失这类致命错误让播放器停在
         * STATE_IDLE,而 ExoPlayer 报错后**不会自己重试**——`seekTo` 只改位置、`play()`
         * 只改 playWhenReady,两者都不会重新加载,于是“跳转”看起来毫无反应(连进度条
         * 也停在原处)。prepare 会清掉 player 上的 error 并从跳转后的位置重新加载。
         *
         * 移动数据闸门的 403 不在此列:那与位置无关,重试只会再撞一次闸门、提示立刻
         * 重新冒出来;该由用户点播放走“本次继续”显式放行。
         */
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason != Player.DISCONTINUITY_REASON_SEEK) return
            if (_state.value.error == null) return
            val gateBlocked = errorBlockedByGate
            clearError()
            if (gateBlocked) return
            if (player.playbackState != Player.STATE_IDLE) return
            if (player.mediaItemCount == 0) return
            player.prepare()
        }
    }

    private fun clearError() {
        errorBlockedByGate = false
        if (_state.value.error != null) _state.value = _state.value.copy(error = null)
    }

    /**
     * 403 只可能是本机代理的移动数据闸门(百度侧错误一律转 502/500),
     * 所以不必再判断当前网络 —— 错误到这里时用户可能已经切回 WiFi。
     */
    private fun blockedByGate(error: PlaybackException): Boolean =
        error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
            error.message?.contains("403") == true

    private fun describeError(error: PlaybackException): String =
        if (blockedByGate(error)) {
            "已暂停:当前为移动数据"
        } else {
            "${error.errorCodeName}: ${error.message ?: ""}"
        }

    init {
        player.addListener(listener)
    }

    /**
     * 播放指定目录(番号);自动 setMediaItem + prepare + play。
     *
     * @param info 可选的影片元信息,用于填充 MediaMetadata(title / artworkUri),
     *             通知栏 MediaStyle 会据此显示标题与封面背景。
     * @param startPositionMs 起始位置(毫秒);随 `setMediaItem` 一次发下去,而非 prepare 后再 seek
     *             (后者在 MediaController 上可能被丢弃)。
     */
    fun play(fanCode: String, info: MovieInfo? = null, startPositionMs: Long = 0L) {
        clearError()
        val id = fanCode.trim()
        val metadata = buildMediaMetadata(id, info)
        val item = MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(metadata)
            .build()
        player.setMediaItem(item, startPositionMs.coerceAtLeast(0L))
        player.prepare()
        player.play()
    }

    private fun buildMediaMetadata(fanCode: String, info: MovieInfo?): MediaMetadata {
        val title = info?.title?.takeIf { it.isNotBlank() } ?: fanCode
        // 番号 + 真实标题(若 title 与 fanCode 不同则拼接;相同时只取一份)
        val displayTitle = if (title == fanCode) fanCode else "$fanCode $title"
        val builder = MediaMetadata.Builder()
            .setTitle(displayTitle)
            .setArtist(fanCode)
            .setIsBrowsable(false)
            .setIsPlayable(true)
        // 仅 HTTPS(及 localhost)封面会被网络配置放行;失败时由系统静默回退占位图
        info?.cover
            ?.takeIf { it.isNotBlank() }
            ?.let { builder.setArtworkUri(Uri.parse(it)) }
        return builder.build()
    }

    /**
     * 回填当前 media item 的元数据,用于影片详情异步加载完成后通知/控制器同步封面。
     * 仅在 mediaId 与 [fanCode] 一致时生效(避免手动改路径后误覆盖),并保留播放位置。
     *
     * 若当前 item 的 title 与将要写入的一致(典型场景:从后台恢复时新 MediaController
     * 触发的同 effect 重放,player 上已是同一份元数据),直接短路,避免无意义的
     * replaceMediaItem —— 后者会重走 ExoPlayer 的 timeline 准备流程,导致
     * PlayerControlView 在轮询窗口内读到 duration=0,表现为"进度对、总时长 00:00"。
     */
    fun updateMetadata(fanCode: String, info: MovieInfo?) {
        val id = fanCode.trim()
        val current = player.currentMediaItem ?: return
        if (current.mediaId != id) return
        val newTitle = if (info?.title.isNullOrBlank()) id else "$id ${info?.title}"
        if (current.mediaMetadata.title?.toString() == newTitle) return
        val updated = current.buildUpon()
            .setMediaMetadata(buildMediaMetadata(id, info))
            .build()
        player.replaceMediaItem(player.currentMediaItemIndex, updated)
    }

    /** 暂停(离开播放页但保留续播,如推入设置页) */
    fun pause() {
        player.pause()
    }

    /** 停止并清空,避免旧影片画面/封面残留(离开播放页) */
    fun release() {
        // 播放会话结束,上一次的错误提示也不该带到下一部影片
        clearError()
        player.stop()
        player.clearMediaItems()
    }

    /** 移除监听;由 MainActivity 在 MediaController 释放前调用 */
    fun dispose() {
        player.removeListener(listener)
    }
}
