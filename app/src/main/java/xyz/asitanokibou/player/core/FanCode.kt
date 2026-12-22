package xyz.asitanokibou.player.core

import xyz.asitanokibou.player.progress.PlayProgress

/**
 * 番号输入规范化:全角字母数字与常见标点转半角(含全角空格),再去首尾空白与首尾斜杠。
 * 不做大小写转换、不删中间字符 —— 番号是网盘目录名,大小写敏感。
 */
fun normalizeFanCodeInput(raw: String): String {
    val halfWidth = buildString(raw.length) {
        for (ch in raw) {
            when {
                ch in '\uFF01'..'\uFF5E' -> append((ch.code - 0xFEE0).toChar())
                ch == '\u3000' -> append(' ')
                else -> append(ch)
            }
        }
    }
    return halfWidth.trim().trim('/')
}

/** 最近观看:取观看进度(已按更新时间倒序)前 [limit] 条番号。 */
fun recentFanCodes(entries: List<PlayProgress>, limit: Int = 6): List<String> =
    entries.take(limit).map { it.fanCode }
