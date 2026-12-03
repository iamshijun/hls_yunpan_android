package xyz.asitanokibou.player.config

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * 应用配置
 * 手机端不需要 Redis；port=0 表示自动选择空闲端口。
 */
data class AppConfig(
    /**
     * 账号池:有序的百度网盘凭证列表,第一行为首选账号。顺序即探测顺序与优先级
     * (同一部片多个账号都有时,配置靠前的账号胜出)。
     */
    val accessTokens: List<String> = emptyList(),
    val cacheTtlSec: Long = 3600,
    val port: Int = 0,
    val movieApiBaseUrl: String = DEFAULT_MOVIE_API_BASE_URL,
    /** 后台播放:离开应用(Home/锁屏/切后台)时是否继续播放,默认开启 */
    val backgroundPlayback: Boolean = true,
    /** 双击手势:false=播放/暂停(默认),true=左/右半屏快退/快进 */
    val doubleTapToSeek: Boolean = false,
    /** 进入播放页(列表点播/深链直达)时是否自动播放,默认开启;关闭后停在封面待用户点播放 */
    val autoPlay: Boolean = true,
    /** 计费网络(移动数据/计费 WiFi/热点共享/漫游)下是否允许播放,默认不允许 */
    val allowPlaybackOnMetered: Boolean = false,
    /** 计费网络下是否允许下载,默认不允许 */
    val allowDownloadOnMetered: Boolean = false,
    /**
     * 下载时是否自动跳过所有缺失分片(m3u8 引用了、网盘上不存在的片),默认关闭。
     * 关闭时遇到缺失片会停下等用户决定「跳过分片」或「重试」;开启后一路跳到底、不再询问。
     */
    val skipAllMissingSegments: Boolean = false,
) {
    companion object {
        /** 影片信息服务(movie_api)地址,末尾带路径前缀 */
        const val DEFAULT_MOVIE_API_BASE_URL = "https://www.asitanokibou.xyz/movies/"

        /**
         * 账号池文本 → 列表:**换行或逗号分隔**(兼容从 python `ACCESS_TOKENS` 逗号写法粘贴),
         * 去空项、去重保序;第一项即首选账号。
         *
         * 分号与全角逗号也算分隔符:中文输入法的智能标点会把 `,` 换成 `，`,
         * 从聊天/文档粘来的列表经常是这个形状,按半角逗号切会整段成一个坏 token。
         */
        fun parseTokens(raw: String?): List<String> =
            raw?.split('\n', ',', '，', ';', '；')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?: emptyList()
    }
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class AppSettings(private val context: Context) {

    val configFlow: Flow<AppConfig> = context.dataStore.data.map { p ->
        AppConfig(
            // 新键优先;无记录时回落旧键(老用户升级不丢配置)
            accessTokens = p[KEY_TOKENS]?.let(AppConfig::parseTokens)
                ?: AppConfig.parseTokens(p[KEY_TOKEN]),
            cacheTtlSec = p[KEY_TTL] ?: 3600,
            port = p[KEY_PORT] ?: 0,
            movieApiBaseUrl = p[KEY_MOVIE_API_BASE_URL] ?: AppConfig.DEFAULT_MOVIE_API_BASE_URL,
            backgroundPlayback = p[KEY_BACKGROUND_PLAYBACK] ?: true,
            doubleTapToSeek = p[KEY_DOUBLE_TAP_TO_SEEK] ?: false,
            autoPlay = p[KEY_AUTO_PLAY] ?: true,
            allowPlaybackOnMetered = p[KEY_ALLOW_PLAYBACK_ON_METERED] ?: false,
            allowDownloadOnMetered = p[KEY_ALLOW_DOWNLOAD_ON_METERED] ?: false,
            skipAllMissingSegments = p[KEY_SKIP_ALL_MISSING_SEGMENTS] ?: false,
        )
    }

    /** 读取一次当前配置快照 */
    suspend fun get(): AppConfig = configFlow.first()

    /** 覆盖账号池(第一项 = 首选账号) */
    suspend fun setAccessTokens(tokens: List<String>) {
        context.dataStore.edit {
            it[KEY_TOKENS] = tokens.joinToString("\n")
            it.remove(KEY_TOKEN)
        }
    }

    suspend fun update(config: AppConfig) {
        context.dataStore.edit { p ->
            // 账号池只有一个来源:写新键并清掉旧键,避免双源
            p[KEY_TOKENS] = config.accessTokens.joinToString("\n")
            p.remove(KEY_TOKEN)
            p[KEY_TTL] = config.cacheTtlSec
            p[KEY_PORT] = config.port
            p[KEY_MOVIE_API_BASE_URL] = config.movieApiBaseUrl
            p[KEY_BACKGROUND_PLAYBACK] = config.backgroundPlayback
            p[KEY_DOUBLE_TAP_TO_SEEK] = config.doubleTapToSeek
            p[KEY_AUTO_PLAY] = config.autoPlay
            p[KEY_ALLOW_PLAYBACK_ON_METERED] = config.allowPlaybackOnMetered
            p[KEY_ALLOW_DOWNLOAD_ON_METERED] = config.allowDownloadOnMetered
            p[KEY_SKIP_ALL_MISSING_SEGMENTS] = config.skipAllMissingSegments
        }
    }

    companion object {
        private val KEY_TOKEN = stringPreferencesKey("access_token")
        private val KEY_TOKENS = stringPreferencesKey("access_tokens")
        private val KEY_TTL = longPreferencesKey("cache_ttl_sec")
        private val KEY_PORT = intPreferencesKey("port")
        private val KEY_MOVIE_API_BASE_URL = stringPreferencesKey("movie_api_base_url")
        private val KEY_BACKGROUND_PLAYBACK = booleanPreferencesKey("background_playback")
        private val KEY_DOUBLE_TAP_TO_SEEK = booleanPreferencesKey("double_tap_to_seek")
        private val KEY_AUTO_PLAY = booleanPreferencesKey("auto_play")
        private val KEY_ALLOW_PLAYBACK_ON_METERED = booleanPreferencesKey("allow_playback_on_metered")
        private val KEY_ALLOW_DOWNLOAD_ON_METERED = booleanPreferencesKey("allow_download_on_metered")
        private val KEY_SKIP_ALL_MISSING_SEGMENTS = booleanPreferencesKey("skip_all_missing_segments")
    }
}
