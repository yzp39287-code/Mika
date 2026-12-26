package com.wangzan101.mika.media

import com.wangzan101.mika.MikaApp

/**
 * 聊天页在本机放的东西。语音朗读、生成音频/视频的播放与封面随精简移除,只剩启动时清理的中转目录名。
 * 整个进程一份,由 [MikaApp.chatMedia] 持有。
 */
@Suppress("UNUSED_PARAMETER")
class ChatMedia(private val app: MikaApp) {
    companion object {
        /** 聊天视频卡片点开时的播放副本目录(cacheDir 下);和 res/xml/video_playback_files.xml 对应。 */
        const val VIDEO_PLAY_DIR = "videoplay"
    }
}
